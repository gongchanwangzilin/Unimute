package org.spongepowered.asm.util;

import org.objectweb.asm.Type;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.util.SignaturePrinter} 的
 * {@code getTypeName} 一档（语料 28 个制品：注入器报错时要印出参数/返回类型的人话名字）。
 *
 * <p><b>已实现</b>：{@code getTypeName(Type, boolean)}——把 ASM 类型名转成人读的名字，
 * {@code simple=true} 时只留最后一段简单名。
 * <b>未实现</b>：上游的实例部分（{@code print}/{@code printType} 带闭合与省略逻辑）要按
 * {@code LocalVariableDiscriminator} 的上下文算，属注入层那个我们没复刻的上下文。
 */
public final class SignaturePrinter {

    private SignaturePrinter() {
    }

    /** 上游: 类型名（{@code simple} 时取简单名）。 */
    public static String getTypeName(Type type, boolean simple) {
        if (type == null) {
            return "null";
        }
        if (type.getSort() == Type.ARRAY) {
            return getTypeName(type.getElementType(), simple) + "[]".repeat(type.getDimensions());
        }
        if (type.getSort() == Type.OBJECT) {
            String name = type.getClassName();
            if (!simple) {
                return name;
            }
            int dot = name.lastIndexOf('.');
            return dot < 0 ? name : name.substring(dot + 1);
        }
        return type.getClassName();
    }
}
