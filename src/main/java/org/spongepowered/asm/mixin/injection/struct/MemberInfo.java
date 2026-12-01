package org.spongepowered.asm.mixin.injection.struct;

import org.spongepowered.asm.mixin.injection.selectors.ISelectorContext;
import org.spongepowered.asm.mixin.injection.selectors.MatchResult;
import org.spongepowered.asm.mixin.refmap.IReferenceMapper;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.struct.MemberInfo} 声明面：
 * 一条「成员引用」（{@code owner.name(desc)} 或裸名）。
 *
 * <p><b>已实现</b>：字段与 {@code toString()}——把 owner/name/desc 拼回上游那种可读形态。
 * <b>未实现、调用即抛</b>：{@code parse}（两个重载）与 {@code matches}。解析要处理「裸名 / 带 owner /
 * 带描述符 / 通配」四种形态与 refmap 的上下文栈，匹配要按继承链归位——这两件事在我们的注入引擎
 * （{@code dev.unimute.inject/**}）里已经有一份用 IR 做的实现，垫片里再造一份会静默分叉。
 */
public class MemberInfo {

    /** 上游: 解析后的 owner（内部名，可空）。 */
    public final String owner;

    /** 上游: 成员名。 */
    public final String name;

    /** 上游: 描述符（可空）。 */
    public final String desc;

    /** 上游: 是否匹配任意（{@code @Pseudo} / 通配那一档）。 */
    public final boolean matchAll;

    public MemberInfo(String name, String desc, String owner, boolean matchAll) {
        this.name = name;
        this.desc = desc;
        this.owner = owner;
        this.matchAll = matchAll;
    }

    public MemberInfo(String name, String desc, String owner) {
        this(name, desc, owner, false);
    }

    public MemberInfo(String name, boolean matchAll) {
        this(name, null, null, matchAll);
    }

    public MemberInfo(String name) {
        this(name, null, null, false);
    }

    /** 未实现：见类注释。 */
    public static MemberInfo parse(String string, ISelectorContext context) {
        throw new UnsupportedOperationException("unimute 垫片未实现 MemberInfo.parse(String, ISelectorContext)："
                + "引用解析属注入引擎（dev.unimute.inject/**），本垫片只作答声明面");
    }

    /** 未实现：见类注释。 */
    public static MemberInfo parse(String string, IReferenceMapper mapper, String context) {
        throw new UnsupportedOperationException("unimute 垫片未实现 MemberInfo.parse(String, IReferenceMapper, String)："
                + "引用解析属注入引擎（dev.unimute.inject/**），本垫片只作答声明面");
    }

    /** 未实现：见类注释。 */
    public MatchResult matches(String owner, String name, String desc) {
        throw new UnsupportedOperationException("unimute 垫片未实现 MemberInfo#matches(String, String, String)："
                + "继承链归位属注入引擎（dev.unimute.inject/**），本垫片只作答声明面");
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        if (this.owner != null) {
            sb.append(this.owner).append('.');
        }
        sb.append(this.name);
        if (this.desc != null) {
            sb.append(this.desc);
        }
        return sb.toString();
    }
}
