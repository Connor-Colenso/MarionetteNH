package com.gtnewhorizons.marionettenh.compat.forgemultipart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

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

    @Test
    void aFloorGateReadsItsFrontAndInputsLikeProjectRed() {
        // A real AND gate from a reactor control room: orientation 1, so on the floor turned once. In game it took
        // gray from the south and !yellow from the west and drove east, with gateState 0b0000_0110.
        // ProjectRed's AND logic with all three inputs: inputMask 0b1110, outputMask 0b0001.
        Map<String, Object> gate = Multiparts.gate(0, 1, 0b0000_0110, 0b1110, 0b0001);
        assertEquals("down", gate.get("on"));
        assertEquals("east", gate.get("front"));
        assertEquals(Arrays.asList("south", "west", "north"), gate.get("inputs"));
        assertEquals(Arrays.asList("east"), gate.get("outputs"));
        assertEquals(Arrays.asList("south", "west"), gate.get("inputsOn"));
        assertEquals(Arrays.asList(), gate.get("outputsOn"));
        // A NOT gate facing south (orientation 2) with its input off drives its three outputs. Its outputs feed back
        // into the state's input bits, which must not show up as inputs (NOT: inputMask 0b0100, outputMask 0b1011).
        Map<String, Object> not = Multiparts.gate(0, 2, 0b1011_1011, 0b0100, 0b1011);
        assertEquals("south", not.get("front"));
        assertEquals(Arrays.asList("north"), not.get("inputs"));
        assertEquals(Arrays.asList(), not.get("inputsOn"));
        assertEquals(Arrays.asList("south", "west", "east"), not.get("outputsOn"));
    }

    @Test
    void wireConnectionBitsBecomeCompassDirections() {
        // Straight connections of a floor wire running north to south.
        assertEquals(Arrays.asList("south", "north"), Multiparts.directions(0, 0b0101));
        assertEquals(Arrays.asList("west", "east"), Multiparts.directions(0, 0b1010));
        // Every side has four different neighbours, none of them itself or its opposite.
        for (int side = 0; side < 6; side++) {
            Set<Integer> seen = new HashSet<>();
            for (int r = 0; r < 4; r++) {
                int s = Multiparts.rotateSide(side, r);
                assertTrue(s != side && s != (side ^ 1), "side " + side + " rotation " + r);
                seen.add(s);
            }
            assertEquals(4, seen.size());
        }
    }
}
