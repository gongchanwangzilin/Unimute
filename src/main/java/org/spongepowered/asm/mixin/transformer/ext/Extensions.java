package org.spongepowered.asm.mixin.transformer.ext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.transformer.ext.Extensions}：
 * 扩展点的登记表（语料 30 个制品、84 处引用）。
 *
 * <p><b>真实现</b>：{@code add}、{@code getExtensions}、{@code getActiveExtensions}、{@code select}
 * ——就是「一张有序表 + 谁 active」，不依赖变换管线。模组挂进来的扩展真的进表、查询真的看得见。
 *
 * <p><b>能力缺口（接线缺口，不是未实现成员）</b>：我们的注入引擎（{@code dev.unimute.inject/**}）
 * 不调用这张表的 {@code preApply}/{@code postApply}——挂进来的扩展**不会被执行**。
 * 这条在 {@link #getActiveExtensions()} 的回读面上可见（谁被登记、谁 active），不留「挂上了、静默不生效」。
 */
public class Extensions {

    private final List<IExtension> extensions = new ArrayList<>();

    private final List<IExtension> active = new ArrayList<>();

    /** 上游: 登记一个扩展。 */
    public void add(IExtension extension) {
        if (extension != null) {
            this.extensions.add(extension);
        }
    }

    /** 上游: 登记的扩展（登记顺序）。 */
    public List<IExtension> getExtensions() {
        return Collections.unmodifiableList(this.extensions);
    }

    /** 上游: 本阶段 active 的扩展。 */
    public List<IExtension> getActiveExtensions() {
        return Collections.unmodifiableList(this.active);
    }

    /** 上游: 按环境重建 active 列表（{@code checkActive} 真的会被调用）。 */
    public void select(MixinEnvironment environment) {
        this.active.clear();
        for (IExtension extension : this.extensions) {
            if (extension.checkActive(environment)) {
                this.active.add(extension);
            }
        }
    }

    /** 上游: 导出类到磁盘。未实现——见 {@link Extensions} 类注释里的能力缺口说明。 */
    public void export(MixinEnvironment environment, String name, boolean force, ClassNode classNode) {
        throw new UnsupportedOperationException("unimute 垫片未实现 Extensions#export："
                + "上游把类写进 mixin 的调试导出目录，我们不复刻这套导出；这是能力缺口（我方债），不是类不存在");
    }
}
