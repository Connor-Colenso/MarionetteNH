package com.gtnewhorizons.marionettenh.common.debug;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The little of the Java Debug Wire Protocol that hold needs: finding a method, a breakpoint on it, and letting the
 * thread that hit it go on. The game talks to its own JVM this way. Nothing here logs or touches the game, since the
 * thread being held may own any lock those need.
 */
final class Jdwp implements Closeable {

    private static final byte[] HANDSHAKE = "JDWP-Handshake".getBytes(StandardCharsets.US_ASCII);
    private static final int REPLY_WAIT_MS = 5000;
    private static final int BREAKPOINT = 2;
    private static final int LOCATION_ONLY = 7;
    private static final int SUSPEND_THREAD = 1;

    /** A thread that has stopped, once, at a place with one or more breakpoints. */
    static final class Hit {

        final List<Integer> requests;
        final long thread;

        Hit(List<Integer> requests, long thread) {
            this.requests = requests;
            this.thread = thread;
        }
    }

    static final class Method {

        final byte tag;
        final long type;
        final long id;
        final String name;

        Method(byte tag, long type, long id, String name) {
            this.tag = tag;
            this.type = type;
            this.id = id;
            this.name = name;
        }
    }

    private static final class Reply {

        final int error;
        final byte[] data;

        Reply(int error, byte[] data) {
            this.error = error;
            this.data = data;
        }
    }

    /** What a request carries. Ids are as wide as the JVM says. */
    private final class Body {

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final DataOutputStream data = new DataOutputStream(bytes);

        Body int8(int value) throws IOException {
            data.writeByte(value);
            return this;
        }

        Body int32(int value) throws IOException {
            data.writeInt(value);
            return this;
        }

        Body int64(long value) throws IOException {
            data.writeLong(value);
            return this;
        }

        Body id(long value, int size) throws IOException {
            for (int i = size - 1; i >= 0; i--) data.writeByte((int) (value >>> (8 * i)));
            return this;
        }

        Body text(String value) throws IOException {
            byte[] utf = value.getBytes(StandardCharsets.UTF_8);
            data.writeInt(utf.length);
            data.write(utf);
            return this;
        }
    }

    /** Threads that have stopped, in the order they did. */
    final BlockingQueue<Hit> hits = new LinkedBlockingQueue<>();
    private final Socket socket = new Socket();
    private final DataInputStream in;
    private final DataOutputStream out;
    private final AtomicInteger ids = new AtomicInteger();
    private final Map<Integer, CompletableFuture<Reply>> waiting = new ConcurrentHashMap<>();
    private int methodSize = 8;
    private int objectSize = 8;
    private int typeSize = 8;

    Jdwp(int port) throws IOException {
        try {
            socket.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), REPLY_WAIT_MS);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(REPLY_WAIT_MS);
            in = new DataInputStream(socket.getInputStream());
            out = new DataOutputStream(socket.getOutputStream());
            out.write(HANDSHAKE);
            byte[] answer = new byte[HANDSHAKE.length];
            in.readFully(answer);
            if (!java.util.Arrays.equals(HANDSHAKE, answer)) throw new IOException("that port isn't a debugger's");
            socket.setSoTimeout(0);
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        Thread reader = new Thread(this::read, "Marionette-debugger");
        reader.setDaemon(true);
        reader.start();
        DataInputStream sizes = ask(1, 7, new Body());
        sizes.readInt();
        methodSize = sizes.readInt();
        objectSize = sizes.readInt();
        typeSize = sizes.readInt();
    }

    private void read() {
        try {
            while (true) {
                int length = in.readInt();
                int id = in.readInt();
                boolean reply = (in.readByte() & 0x80) != 0;
                int code = in.readUnsignedShort();
                byte[] data = new byte[length - 11];
                in.readFully(data);
                if (reply) {
                    CompletableFuture<Reply> asked = waiting.remove(id);
                    if (asked != null) asked.complete(new Reply(code, data));
                } else {
                    event(new DataInputStream(new ByteArrayInputStream(data)));
                }
            }
        } catch (IOException e) {
            for (CompletableFuture<Reply> asked : waiting.values()) asked.completeExceptionally(e);
        }
    }

    private void event(DataInputStream data) throws IOException {
        data.readByte();
        int count = data.readInt();
        List<Integer> requests = new ArrayList<>();
        long thread = 0;
        for (int i = 0; i < count; i++) {
            // Anything else is the JVM starting or ending, which comes alone
            if (data.readByte() != BREAKPOINT) return;
            requests.add(data.readInt());
            thread = id(data, objectSize);
            data.readByte();
            id(data, typeSize);
            id(data, methodSize);
            data.readLong();
        }
        hits.add(new Hit(requests, thread));
    }

    private static long id(DataInputStream data, int size) throws IOException {
        long value = 0;
        for (int i = 0; i < size; i++) value = value << 8 | data.readUnsignedByte();
        return value;
    }

    private static String text(DataInputStream data) throws IOException {
        byte[] utf = new byte[data.readInt()];
        data.readFully(utf);
        return new String(utf, StandardCharsets.UTF_8);
    }

    private DataInputStream ask(int set, int command, Body body) throws IOException {
        int id = ids.incrementAndGet();
        CompletableFuture<Reply> answer = new CompletableFuture<>();
        waiting.put(id, answer);
        synchronized (out) {
            out.writeInt(11 + body.bytes.size());
            out.writeInt(id);
            out.writeByte(0);
            out.writeByte(set);
            out.writeByte(command);
            body.bytes.writeTo(out);
            out.flush();
        }
        Reply reply;
        try {
            reply = answer.get(REPLY_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            throw new IOException("interrupted");
        } catch (ExecutionException e) {
            throw new IOException("the debugger connection closed", e.getCause());
        } catch (TimeoutException e) {
            throw new IOException("the JVM's debugger didn't answer");
        } finally {
            waiting.remove(id);
        }
        if (reply.error != 0) {
            throw new IOException("the JVM's debugger answered " + set + "/" + command + " with error " + reply.error);
        }
        return new DataInputStream(new ByteArrayInputStream(reply.data));
    }

    /** Every method of a class that's loaded and linked, once for each loader that has one by this name. */
    List<Method> methods(String className) throws IOException {
        DataInputStream types = ask(1, 2, new Body().text("L" + className.replace('.', '/') + ";"));
        List<Method> out = new ArrayList<>();
        int count = types.readInt();
        for (int i = 0; i < count; i++) {
            byte tag = types.readByte();
            long type = id(types, typeSize);
            types.readInt();
            DataInputStream methods = ask(2, 5, new Body().id(type, typeSize));
            int declared = methods.readInt();
            for (int j = 0; j < declared; j++) {
                long method = id(methods, methodSize);
                String name = text(methods);
                text(methods);
                methods.readInt();
                out.add(new Method(tag, type, method, name));
            }
        }
        return out;
    }

    /** Where in the method's code a line starts, or its first instruction for line 0. -1 when it has no such place. */
    long index(Method method, int line) throws IOException {
        DataInputStream table;
        try {
            table = ask(
                6,
                1,
                new Body().id(method.type, typeSize)
                    .id(method.id, methodSize));
        } catch (IOException e) {
            // Native, or compiled without line numbers, which still starts at 0
            return line == 0 ? 0 : -1;
        }
        long start = table.readLong();
        table.readLong();
        if (line == 0) return start;
        long found = -1;
        int count = table.readInt();
        for (int i = 0; i < count; i++) {
            long index = table.readLong();
            if (table.readInt() == line && (found < 0 || index < found)) found = index;
        }
        return found;
    }

    /** Stops each thread that gets there, and only that thread. Returns the request's id. */
    int stopAt(Method method, long index) throws IOException {
        return ask(
            15,
            1,
            new Body().int8(BREAKPOINT)
                .int8(SUSPEND_THREAD)
                .int32(1)
                .int8(LOCATION_ONLY)
                .int8(method.tag)
                .id(method.type, typeSize)
                .id(method.id, methodSize)
                .int64(index)).readInt();
    }

    void clear(int request) throws IOException {
        ask(
            15,
            2,
            new Body().int8(BREAKPOINT)
                .int32(request));
    }

    String threadName(long thread) throws IOException {
        return text(ask(11, 1, new Body().id(thread, objectSize)));
    }

    void resume(long thread) throws IOException {
        ask(11, 3, new Body().id(thread, objectSize));
    }

    /** Takes every breakpoint away and lets every thread stopped at one go on, then hangs up. */
    @Override
    public void close() throws IOException {
        try {
            ask(1, 6, new Body());
        } finally {
            socket.close();
        }
    }
}
