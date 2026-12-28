package com.gtnewhorizons.marionettenh.common.hotswap;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Whether a class's static setup changed between two builds. Redefinition never runs a static initialiser again and
 * leaves static fields as they are, so a changed constant or table builder swaps in "successfully" and does nothing
 * until a relaunch. This finds those so hotswap can say so instead of leaving stale state to be found by accident.
 */
final class StaticInit {

    private StaticInit() {}

    /** Null when nothing static changed, otherwise what did: the initialiser, and which constants. */
    static Map<String, Object> compare(String name, byte[] before, byte[] after) {
        ClassNode old = node(before);
        ClassNode now = node(after);
        if (old == null || now == null) return null;
        boolean clinit = !initialiser(old).equals(initialiser(now));
        Map<String, Object> oldConstants = constants(old);
        Map<String, Object> newConstants = constants(now);
        List<Object> changed = new ArrayList<>();
        for (Map.Entry<String, Object> e : newConstants.entrySet()) {
            if (oldConstants.containsKey(e.getKey()) && !Objects.equals(oldConstants.get(e.getKey()), e.getValue())) {
                changed.add(e.getKey() + ": " + oldConstants.get(e.getKey()) + " -> " + e.getValue());
            }
        }
        if (!clinit && changed.isEmpty()) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("class", name);
        out.put("staticInitialiser", clinit);
        if (!changed.isEmpty()) out.put("constants", changed);
        return out;
    }

    private static ClassNode node(byte[] bytes) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, ClassReader.SKIP_FRAMES);
            return node;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** static final fields with a ConstantValue, which the compiler inlines and redefinition never touches. */
    private static Map<String, Object> constants(ClassNode node) {
        Map<String, Object> out = new TreeMap<>();
        for (FieldNode field : node.fields) {
            if ((field.access & Opcodes.ACC_STATIC) != 0 && field.value != null) out.put(field.name, field.value);
        }
        return out;
    }

    /**
     * The static initialiser's instructions as text, with line numbers and frames left out and labels numbered in
     * order, so two builds of the same code compare equal however the constant pool moved about.
     */
    private static String initialiser(ClassNode node) {
        for (MethodNode method : node.methods) {
            if (!"<clinit>".equals(method.name)) continue;
            Map<LabelNode, Integer> labels = new IdentityHashMap<>();
            StringBuilder out = new StringBuilder();
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LineNumberNode || insn instanceof FrameNode) continue;
                if (insn instanceof LabelNode) {
                    out.append('L')
                        .append(label(labels, (LabelNode) insn))
                        .append(';');
                    continue;
                }
                out.append(insn.getOpcode());
                if (insn instanceof FieldInsnNode) {
                    FieldInsnNode f = (FieldInsnNode) insn;
                    out.append(' ')
                        .append(f.owner)
                        .append('.')
                        .append(f.name)
                        .append(f.desc);
                } else if (insn instanceof MethodInsnNode) {
                    MethodInsnNode m = (MethodInsnNode) insn;
                    out.append(' ')
                        .append(m.owner)
                        .append('.')
                        .append(m.name)
                        .append(m.desc);
                } else if (insn instanceof LdcInsnNode) {
                    Object cst = ((LdcInsnNode) insn).cst;
                    out.append(' ')
                        .append(
                            cst.getClass()
                                .getSimpleName())
                        .append(':')
                        .append(cst);
                } else if (insn instanceof IntInsnNode) {
                    out.append(' ')
                        .append(((IntInsnNode) insn).operand);
                } else if (insn instanceof VarInsnNode) {
                    out.append(' ')
                        .append(((VarInsnNode) insn).var);
                } else if (insn instanceof TypeInsnNode) {
                    out.append(' ')
                        .append(((TypeInsnNode) insn).desc);
                } else if (insn instanceof JumpInsnNode) {
                    out.append(" L")
                        .append(label(labels, ((JumpInsnNode) insn).label));
                } else if (insn instanceof IincInsnNode) {
                    out.append(' ')
                        .append(((IincInsnNode) insn).var)
                        .append(',')
                        .append(((IincInsnNode) insn).incr);
                } else if (insn instanceof TableSwitchInsnNode) {
                    TableSwitchInsnNode t = (TableSwitchInsnNode) insn;
                    out.append(' ')
                        .append(t.min)
                        .append('-')
                        .append(t.max);
                } else if (insn instanceof LookupSwitchInsnNode) {
                    out.append(' ')
                        .append(((LookupSwitchInsnNode) insn).keys);
                } else if (insn instanceof MultiANewArrayInsnNode) {
                    out.append(' ')
                        .append(((MultiANewArrayInsnNode) insn).desc)
                        .append(((MultiANewArrayInsnNode) insn).dims);
                } else if (insn instanceof InvokeDynamicInsnNode) {
                    InvokeDynamicInsnNode d = (InvokeDynamicInsnNode) insn;
                    out.append(' ')
                        .append(d.name)
                        .append(d.desc);
                    for (Object arg : d.bsmArgs) out.append(' ')
                        .append(arg);
                }
                out.append(';');
            }
            return out.toString();
        }
        return "";
    }

    private static int label(Map<LabelNode, Integer> labels, LabelNode label) {
        Integer id = labels.get(label);
        if (id == null) {
            id = labels.size();
            labels.put(label, id);
        }
        return id;
    }
}
