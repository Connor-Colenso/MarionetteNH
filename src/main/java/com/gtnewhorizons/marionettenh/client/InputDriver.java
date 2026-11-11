package com.gtnewhorizons.marionettenh.client;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.HashSet;
import java.util.Set;

import org.lwjgl.input.Mouse;

/**
 * Feeds input in underneath LWJGL so the game's real input path runs: GuiScreen.handleInput, NEI's hooks, KeyBinding
 * and so on. Two backends, because Java 8 packs run LWJGL2 and Java 17+ packs run lwjgl3ify, which replaces the
 * internals of org.lwjgl.input.Mouse and Keyboard.
 *
 * Client thread only.
 */
public final class InputDriver {

    private interface Backend {

        String name();

        void setMouse(int rawX, int rawY) throws Exception;

        /** The mouse belongs to the real cursor again. */
        void clearMouse();

        /** When not pinned the event carries no position, for clicks in the world with the mouse grabbed. */
        void button(int button, boolean down, boolean pinned, int rawX, int rawY) throws Exception;

        void key(int key, char character, boolean down) throws Exception;

        void setKeyHeld(int key, boolean held) throws Exception;

        /** What Mouse.isButtonDown says. GuiSlot lists poll that instead of using click events. */
        void setButtonHeld(int button, boolean held) throws Exception;

        /** One notch of the wheel, up when positive, as an event and in getDWheel like a real wheel. */
        void wheel(int direction, boolean pinned, int rawX, int rawY) throws Exception;
    }

    private final Backend backend;
    private Object owner;
    private boolean pinned;
    private int pinX;
    private int pinY;
    private final Set<Integer> held = new HashSet<>();
    private final Set<Integer> heldButtons = new HashSet<>();

    public InputDriver() {
        backend = createBackend();
    }

    private static Backend createBackend() {
        try {
            Class<?> mouse = Class.forName("org.lwjglx.input.Mouse", false, Mouse.class.getClassLoader());
            return new Lwjgl3ifyBackend(mouse);
        } catch (ClassNotFoundException e) {
            return new Lwjgl2Backend();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("lwjgl3ify input internals have changed", e);
        }
    }

    public String backendName() {
        return backend.name();
    }

    /** Input is one physical mouse, so one command drives it at a time. */
    public boolean acquire(Object who) {
        if (owner == null || owner == who) {
            owner = who;
            return true;
        }
        return false;
    }

    public void release(Object who) {
        if (owner != who) return;
        owner = null;
        pinned = false;
        backend.clearMouse();
        for (int key : held) {
            setHeld(key, false);
        }
        held.clear();
        for (int button : new HashSet<>(heldButtons)) {
            releaseButton(button);
        }
    }

    public void pin(int rawX, int rawY) {
        pinned = true;
        pinX = rawX;
        pinY = rawY;
        applyPins();
    }

    /** Called at the start of each client tick and frame, because LWJGL's poll overwrites the mouse every frame. */
    public void applyPins() {
        try {
            if (pinned) backend.setMouse(pinX, pinY);
            for (int key : held) {
                backend.setKeyHeld(key, true);
            }
            for (int button : heldButtons) {
                backend.setButtonHeld(button, true);
            }
        } catch (Exception e) {
            throw new IllegalStateException("could not set input state", e);
        }
    }

    public void hold(int key) {
        held.add(key);
        setHeld(key, true);
    }

    private void setHeld(int key, boolean value) {
        try {
            backend.setKeyHeld(key, value);
        } catch (Exception e) {
            throw new IllegalStateException("could not set key state", e);
        }
    }

    /** Keeps Mouse.isButtonDown true until releaseButton, the way a finger on the button would. */
    public void holdButton(int button) {
        heldButtons.add(button);
        setButtonHeld(button, true);
    }

    public void releaseButton(int button) {
        if (!heldButtons.remove(button)) return;
        setButtonHeld(button, false);
    }

    private void setButtonHeld(int button, boolean value) {
        try {
            backend.setButtonHeld(button, value);
        } catch (Exception e) {
            throw new IllegalStateException("could not set mouse button state", e);
        }
    }

    public void wheel(int direction) {
        try {
            backend.wheel(direction, pinned, pinX, pinY);
        } catch (Exception e) {
            throw new IllegalStateException("could not inject wheel event", e);
        }
    }

    public void button(int button, boolean down) {
        try {
            backend.button(button, down, pinned, pinX, pinY);
        } catch (Exception e) {
            throw new IllegalStateException("could not inject mouse event", e);
        }
    }

    public void key(int key, char character, boolean down) {
        try {
            backend.key(key, character, down);
        } catch (Exception e) {
            throw new IllegalStateException("could not inject key event", e);
        }
    }

    /** Appends one event to an LWJGL2 read buffer, which sits flipped between polls. */
    private interface EventWriter {

        void write(ByteBuffer buffer);
    }

    private static void append(ByteBuffer buffer, int eventSize, EventWriter writer) {
        int position = buffer.position();
        int limit = buffer.limit();
        if (buffer.capacity() - limit < eventSize) {
            throw new IllegalStateException("LWJGL input buffer full");
        }
        buffer.limit(buffer.capacity());
        buffer.position(limit);
        writer.write(buffer);
        int end = buffer.position();
        buffer.limit(end);
        buffer.position(position);
    }

    private static final class Lwjgl2Backend implements Backend {

        private static final int MOUSE_EVENT_SIZE = 22;
        private static final int KEY_EVENT_SIZE = 18;

        private final Field x;
        private final Field y;
        private final Field mouseBuffer;
        private final Field keyBuffer;
        private final Field keyDown;
        private final Field implementation;
        private final Field buttons;
        private final Field dwheel;
        private boolean proxied;
        private volatile int heldMask;
        private volatile boolean pollPinned;
        private volatile int pollX;
        private volatile int pollY;

        Lwjgl2Backend() {
            implementation = Reflect.field(Mouse.class, "implementation");
            x = Reflect.field(Mouse.class, "x");
            y = Reflect.field(Mouse.class, "y");
            mouseBuffer = Reflect.field(Mouse.class, "readBuffer");
            keyBuffer = Reflect.field(org.lwjgl.input.Keyboard.class, "readBuffer");
            keyDown = Reflect.field(org.lwjgl.input.Keyboard.class, "keyDownBuffer");
            buttons = Reflect.field(Mouse.class, "buttons");
            dwheel = Reflect.field(Mouse.class, "dwheel");
        }

        @Override
        public String name() {
            return "lwjgl2";
        }

        @Override
        public void setMouse(int rawX, int rawY) throws Exception {
            pollX = rawX;
            pollY = rawY;
            pollPinned = true;
            installPollProxy();
            x.setInt(null, rawX);
            y.setInt(null, rawY);
        }

        @Override
        public void clearMouse() {
            pollPinned = false;
        }

        /**
         * Setting Mouse.x only lasts until the next poll, and packs can poll in the middle of a frame (Angelica's
         * MainThreadPump does). Wrapping LWJGL's input implementation pins the position for every poll, whoever makes
         * it.
         */
        private void installPollProxy() throws Exception {
            if (proxied) return;
            Object real = implementation.get(null);
            Class<?> type = implementation.getType();
            Object proxy = Proxy
                .newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (self, method, args) -> {
                    Object result;
                    try {
                        method.setAccessible(true);
                        result = method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                    if (!"pollMouse".equals(method.getName())) return result;
                    if (pollPinned && !Mouse.isGrabbed()) {
                        IntBuffer coords = (IntBuffer) args[0];
                        coords.put(0, pollX);
                        coords.put(1, pollY);
                    }
                    int mask = heldMask;
                    for (int i = 0; mask != 0; i++, mask >>>= 1) {
                        if ((mask & 1) != 0) ((ByteBuffer) args[1]).put(i, (byte) 1);
                    }
                    return result;
                });
            implementation.set(null, proxy);
            proxied = true;
        }

        @Override
        public void button(int button, boolean down, boolean pinned, int rawX, int rawY) throws Exception {
            // A grabbed mouse reads these as deltas and an ungrabbed one as a position, so leave it where it is.
            int eventX = pinned ? rawX : Mouse.isGrabbed() ? 0 : Mouse.getX();
            int eventY = pinned ? rawY : Mouse.isGrabbed() ? 0 : Mouse.getY();
            append((ByteBuffer) mouseBuffer.get(null), MOUSE_EVENT_SIZE, b -> {
                b.put((byte) button);
                b.put((byte) (down ? 1 : 0));
                b.putInt(eventX);
                b.putInt(eventY);
                b.putInt(0);
                b.putLong(System.nanoTime());
            });
        }

        @Override
        public void setButtonHeld(int button, boolean held) throws Exception {
            heldMask = held ? heldMask | (1 << button) : heldMask & ~(1 << button);
            installPollProxy();
            ((ByteBuffer) buttons.get(null)).put(button, (byte) (held ? 1 : 0));
        }

        @Override
        public void wheel(int direction, boolean pinned, int rawX, int rawY) throws Exception {
            // 120 a notch is what Windows hands LWJGL2, and the game only ever looks at the sign
            int delta = direction > 0 ? 120 : -120;
            int eventX = pinned ? rawX : Mouse.isGrabbed() ? 0 : Mouse.getX();
            int eventY = pinned ? rawY : Mouse.isGrabbed() ? 0 : Mouse.getY();
            append((ByteBuffer) mouseBuffer.get(null), MOUSE_EVENT_SIZE, b -> {
                b.put((byte) -1);
                b.put((byte) 0);
                b.putInt(eventX);
                b.putInt(eventY);
                b.putInt(delta);
                b.putLong(System.nanoTime());
            });
            dwheel.setInt(null, dwheel.getInt(null) + delta);
        }

        @Override
        public void key(int key, char character, boolean down) throws Exception {
            append((ByteBuffer) keyBuffer.get(null), KEY_EVENT_SIZE, b -> {
                b.putInt(key);
                b.put((byte) (down ? 1 : 0));
                b.putInt(character);
                b.putLong(System.nanoTime());
                b.put((byte) 0);
            });
        }

        @Override
        public void setKeyHeld(int key, boolean held) throws Exception {
            ((ByteBuffer) keyDown.get(null)).put(key, (byte) (held ? 1 : 0));
        }
    }

    private static final class Lwjgl3ifyBackend implements Backend {

        private final Field x;
        private final Field y;
        private final Field latestX;
        private final Field latestY;
        private final Method addButton;
        private final Method addKey;
        private final Constructor<?> keyEvent;
        private final Object press;
        private final Object release;
        private final Field keyArray;
        private final Method toScancode;
        private final Field buttonFlags;
        private final Method toSdlButton;
        private final Method addWheel;
        private final Class<?> config;

        Lwjgl3ifyBackend(Class<?> mouse) throws ReflectiveOperationException {
            ClassLoader loader = mouse.getClassLoader();
            x = Reflect.field(mouse, "x");
            y = Reflect.field(mouse, "y");
            latestX = Reflect.field(mouse, "latestX");
            latestY = Reflect.field(mouse, "latestY");
            addButton = mouse.getMethod("addButtonEvent", int.class, boolean.class);
            Class<?> keyboard = Class.forName("org.lwjglx.input.Keyboard", false, loader);
            Class<?> event = Class.forName("org.lwjglx.input.Keyboard$KeyEvent", false, loader);
            Class<?> state = Class.forName("org.lwjglx.input.Keyboard$KeyState", false, loader);
            addKey = keyboard.getMethod("addRawKeyEvent", event);
            keyEvent = event.getConstructor(int.class, int.class, int.class, state, long.class);
            press = enumConstant(state, "PRESS");
            release = enumConstant(state, "RELEASE");
            keyArray = Reflect.field(keyboard, "sdlKeyPressedArray");
            toScancode = Class.forName("org.lwjglx.input.KeyCodes", false, loader)
                .getMethod("lwjglToSdlScancode", int.class);
            buttonFlags = Reflect.field(mouse, "sdlMouseButtonFlags");
            toSdlButton = mouse.getMethod("lwjglToSdlMouseButton", int.class);
            addWheel = mouse.getMethod("addWheelEvent", double.class);
            Class<?> found;
            try {
                found = Class.forName("me.eigenraven.lwjgl3ify.core.Config", false, loader);
            } catch (ClassNotFoundException e) {
                found = null;
            }
            config = found;
        }

        private Object configValue(String name) {
            if (config == null) return null;
            try {
                return Reflect.field(config, name)
                    .get(null);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }

        private static Object enumConstant(Class<?> type, String name) {
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name()
                    .equals(name)) return constant;
            }
            throw new IllegalStateException("no enum constant " + name + " on " + type);
        }

        @Override
        public String name() {
            return "lwjgl3ify";
        }

        @Override
        public void setMouse(int rawX, int rawY) throws Exception {
            x.setInt(null, rawX);
            y.setInt(null, rawY);
            latestX.setInt(null, rawX);
            latestY.setInt(null, rawY);
        }

        @Override
        public void clearMouse() {
            // Mouse.poll copies latestX, so the next real SDL motion event takes over by itself.
        }

        @Override
        public void button(int button, boolean down, boolean pinned, int rawX, int rawY) throws Exception {
            // addButtonEvent stamps the event with latestX and latestY, so those have to be right first.
            if (pinned) setMouse(rawX, rawY);
            addButton.invoke(null, button, down);
        }

        @Override
        public void setButtonHeld(int button, boolean held) throws Exception {
            // lwjgl3ify overwrites this from SDL every time it pumps events, which is why applyPins keeps setting it
            int bit = 1 << (((Number) toSdlButton.invoke(null, button)).intValue() - 1);
            int flags = buttonFlags.getInt(null);
            buttonFlags.setInt(null, held ? flags | bit : flags & ~bit);
        }

        @Override
        public void wheel(int direction, boolean pinned, int rawX, int rawY) throws Exception {
            if (pinned) setMouse(rawX, rawY);
            // addWheelEvent applies the player's invert and speed settings, so undo them to get exactly one notch
            double delta = direction > 0 ? 1 : -1;
            if (Boolean.TRUE.equals(configValue("INPUT_INVERT_WHEEL"))) delta = -delta;
            Object speed = configValue("INPUT_SCROLL_SPEED");
            if (speed instanceof Number && ((Number) speed).doubleValue() > 0) {
                delta /= ((Number) speed).doubleValue();
            }
            addWheel.invoke(null, delta);
        }

        @Override
        public void key(int key, char character, boolean down) throws Exception {
            addKey.invoke(
                null,
                keyEvent.newInstance(key, key, (int) character, down ? press : release, System.nanoTime()));
        }

        @Override
        public void setKeyHeld(int key, boolean held) throws Exception {
            ByteBuffer array = (ByteBuffer) keyArray.get(null);
            int scancode = (Integer) toScancode.invoke(null, key);
            if (array != null && scancode > 0 && scancode < array.limit()) {
                array.put(scancode, (byte) (held ? 1 : 0));
            }
        }
    }
}
