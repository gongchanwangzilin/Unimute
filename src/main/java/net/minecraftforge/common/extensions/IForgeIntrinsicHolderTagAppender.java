package net.minecraftforge.common.extensions;

import net.minecraft.class_2474;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraft.class_7889;

/**
 * Forge 给 {@code IntrinsicHolderTagsProvider.IntrinsicTagAppender} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeIntrinsicHolderTagAppender}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_7889$class_7890}
 * （{@code IntrinsicHolderTagsProvider.IntrinsicTagAppender}）与这里对上。它是 {@link IForgeTagAppender}
 * 的子接口：原版这一类已经能按「元素本身」删（{@code method_46829}），Forge 再把父接口那一族链式方法
 * 逐个重写成返回本类型的协变版本，好让 `builder.remove(x).addTags(y)` 这种链不断。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>会抛的成员</b>：{@link #getKey}（上游是抽象声明），其余成员要么转调原版、要么转调父接口（父接口那几条里
 * 依赖补丁成员的会照样抛，见 {@link IForgeTagAppender}）。
 */
public interface IForgeIntrinsicHolderTagAppender<T> extends IForgeTagAppender<T> {

    /** 上游 {@code private IntrinsicHolderTagsProvider.IntrinsicTagAppender<T> self()}。 */
    @SuppressWarnings("unchecked")
    private class_7889.class_7890<T> self() {
        return (class_7889.class_7890<T>) (Object) this;
    }

    /**
     * 这个元素对应的资源键。
     *
     * <p><b>带码抛</b>：上游这里是<b>抽象声明</b>（方法体在 {@code IntrinsicHolderTagsProvider} 里，由补丁让那个类实现）。
     * 本宿主不做成员注入，抽象声明在运行期是 {@code AbstractMethodError}（无码、无成员名）；带码抛能说清缺哪一格，
     * 而返回一个假键会让删错元素——那比抛更贵。
     */
    default class_5321<T> getKey(T value) {
        throw new UnsupportedOperationException(
                "TAG_APPENDER_GETKEY_UNIMPLEMENTED: IForgeIntrinsicHolderTagAppender#getKey —— 上游声明为抽象，"
                        + "实现位于补丁后的 IntrinsicHolderTagsProvider（本宿主无成员注入）");
    }

    /** 按元素删：折成资源键走父接口那条（上游原样）。 */
    default class_7889.class_7890<T> remove(T entry) {
        return remove(this.getKey(entry));
    }

    /** 一次按多个元素删。 */
    @SuppressWarnings("unchecked")
    default class_7889.class_7890<T> remove(T first, T... entries) {
        this.remove(first);
        for (T entry : entries) {
            this.remove(entry);
        }
        return self();
    }

    @Override
    @SuppressWarnings("unchecked")
    default class_7889.class_7890<T> addTags(class_6862<T>... values) {
        IForgeTagAppender.super.addTags(values);
        return self();
    }

    @Override
    default class_7889.class_7890<T> replace() {
        IForgeTagAppender.super.replace();
        return self();
    }

    @Override
    default class_7889.class_7890<T> replace(boolean value) {
        IForgeTagAppender.super.replace(value);
        return self();
    }

    @Override
    default class_7889.class_7890<T> remove(class_2960 location) {
        IForgeTagAppender.super.remove(location);
        return self();
    }

    @Override
    @SuppressWarnings("unchecked")
    default class_7889.class_7890<T> remove(class_2960 first, class_2960... locations) {
        IForgeTagAppender.super.remove(first, locations);
        return self();
    }

    @Override
    default class_7889.class_7890<T> remove(class_5321<T> resourceKey) {
        IForgeTagAppender.super.remove(resourceKey);
        return self();
    }

    @Override
    @SuppressWarnings("unchecked")
    default class_7889.class_7890<T> remove(class_5321<T> firstResourceKey, class_5321<T>... resourceKeys) {
        IForgeTagAppender.super.remove(firstResourceKey, resourceKeys);
        return self();
    }

    @Override
    default class_7889.class_7890<T> remove(class_6862<T> tag) {
        IForgeTagAppender.super.remove(tag);
        return self();
    }

    @Override
    @SuppressWarnings("unchecked")
    default class_7889.class_7890<T> remove(class_6862<T> first, class_6862<T>... tags) {
        IForgeTagAppender.super.remove(first, tags);
        return self();
    }
}
