package net.minecraftforge.fml;

/**
 * 上游 fmlcore 1.20.1-47.4.28 的 {@code LogicalSide}（{@code javap -p} 原文：常量 {@code CLIENT}、{@code SERVER}，
 * 方法 {@code isServer()}、{@code isClient()}，顺序也是这个顺序）。全部实现，无未实现成员。
 */
public enum LogicalSide {

    CLIENT(false),
    SERVER(true);

    private final boolean server;

    LogicalSide(boolean server) {
        this.server = server;
    }

    public boolean isServer() {
        return server;
    }

    public boolean isClient() {
        return !server;
    }
}
