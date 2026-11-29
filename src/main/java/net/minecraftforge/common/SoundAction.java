package net.minecraftforge.common;

/**
 * 一种「声音动作」（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.SoundAction}）。
 *
 * <p>上游形状：按名字标识的一个小值对象，常量放在 {@link SoundActions}（{@code BUCKET_EMPTY}、
 * {@code BUCKET_FILL}、{@code BUCKET_EMPTY_LAVA}…）。{@code FluidType#getSound(SoundAction)} 用它查表，
 * 所以它是流体类型的形参——类型缺席就是整条「该流体倒出来什么声音」断掉。
 *
 * <p>语义按上游：**同一个名字就是同一个动作**（值相等），但常量本身是单例（身份相等也成立），
 * 两条判据在 {@link SoundActions} 的常量上同时为真。
 */
public final class SoundAction {

    private final String name;

    public SoundAction(String name) {
        this.name = name;
    }

    /** 这个名字就是它在声音表里的键。 */
    public String getName() {
        return name;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SoundAction action && name.equals(action.name);
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return "SoundAction[" + name + "]";
    }
}
