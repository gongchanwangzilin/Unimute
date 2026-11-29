package net.minecraftforge.fml;

/**
 * 模组容器（对标 Forge 1.20.1 的 {@code net.minecraftforge.fml.ModContainer} 的只读面）。
 *
 * <p>已实现：{@link #getModId()}。未实现的成员不在此声明——返回假值会让模组按错误状态分支，
 * 那比缺成员更难查。
 */
public interface ModContainer {

    /** 模组 id。 */
    String getModId();
}
