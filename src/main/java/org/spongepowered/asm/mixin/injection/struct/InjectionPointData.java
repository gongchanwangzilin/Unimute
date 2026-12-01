package org.spongepowered.asm.mixin.injection.struct;

import org.objectweb.asm.tree.AnnotationNode;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.struct.InjectionPointData}
 * 声明面：{@code @At} 注解解析之后的「选择器 + 参数袋」。
 *
 * <p><b>未实现、调用即抛</b>：{@code getId}、{@code getOrdinal}、{@code get(String, String)}、
 * {@code get(String, boolean)}、{@code getSelector}。{@code @At} 的取值解析在 L4 的注入层
 * （{@code dev.unimute.inject/**}）按 IR 做，垫片里只留类型身份与构造器，避免第二套解析口径。
 */
public class InjectionPointData {

    private final AnnotationNode parent;

    private final String at;

    private final String type;

    private final String target;

    private final String slice;

    private final int ordinal;

    private final int opcode;

    private final String id;

    public InjectionPointData(AnnotationNode parent, String at, String type, java.util.List<String> target,
            String slice, int ordinal, int opcode, String id) {
        this.parent = parent;
        this.at = at;
        this.type = type;
        this.target = target == null ? "" : String.join(",", target);
        this.slice = slice;
        this.ordinal = ordinal;
        this.opcode = opcode;
        this.id = id;
    }

    /** 未实现：见类注释。 */
    public String getId() {
        throw new UnsupportedOperationException("unimute 垫片未实现 InjectionPointData#getId："
                + "注解取值解析属注入引擎（dev.unimute.inject/**）");
    }

    /** 未实现：见类注释。 */
    public int getOrdinal() {
        throw new UnsupportedOperationException("unimute 垫片未实现 InjectionPointData#getOrdinal："
                + "注解取值解析属注入引擎（dev.unimute.inject/**）");
    }

    /** 未实现：见类注释。 */
    public String get(String key, String defaultValue) {
        throw new UnsupportedOperationException("unimute 垫片未实现 InjectionPointData#get(String, String)："
                + "注解取值解析属注入引擎（dev.unimute.inject/**）");
    }

    /** 未实现：见类注释。 */
    public boolean get(String key, boolean defaultValue) {
        throw new UnsupportedOperationException("unimute 垫片未实现 InjectionPointData#get(String, boolean)："
                + "注解取值解析属注入引擎（dev.unimute.inject/**）");
    }

    /** 上游: 注解原文（未解析）。 */
    public AnnotationNode getAnnotation() {
        return this.parent;
    }

    /** 上游: {@code @At} 的 value（注入点种类）。 */
    public String getAt() {
        return this.at;
    }

    /** 上游: 目标选择器原文。 */
    public String getTarget() {
        return this.target;
    }

    /** 上游: 切片 id。 */
    public String getSlice() {
        return this.slice;
    }

    /** 上游: 目标种类。 */
    public String getType() {
        return this.type;
    }

    /** 上游: 操作码。 */
    public int getOpcode() {
        return this.opcode;
    }
}
