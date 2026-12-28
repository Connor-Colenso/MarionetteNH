package com.gtnewhorizons.marionettenh.cli.analysis;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Just enough of a class file for link-scan: its name, parents, the fields and methods it declares, and every field,
 * method and class its constant pool refers to. Reads any class file version, since it never looks at the code.
 */
final class ClassFile {

    static final int ACC_INTERFACE = 0x0200;

    /** A field or method another class is used through, as the constant pool names it. */
    static final class Ref {

        final boolean field;
        final String owner;
        final String name;
        final String desc;

        Ref(boolean field, String owner, String name, String desc) {
            this.field = field;
            this.owner = owner;
            this.name = name;
            this.desc = desc;
        }

        /** name:desc for a field, name(desc) for a method, the same keys {@link ClassFile} keeps. */
        String key() {
            return memberKey(field, name, desc);
        }
    }

    final String name;
    final String superName;
    final List<String> interfaces;
    final boolean isInterface;
    final Set<String> fields;
    final Set<String> methods;
    final List<String> classRefs;
    final List<Ref> memberRefs;

    private ClassFile(String name, String superName, List<String> interfaces, boolean isInterface, Set<String> fields,
        Set<String> methods, List<String> classRefs, List<Ref> memberRefs) {
        this.name = name;
        this.superName = superName;
        this.interfaces = interfaces;
        this.isInterface = isInterface;
        this.fields = fields;
        this.methods = methods;
        this.classRefs = classRefs;
        this.memberRefs = memberRefs;
    }

    static String memberKey(boolean field, String name, String desc) {
        return field ? name + ":" + desc : name + desc;
    }

    /**
     * Set for classes from Forge's universal jar and the like, whose descriptors still use obfuscated vanilla names.
     * Their
     * members can only be matched by name.
     */
    boolean namesOnly;

    boolean declares(boolean field, String name, String key) {
        Set<String> members = field ? fields : methods;
        if (!namesOnly) return members.contains(key);
        char after = field ? ':' : '(';
        for (String member : members) {
            if (member.length() > name.length() && member.startsWith(name) && member.charAt(name.length()) == after) {
                return true;
            }
        }
        return false;
    }

    /** Parses a class file. withRefs false skips collecting the references, for classes only used as parents. */
    static ClassFile read(byte[] bytes, boolean withRefs) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readInt() != 0xCAFEBABE) throw new IOException("not a class file");
        in.readUnsignedShort(); // minor
        in.readUnsignedShort(); // major
        int count = in.readUnsignedShort();
        int[] tags = new int[count];
        String[] utf8 = new String[count];
        int[] first = new int[count];
        int[] second = new int[count];
        for (int i = 1; i < count; i++) {
            int tag = in.readUnsignedByte();
            tags[i] = tag;
            switch (tag) {
                case 1: // Utf8
                    utf8[i] = in.readUTF();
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
                    first[i] = in.readUnsignedShort();
                    break;
                case 9: // Fieldref
                case 10: // Methodref
                case 11: // InterfaceMethodref
                case 12: // NameAndType
                case 17: // Dynamic
                case 18: // InvokeDynamic
                    first[i] = in.readUnsignedShort();
                    second[i] = in.readUnsignedShort();
                    break;
                case 15: // MethodHandle
                    in.readUnsignedByte();
                    first[i] = in.readUnsignedShort();
                    break;
                default:
                    throw new IOException("unknown constant pool tag " + tag);
            }
        }
        int access = in.readUnsignedShort();
        String name = utf8[first[in.readUnsignedShort()]];
        int superIndex = in.readUnsignedShort();
        String superName = superIndex == 0 ? null : utf8[first[superIndex]];
        int interfaceCount = in.readUnsignedShort();
        List<String> interfaces = new ArrayList<>(interfaceCount);
        for (int i = 0; i < interfaceCount; i++) interfaces.add(utf8[first[in.readUnsignedShort()]]);
        Set<String> fields = readMembers(in, utf8, true);
        Set<String> methods = readMembers(in, utf8, false);

        List<String> classRefs = Collections.emptyList();
        List<Ref> memberRefs = Collections.emptyList();
        if (withRefs) {
            classRefs = new ArrayList<>();
            memberRefs = new ArrayList<>();
            for (int i = 1; i < count; i++) {
                if (tags[i] == 7) {
                    classRefs.add(utf8[first[i]]);
                } else if (tags[i] == 9 || tags[i] == 10 || tags[i] == 11) {
                    String owner = utf8[first[first[i]]];
                    int nameAndType = second[i];
                    memberRefs.add(new Ref(tags[i] == 9, owner, utf8[first[nameAndType]], utf8[second[nameAndType]]));
                }
            }
        }
        return new ClassFile(
            name,
            superName,
            interfaces,
            (access & ACC_INTERFACE) != 0,
            fields,
            methods,
            classRefs,
            memberRefs);
    }

    private static Set<String> readMembers(DataInputStream in, String[] utf8, boolean field) throws IOException {
        int count = in.readUnsignedShort();
        Set<String> out = new HashSet<>();
        for (int i = 0; i < count; i++) {
            in.readUnsignedShort(); // access
            String name = utf8[in.readUnsignedShort()];
            String desc = utf8[in.readUnsignedShort()];
            out.add(memberKey(field, name, desc));
            int attributes = in.readUnsignedShort();
            for (int a = 0; a < attributes; a++) {
                in.readUnsignedShort();
                long length = in.readInt() & 0xFFFFFFFFL;
                in.skipBytes((int) length);
            }
        }
        return out;
    }
}
