package com.gtnewhorizons.marionettenh.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.invoke.MethodType;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

class MultipartsTest {

    /**
     * Like TileMultipart on a dedicated server: a public class with a public method whose signature names a class
     * that isn't there (RenderBlocks there, a made up one here) next to the method we want.
     */
    private static Class<?> tileWithAClientOnlyMethod() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
            Opcodes.V1_8,
            Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
            "marionettetest/Tile",
            null,
            "java/lang/Object",
            null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor name = writer.visitMethod(Opcodes.ACC_PUBLIC, "jPartList", "()Ljava/lang/String;", null, null);
        name.visitCode();
        name.visitLdcInsn("parts");
        name.visitInsn(Opcodes.ARETURN);
        name.visitMaxs(0, 0);
        name.visitEnd();
        MethodVisitor render = writer
            .visitMethod(Opcodes.ACC_PUBLIC, "renderStatic", "(Lmarionettetest/NotOnThisSide;)Z", null, null);
        render.visitCode();
        render.visitInsn(Opcodes.ICONST_0);
        render.visitInsn(Opcodes.IRETURN);
        render.visitMaxs(0, 0);
        render.visitEnd();
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        return new ClassLoader(MultipartsTest.class.getClassLoader()) {

            Class<?> define() {
                return defineClass("marionettetest.Tile", bytes, 0, bytes.length);
            }
        }.define();
    }

    @Test
    void invokeReachesAMethodThatGetMethodCannot() throws Throwable {
        Class<?> tile = tileWithAClientOnlyMethod();
        Object instance = tile.getConstructor()
            .newInstance();
        assertThrows(NoClassDefFoundError.class, () -> tile.getMethod("jPartList"));
        assertEquals("parts", Multiparts.invoke(instance, "jPartList", MethodType.methodType(String.class)));
    }

    @Test
    void invokeFindsAPublicMethodThroughAPrivateClass() throws Throwable {
        Object hidden = new Object() {

            @Override
            public String toString() {
                return "hidden";
            }
        };
        assertEquals("hidden", Multiparts.invoke(hidden, "toString", MethodType.methodType(String.class)));
        assertThrows(
            NoSuchMethodException.class,
            () -> Multiparts.invoke(hidden, "nothingHere", MethodType.methodType(String.class)));
    }
}
