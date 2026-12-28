package com.gtnewhorizons.marionettenh.cli.analysis;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A class file read for side-check: its @SideOnly and @SidedProxy annotations, where it's nested, its members and, with
 * code, every class, field and method each method uses and the line it's on. Only reads the bytes, nothing is loaded or
 * changed. Reads any class file version, unknown attributes are skipped.
 */
final class ClassCode {

    static final int ACC_STATIC = 0x0008;
    static final int ACC_BRIDGE = 0x0040;
    static final int ACC_INTERFACE = 0x0200;
    static final int ACC_SYNTHETIC = 0x1000;

    private static final String SIDE_ONLY = "Lcpw/mods/fml/relauncher/SideOnly;";
    private static final String SIDED_PROXY = "Lcpw/mods/fml/common/SidedProxy;";

    /** Something a method's code uses: a class, or a field or method through its owner. */
    static final class Use {

        static final char CLASS = 'c';
        static final char FIELD = 'f';
        static final char METHOD = 'm';

        final char kind;
        final String owner;
        final String name;
        final String desc;
        final boolean interfaceRef;
        final int line;

        Use(char kind, String owner, String name, String desc, boolean interfaceRef, int line) {
            this.kind = kind;
            this.owner = owner;
            this.name = name;
            this.desc = desc;
            this.interfaceRef = interfaceRef;
            this.line = line;
        }
    }

    static final class Member {

        final int access;
        final String name;
        final String desc;
        /** CLIENT, SERVER or null, from @SideOnly. */
        String side;
        /** What the code uses, in order. Empty without code or when read without it. */
        List<Use> uses = Collections.emptyList();
        /** Every line in the line number table, sorted, empty without one. */
        int[] lines = new int[0];

        Member(int access, String name, String desc) {
            this.access = access;
            this.name = name;
            this.desc = desc;
        }

        String key() {
            return name + desc;
        }

        boolean is(int flag) {
            return (access & flag) != 0;
        }

        int firstLine() {
            return lines.length == 0 ? 0 : lines[0];
        }

        int lastLine() {
            return lines.length == 0 ? 0 : lines[lines.length - 1];
        }
    }

    final String name;
    final String superName;
    final List<String> interfaces;
    final int access;
    /** CLIENT, SERVER or null, from @SideOnly on the class. */
    String side;
    String sourceFile;
    /** The class this one is declared in, from InnerClasses or EnclosingMethod. Null for a top level class. */
    String outerClass;
    /** True for a local or anonymous class, which only the code it sits in can make. */
    boolean local;
    /** name + desc of the method a local or anonymous class is declared in, null otherwise or in an initialiser. */
    String enclosingMethod;
    /** Fields by name:desc and methods by name + desc. */
    final Map<String, Member> fields = new LinkedHashMap<>();
    final Map<String, Member> methods = new LinkedHashMap<>();
    /** Class names (internal form) that @SidedProxy fields name, by side. */
    final List<String> clientProxies = new ArrayList<>();
    final List<String> serverProxies = new ArrayList<>();

    private ClassCode(String name, String superName, List<String> interfaces, int access) {
        this.name = name;
        this.superName = superName;
        this.interfaces = interfaces;
        this.access = access;
    }

    boolean is(int flag) {
        return (access & flag) != 0;
    }

    Member field(String name, String desc) {
        return fields.get(name + ":" + desc);
    }

    Member method(String name, String desc) {
        return methods.get(name + desc);
    }

    // ---- reading ----

    /** The parts of the constant pool side-check needs. */
    private static final class Pool {

        int[] tags;
        String[] utf8;
        int[] first;
        int[] second;

        String className(int index) {
            return index == 0 ? null : utf8[first[index]];
        }

        String utf8(int index) {
            return index == 0 ? null : utf8[index];
        }
    }

    /** One instruction that names a constant, resolved once the bootstrap methods have been read. */
    private static final class RawUse {

        final int pc;
        final int op;
        final int index;
        /** Filled in from the line number table, which comes after the code. */
        int line;

        RawUse(int pc, int op, int index) {
            this.pc = pc;
            this.op = op;
            this.index = index;
        }
    }

    /** Parses a class file. withCode false skips method bodies, for classes only read for their annotations. */
    static ClassCode read(byte[] bytes, boolean withCode) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readInt() != 0xCAFEBABE) throw new IOException("not a class file");
        in.readUnsignedShort(); // minor
        in.readUnsignedShort(); // major
        Pool pool = readPool(in);
        int access = in.readUnsignedShort();
        String name = pool.className(in.readUnsignedShort());
        String superName = pool.className(in.readUnsignedShort());
        int interfaceCount = in.readUnsignedShort();
        List<String> interfaces = new ArrayList<>(interfaceCount);
        for (int i = 0; i < interfaceCount; i++) interfaces.add(pool.className(in.readUnsignedShort()));
        ClassCode out = new ClassCode(name, superName, interfaces, access);

        int fieldCount = in.readUnsignedShort();
        for (int i = 0; i < fieldCount; i++) {
            Member field = new Member(
                in.readUnsignedShort(),
                pool.utf8(in.readUnsignedShort()),
                pool.utf8(in.readUnsignedShort()));
            int attributes = in.readUnsignedShort();
            for (int a = 0; a < attributes; a++) {
                String attribute = pool.utf8(in.readUnsignedShort());
                int length = in.readInt();
                if (isAnnotations(attribute)) {
                    readAnnotations(in, pool, out, field, true);
                } else {
                    skip(in, length);
                }
            }
            out.fields.put(field.name + ":" + field.desc, field);
        }

        Map<Member, List<RawUse>> raw = new LinkedHashMap<>();
        int methodCount = in.readUnsignedShort();
        for (int i = 0; i < methodCount; i++) {
            Member method = new Member(
                in.readUnsignedShort(),
                pool.utf8(in.readUnsignedShort()),
                pool.utf8(in.readUnsignedShort()));
            int attributes = in.readUnsignedShort();
            for (int a = 0; a < attributes; a++) {
                String attribute = pool.utf8(in.readUnsignedShort());
                int length = in.readInt();
                if (isAnnotations(attribute)) {
                    readAnnotations(in, pool, out, method, false);
                } else if (withCode && "Code".equals(attribute)) {
                    raw.put(method, readCode(in, pool, method));
                } else {
                    skip(in, length);
                }
            }
            out.methods.put(method.key(), method);
        }

        int[][] bootstrap = new int[0][];
        int attributes = in.readUnsignedShort();
        for (int a = 0; a < attributes; a++) {
            String attribute = pool.utf8(in.readUnsignedShort());
            int length = in.readInt();
            if (isAnnotations(attribute)) {
                readAnnotations(in, pool, out, null, false);
            } else if ("SourceFile".equals(attribute)) {
                out.sourceFile = pool.utf8(in.readUnsignedShort());
            } else if ("InnerClasses".equals(attribute)) {
                int count = in.readUnsignedShort();
                for (int i = 0; i < count; i++) {
                    String inner = pool.className(in.readUnsignedShort());
                    String outer = pool.className(in.readUnsignedShort());
                    in.readUnsignedShort(); // simple name
                    in.readUnsignedShort(); // flags
                    if (name.equals(inner) && outer != null) out.outerClass = outer;
                }
            } else if ("EnclosingMethod".equals(attribute)) {
                String outer = pool.className(in.readUnsignedShort());
                int nameAndType = in.readUnsignedShort();
                out.outerClass = outer;
                out.local = true;
                if (nameAndType != 0) {
                    out.enclosingMethod = pool.utf8(pool.first[nameAndType]) + pool.utf8(pool.second[nameAndType]);
                }
            } else if (withCode && "BootstrapMethods".equals(attribute)) {
                int count = in.readUnsignedShort();
                bootstrap = new int[count][];
                for (int i = 0; i < count; i++) {
                    in.readUnsignedShort(); // the bootstrap method itself, LambdaMetafactory and the like
                    int args = in.readUnsignedShort();
                    bootstrap[i] = new int[args];
                    for (int j = 0; j < args; j++) bootstrap[i][j] = in.readUnsignedShort();
                }
            } else {
                skip(in, length);
            }
        }

        for (Map.Entry<Member, List<RawUse>> entry : raw.entrySet()) {
            resolveUses(entry.getKey(), entry.getValue(), pool, bootstrap);
        }
        return out;
    }

    private static Pool readPool(DataInputStream in) throws IOException {
        int count = in.readUnsignedShort();
        Pool pool = new Pool();
        pool.tags = new int[count];
        pool.utf8 = new String[count];
        pool.first = new int[count];
        pool.second = new int[count];
        for (int i = 1; i < count; i++) {
            int tag = in.readUnsignedByte();
            pool.tags[i] = tag;
            switch (tag) {
                case 1: // Utf8
                    pool.utf8[i] = in.readUTF();
                    break;
                case 3: // Integer
                case 4: // Float
                    in.readInt();
                    break;
                case 5: // Long
                case 6: // Double, both take two slots
                    in.readLong();
                    i++;
                    break;
                case 7: // Class
                case 8: // String
                case 16: // MethodType
                case 19: // Module
                case 20: // Package
                    pool.first[i] = in.readUnsignedShort();
                    break;
                case 9: // Fieldref
                case 10: // Methodref
                case 11: // InterfaceMethodref
                case 12: // NameAndType
                case 17: // Dynamic
                case 18: // InvokeDynamic
                    pool.first[i] = in.readUnsignedShort();
                    pool.second[i] = in.readUnsignedShort();
                    break;
                case 15: // MethodHandle: kind, then the field or method it points at
                    pool.second[i] = in.readUnsignedByte();
                    pool.first[i] = in.readUnsignedShort();
                    break;
                default:
                    throw new IOException("unknown constant pool tag " + tag);
            }
        }
        return pool;
    }

    private static boolean isAnnotations(String attribute) {
        return "RuntimeVisibleAnnotations".equals(attribute) || "RuntimeInvisibleAnnotations".equals(attribute);
    }

    /** Reads @SideOnly onto the member (or the class when member is null), and @SidedProxy off fields. */
    private static void readAnnotations(DataInputStream in, Pool pool, ClassCode owner, Member member, boolean field)
        throws IOException {
        int count = in.readUnsignedShort();
        for (int i = 0; i < count; i++) {
            String type = pool.utf8(in.readUnsignedShort());
            Map<String, String> values = readAnnotationValues(in, pool);
            if (SIDE_ONLY.equals(type)) {
                String side = values.get("value");
                if (member == null) owner.side = side;
                else member.side = side;
            } else if (SIDED_PROXY.equals(type) && field) {
                String client = values.get("clientSide");
                String server = values.get("serverSide");
                if (client != null && !client.isEmpty()) owner.clientProxies.add(client.replace('.', '/'));
                if (server != null && !server.isEmpty()) owner.serverProxies.add(server.replace('.', '/'));
            }
        }
    }

    /** An annotation's string, enum and class values by element name. Everything else is read past. */
    private static Map<String, String> readAnnotationValues(DataInputStream in, Pool pool) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        int pairs = in.readUnsignedShort();
        for (int i = 0; i < pairs; i++) {
            String element = pool.utf8(in.readUnsignedShort());
            String value = readElementValue(in, pool);
            if (value != null) values.put(element, value);
        }
        return values;
    }

    private static String readElementValue(DataInputStream in, Pool pool) throws IOException {
        int tag = in.readUnsignedByte();
        switch (tag) {
            case 'B':
            case 'C':
            case 'D':
            case 'F':
            case 'I':
            case 'J':
            case 'S':
            case 'Z':
                in.readUnsignedShort();
                return null;
            case 's':
            case 'c':
                return pool.utf8(in.readUnsignedShort());
            case 'e':
                in.readUnsignedShort(); // enum type
                return pool.utf8(in.readUnsignedShort());
            case '@':
                in.readUnsignedShort();
                readAnnotationValues(in, pool);
                return null;
            case '[':
                int count = in.readUnsignedShort();
                for (int i = 0; i < count; i++) readElementValue(in, pool);
                return null;
            default:
                throw new IOException("unknown annotation element tag " + (char) tag);
        }
    }

    // ---- code ----

    /** Instruction lengths for everything with a fixed length. Switches and wide are worked out as they come. */
    private static final int[] LENGTH = new int[256];

    static {
        Arrays.fill(LENGTH, 1);
        LENGTH[0x10] = 2; // bipush
        LENGTH[0x11] = 3; // sipush
        LENGTH[0x12] = 2; // ldc
        LENGTH[0x13] = 3; // ldc_w
        LENGTH[0x14] = 3; // ldc2_w
        for (int op = 0x15; op <= 0x19; op++) LENGTH[op] = 2; // loads with an index
        for (int op = 0x36; op <= 0x3a; op++) LENGTH[op] = 2; // stores with an index
        LENGTH[0x84] = 3; // iinc
        for (int op = 0x99; op <= 0xa8; op++) LENGTH[op] = 3; // ifs, goto, jsr
        LENGTH[0xa9] = 2; // ret
        for (int op = 0xb2; op <= 0xb8; op++) LENGTH[op] = 3; // fields, invokevirtual, special, static
        LENGTH[0xb9] = 5; // invokeinterface
        LENGTH[0xba] = 5; // invokedynamic
        LENGTH[0xbb] = 3; // new
        LENGTH[0xbc] = 2; // newarray
        LENGTH[0xbd] = 3; // anewarray
        LENGTH[0xc0] = 3; // checkcast
        LENGTH[0xc1] = 3; // instanceof
        LENGTH[0xc5] = 4; // multianewarray
        LENGTH[0xc6] = 3; // ifnull
        LENGTH[0xc7] = 3; // ifnonnull
        LENGTH[0xc8] = 5; // goto_w
        LENGTH[0xc9] = 5; // jsr_w
    }

    /** Reads a Code attribute: the instructions that name a constant, and the line number table onto the method. */
    private static List<RawUse> readCode(DataInputStream in, Pool pool, Member method) throws IOException {
        in.readUnsignedShort(); // max stack
        in.readUnsignedShort(); // max locals
        byte[] code = new byte[in.readInt()];
        in.readFully(code);
        List<RawUse> uses = new ArrayList<>();
        int pc = 0;
        while (pc < code.length) {
            int op = code[pc] & 0xff;
            switch (op) {
                case 0x12: // ldc
                    uses.add(new RawUse(pc, op, code[pc + 1] & 0xff));
                    pc += 2;
                    break;
                case 0x13: // ldc_w
                case 0xb2: // getstatic
                case 0xb3: // putstatic
                case 0xb4: // getfield
                case 0xb5: // putfield
                case 0xb6: // invokevirtual
                case 0xb7: // invokespecial
                case 0xb8: // invokestatic
                case 0xb9: // invokeinterface
                case 0xba: // invokedynamic
                case 0xbb: // new
                case 0xbd: // anewarray
                case 0xc0: // checkcast
                case 0xc1: // instanceof
                case 0xc5: // multianewarray
                    uses.add(new RawUse(pc, op, u2(code, pc + 1)));
                    pc += LENGTH[op];
                    break;
                case 0xaa: { // tableswitch
                    int at = (pc + 4) & ~3;
                    int low = s4(code, at + 4);
                    int high = s4(code, at + 8);
                    pc = at + 12 + (high - low + 1) * 4;
                    break;
                }
                case 0xab: { // lookupswitch
                    int at = (pc + 4) & ~3;
                    pc = at + 8 + s4(code, at + 4) * 8;
                    break;
                }
                case 0xc4: // wide
                    pc += (code[pc + 1] & 0xff) == 0x84 ? 6 : 4;
                    break;
                default:
                    pc += LENGTH[op];
            }
        }
        int handlers = in.readUnsignedShort();
        skip(in, handlers * 8);
        List<int[]> lineTable = new ArrayList<>();
        int attributes = in.readUnsignedShort();
        for (int a = 0; a < attributes; a++) {
            String attribute = pool.utf8(in.readUnsignedShort());
            int length = in.readInt();
            if ("LineNumberTable".equals(attribute)) {
                int count = in.readUnsignedShort();
                for (int i = 0; i < count; i++) {
                    lineTable.add(new int[] { in.readUnsignedShort(), in.readUnsignedShort() });
                }
            } else {
                skip(in, length);
            }
        }
        lineTable.sort((x, y) -> Integer.compare(x[0], y[0]));
        int[] lines = new int[lineTable.size()];
        int[] pcs = new int[lineTable.size()];
        for (int i = 0; i < lines.length; i++) {
            pcs[i] = lineTable.get(i)[0];
            lines[i] = lineTable.get(i)[1];
        }
        for (RawUse use : uses) use.line = lineAt(pcs, lines, use.pc);
        Arrays.sort(lines);
        method.lines = lines;
        return uses;
    }

    /** The line of the last line table entry that starts at or before pc. */
    private static int lineAt(int[] pcs, int[] lines, int pc) {
        int line = 0;
        for (int i = 0; i < pcs.length && pcs[i] <= pc; i++) line = lines[i];
        return line;
    }

    /** Turns constant pool indexes into uses. */
    private static void resolveUses(Member method, List<RawUse> raw, Pool pool, int[][] bootstrap) {
        List<Use> uses = new ArrayList<>(raw.size());
        for (RawUse use : raw) {
            int line = use.line;
            switch (use.op) {
                case 0x12: // ldc
                case 0x13: // ldc_w
                    constantUse(uses, pool, use.index, line);
                    break;
                case 0xba: { // invokedynamic: what the bootstrap method is handed, a lambda body or method reference
                    int bsm = pool.first[use.index];
                    if (bsm < bootstrap.length) {
                        for (int arg : bootstrap[bsm]) constantUse(uses, pool, arg, line);
                    }
                    break;
                }
                case 0xbb: // new
                case 0xbd: // anewarray
                case 0xc0: // checkcast
                case 0xc1: // instanceof
                case 0xc5: // multianewarray
                    classUse(uses, pool.className(use.index), line);
                    break;
                default: // field and method instructions
                    memberUse(uses, pool, use.index, line);
            }
        }
        method.uses = uses;
    }

    private static void constantUse(List<Use> uses, Pool pool, int index, int line) {
        if (index <= 0 || index >= pool.tags.length) return;
        int tag = pool.tags[index];
        if (tag == 7) classUse(uses, pool.className(index), line);
        else if (tag == 15) memberUse(uses, pool, pool.first[index], line);
    }

    private static void memberUse(List<Use> uses, Pool pool, int index, int line) {
        int tag = pool.tags[index];
        if (tag != 9 && tag != 10 && tag != 11) return;
        String owner = pool.className(pool.first[index]);
        int nameAndType = pool.second[index];
        uses.add(
            new Use(
                tag == 9 ? Use.FIELD : Use.METHOD,
                owner,
                pool.utf8(pool.first[nameAndType]),
                pool.utf8(pool.second[nameAndType]),
                tag == 11,
                line));
    }

    private static void classUse(List<Use> uses, String name, int line) {
        String element = elementClass(name);
        if (element != null) uses.add(new Use(Use.CLASS, element, null, null, false, line));
    }

    /** The class an array or plain class constant stands for, null for arrays of primitives. */
    static String elementClass(String ref) {
        if (ref == null || !ref.startsWith("[")) return ref;
        int i = 0;
        while (i < ref.length() && ref.charAt(i) == '[') i++;
        if (i < ref.length() && ref.charAt(i) == 'L' && ref.endsWith(";"))
            return ref.substring(i + 1, ref.length() - 1);
        return null;
    }

    private static int u2(byte[] code, int at) {
        return ((code[at] & 0xff) << 8) | (code[at + 1] & 0xff);
    }

    private static int s4(byte[] code, int at) {
        return ((code[at] & 0xff) << 24) | ((code[at + 1] & 0xff) << 16)
            | ((code[at + 2] & 0xff) << 8)
            | (code[at + 3] & 0xff);
    }

    private static void skip(DataInputStream in, int length) throws IOException {
        int left = length;
        while (left > 0) {
            int skipped = in.skipBytes(left);
            if (skipped <= 0) throw new IOException("class file ends early");
            left -= skipped;
        }
    }
}
