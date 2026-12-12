package net.minecraftforge.common.extensions;

import java.util.function.Consumer;
import net.minecraft.class_161;
import net.minecraft.class_2960;
import net.minecraftforge.common.data.ExistingFileHelper;

/**
 * Forge 给 {@code Advancement.Builder} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeAdvancementBuilder}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_161$class_162}
 * （{@code Advancement.Builder}）与这里对上。原版的 {@code build(ResourceLocation)} 只负责造对象；
 * Forge 补一条「造完顺手交给保存器」的路径，数据生成器每一件成就都调它。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>会抛的成员</b>：{@link #save}，理由见该方法的注释。
 */
public interface IForgeAdvancementBuilder {

    /** 上游 {@code private Advancement.Builder self()}。 */
    @SuppressWarnings("unchecked")
    private class_161.class_162 self() {
        return (class_161.class_162) (Object) this;
    }

    /**
     * 造出这个成就并交给保存器；父成就必须已经存在，否则上游抛 {@code IllegalStateException}。
     *
     * <p><b>为什么带码抛</b>：上游这一格做的是三件事——用 {@code ExistingFileHelper#exists} 问「父成就在册吗」、
     * 造一个只用于这项判定的<b>占位父成就</b>、再把真正的成就交给 {@code saver}。它整条链的出口是
     * 「把 JSON 落到数据生成的输出目录」，而本宿主<b>不运行数据生成</b>：我们既没有 {@code PackOutput}，
     * 也没有一个能接收 {@code saver} 的写出方。
     *
     * <p>所以这里既不造占位父成就（那是为了一次文件检查而凭空造对象，造出来的东西会顺着
     * {@code Consumer<Advancement>} 流到调用方手里），也不假装保存成功。数据生成接线之前，这一格就是债，
     * 带码抛至少让日志里留下「我们没做到」的一行；而返回一个没被保存的成就，调用方会以为写成功了。
     */
    default class_161 save(Consumer<class_161> saver, class_2960 id, ExistingFileHelper fileHelper) {
        throw new UnsupportedOperationException(
                "ADVANCEMENT_BUILDER_SAVE_UNSUPPORTED: IForgeAdvancementBuilder#save —— 上游把产出的成就交给 saver"
                        + "（id=" + id + "），本宿主不运行数据生成、没有接收方；占位父成就与假成功都会让调用方以为写成了");
    }
}
