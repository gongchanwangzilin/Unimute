package net.fabricmc.loader.api.metadata;

import net.fabricmc.api.EnvType;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code ModEnvironment}：模组声明的侧别。
 *
 * <p>{@link #matches(EnvType)} 按上游语义：{@code UNIVERSAL} 两侧都成立，其余与给定侧相同才成立。
 */
public enum ModEnvironment {
    CLIENT,
    SERVER,
    UNIVERSAL;

    public boolean matches(EnvType type) {
        return switch (this) {
            case UNIVERSAL -> true;
            case CLIENT -> type == EnvType.CLIENT;
            case SERVER -> type == EnvType.SERVER;
        };
    }
}
