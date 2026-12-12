package net.minecraftforge.common.extensions;

import net.minecraft.class_2474;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;

/**
 * Forge 给 {@code TagsProvider.TagAppender} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeTagAppender}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_2474$class_5124}
 * （{@code TagsProvider.TagAppender}）与这里对上。原版只给「加成员」的链式方法；Forge 补上
 * 「加整个标签」「按资源键删」「把自己标记为 replace」这一族，数据生成器写 tag json 时全靠它们。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。成员面与 universal jar 逐个对齐（11 条 default）。
 *
 * <p><b>实现了一部分，其余带码抛</b>，分界很清楚：凡是上游只用原版已有的方法
 * （{@code method_26792} 加标签、{@code method_35922} 加可选标签、{@code method_29177} 取资源键位置（{@code ResourceKey#location}））就能表达的，
 * 都真实现；凡是上游要经过 {@code getInternalBuilder()} / {@code getModID()} 这两条
 * <b>Forge 打在 TagAppender 上的补丁成员</b>的，本宿主读不到（vanilla 字节里没有），一律带码抛。
 * 详见各方法的注释。
 */
public interface IForgeTagAppender<T> {

    /** 上游 {@code private TagsProvider.TagAppender<T> self()}。 */
    @SuppressWarnings("unchecked")
    private class_2474.class_5124<T> self() {
        return (class_2474.class_5124<T>) (Object) this;
    }

    /** 一次加入多个标签：逐个走原版「加标签」那条（{@code method_26792}）。 */
    @SuppressWarnings("unchecked")
    default class_2474.class_5124<T> addTags(class_6862<T>... values) {
        class_2474.class_5124<T> builder = self();
        for (class_6862<T> value : values) {
            builder.method_26792(value);
        }
        return builder;
    }

    /** 加入一个「可选」标签：按位置（{@code comp_327}）转调原版可选那条（{@code method_35922}）。 */
    default class_2474.class_5124<T> addOptionalTag(class_6862<T> value) {
        return self().method_35922(value.comp_327());
    }

    /** 一次加入多个可选标签。 */
    @SuppressWarnings("unchecked")
    default class_2474.class_5124<T> addOptionalTags(class_6862<T>... values) {
        class_2474.class_5124<T> builder = self();
        for (class_6862<T> value : values) {
            builder.method_35922(value.comp_327());
        }
        return builder;
    }

    /** 等价于 {@code replace(true)}（上游原样）。 */
    default class_2474.class_5124<T> replace() {
        return replace(true);
    }

    /**
     * 把这份 tag json 标记成「替换」而不是「追加」。
     *
     * <p><b>带码抛</b>：上游走 {@code self().getInternalBuilder().replace(value)}，而 {@code getInternalBuilder()}
     * 是 Forge 打在 {@code TagAppender} 上的补丁成员——vanilla 的该类只有一个私有的内部 builder 字段，没有取用口。
     */
    default class_2474.class_5124<T> replace(boolean value) {
        throw new UnsupportedOperationException(
                "TAG_APPENDER_INTERNAL_BUILDER_UNIMPLEMENTED: IForgeTagAppender#replace(boolean) —— 上游经 "
                        + "TagAppender#getInternalBuilder() 改内部 builder，该成员是 Forge 补丁新增，本宿主不改原版字节");
    }

    /**
     * 把一个元素 ID 加进 tag json 的 remove 列表。
     *
     * <p><b>带码抛</b>：上游走 {@code getInternalBuilder().removeElement(location, getModID())}，
     * 两条都是 Forge 补丁成员。
     */
    default class_2474.class_5124<T> remove(class_2960 location) {
        throw new UnsupportedOperationException(
                "TAG_APPENDER_INTERNAL_BUILDER_UNIMPLEMENTED: IForgeTagAppender#remove(ResourceLocation) —— 上游经 "
                        + "getInternalBuilder().removeElement(...) 与 getModID()，两者都是 Forge 补丁新增（location=" + location + "）");
    }

    /** 一次删多个元素 ID：逐个走上面那条（它自己会抛，所以这一条同样是响亮的失败，而不是静默少删）。 */
    @SuppressWarnings("unchecked")
    default class_2474.class_5124<T> remove(class_2960 first, class_2960... locations) {
        this.remove(first);
        for (class_2960 location : locations) {
            this.remove(location);
        }
        return self();
    }

    /** 按资源键删：上游把资源键折成位置（{@code method_135782}）再走上面那条。 */
    default class_2474.class_5124<T> remove(class_5321<T> resourceKey) {
        this.remove(resourceKey.method_29177());
        return self();
    }

    /** 一次按多个资源键删。 */
    @SuppressWarnings("unchecked")
    default class_2474.class_5124<T> remove(class_5321<T> firstResourceKey, class_5321<T>... resourceKeys) {
        this.remove(firstResourceKey.method_29177());
        for (class_5321<T> resourceKey : resourceKeys) {
            this.remove(resourceKey.method_29177());
        }
        return self();
    }

    /**
     * 把一个标签加进 tag json 的 remove 列表。
     *
     * <p><b>带码抛</b>：上游走 {@code getInternalBuilder().removeTag(...)} + {@code getModID()}，两条都是补丁成员。
     */
    default class_2474.class_5124<T> remove(class_6862<T> tag) {
        throw new UnsupportedOperationException(
                "TAG_APPENDER_INTERNAL_BUILDER_UNIMPLEMENTED: IForgeTagAppender#remove(TagKey) —— 上游经 "
                        + "getInternalBuilder().removeTag(...) 与 getModID()，两者都是 Forge 补丁新增（tag=" + tag + "）");
    }

    /** 一次删多个标签。 */
    @SuppressWarnings("unchecked")
    default class_2474.class_5124<T> remove(class_6862<T> first, class_6862<T>... tags) {
        this.remove(first);
        for (class_6862<T> tag : tags) {
            this.remove(tag);
        }
        return self();
    }
}
