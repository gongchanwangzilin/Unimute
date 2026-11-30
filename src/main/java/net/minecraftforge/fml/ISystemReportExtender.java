package net.minecraftforge.fml;

import java.util.function.Supplier;

/**
 * 上游 fmlcore 1.20.1-47.4.28 原文：
 * {@code public interface ISystemReportExtender extends Supplier<String>}，成员 {@code String getLabel()}、
 * {@code default boolean isActive()}。全部实现（{@code isActive} 的默认值按上游是 {@code true}）。
 */
public interface ISystemReportExtender extends Supplier<String> {

    String getLabel();

    default boolean isActive() {
        return true;
    }
}
