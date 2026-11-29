package dev.unimute.inject.arg;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * 一个已定位的注入点：目标方法里的第几条指令（按字节码顺序，从 0 起，不含 label/line/frame 伪指令），
 * 那条指令是什么，以及这次注入要改的实参序号或局部变量槽位。
 *
 * <p>{@code instructionIndex} 不是字节偏移：本模块只做静态定位，不做字节码改写，指令序号足以把
 * "改了哪一条"写成可核对的字段，也不会因为 class 文件重编译后的常量池微调而漂移。
 *
 * @param instructionIndex 指令序号
 * @param opcode           指令的 JVM 操作码
 * @param match            匹配到的成员或槽位文本，例如 {@code INVOKEVIRTUAL Lfoo/Bar;baz(I)V} 或 {@code ASTORE 4}
 * @param argumentIndex    {@code @ModifyArg} 本次要改的实参序号；其余种类为空
 * @param variableSlot     {@code @ModifyVariable} 本次捕获的槽位；其余种类为空
 * @param selection        slice 端点有多条候选时我们选了哪一条的可读说明；没有选择时为空串
 */
public record ArgPoint(
        int instructionIndex, int opcode, String match, OptionalInt argumentIndex, OptionalInt variableSlot,
        String selection) {

    /** 没有做端点选择时的版本（区间只有一条候选指令，谈不上选）。 */
    public ArgPoint(
            int instructionIndex, int opcode, String match, OptionalInt argumentIndex, OptionalInt variableSlot) {
        this(instructionIndex, opcode, match, argumentIndex, variableSlot, "");
    }

    public ArgPoint {
        if (instructionIndex < 0) {
            throw new IllegalArgumentException("argPoint.instructionIndex 不能为负");
        }
        Objects.requireNonNull(match, "argPoint.match");
        if (match.isBlank()) {
            throw new IllegalArgumentException("argPoint.match 不能为空白");
        }
        Objects.requireNonNull(argumentIndex, "argPoint.argumentIndex");
        Objects.requireNonNull(variableSlot, "argPoint.variableSlot");
        selection = selection == null ? "" : selection;
    }

    /** 确定性文本，用于排序键、计划展示与测试断言。 */
    public String describe() {
        StringBuilder text = new StringBuilder("#").append(instructionIndex).append(' ').append(match);
        if (argumentIndex.isPresent()) {
            text.append(" arg=").append(argumentIndex.getAsInt());
        }
        if (variableSlot.isPresent()) {
            text.append(" slot=").append(variableSlot.getAsInt());
        }
        if (!selection.isEmpty()) {
            text.append(" slice=").append(selection);
        }
        return text.toString();
    }
}
