package dev.unimute.inject;

import org.objectweb.asm.Opcodes;

/**
 * 操作码数值 ↔ 名字，只覆盖会被 {@code @At.opcode} 点到的那几族。
 *
 * <p>台账与拒绝理由里写 {@code opcode=182} 读者还得查表；写 {@code INVOKEVIRTUAL(182)} 才是能直接
 * 对上的一句话。不认识的操作码原样写数值——不编名字。
 */
final class OpcodeNames {

    private OpcodeNames() {}

    static String of(int opcode) {
        String name = nameOf(opcode);
        return name == null ? Integer.toString(opcode) : name + "(" + opcode + ")";
    }

    private static String nameOf(int opcode) {
        return switch (opcode) {
            case Opcodes.INVOKEVIRTUAL -> "INVOKEVIRTUAL";
            case Opcodes.INVOKESTATIC -> "INVOKESTATIC";
            case Opcodes.INVOKESPECIAL -> "INVOKESPECIAL";
            case Opcodes.INVOKEINTERFACE -> "INVOKEINTERFACE";
            case Opcodes.GETFIELD -> "GETFIELD";
            case Opcodes.PUTFIELD -> "PUTFIELD";
            case Opcodes.GETSTATIC -> "GETSTATIC";
            case Opcodes.PUTSTATIC -> "PUTSTATIC";
            case Opcodes.NEW -> "NEW";
            case Opcodes.RETURN -> "RETURN";
            case Opcodes.IRETURN -> "IRETURN";
            case Opcodes.LRETURN -> "LRETURN";
            case Opcodes.FRETURN -> "FRETURN";
            case Opcodes.DRETURN -> "DRETURN";
            case Opcodes.ARETURN -> "ARETURN";
            default -> null;
        };
    }
}
