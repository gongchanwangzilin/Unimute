package dev.unimute.boot;

/**
 * 夹具：故意让 {@code staticCheck} 红的探针，只为证明 ci.yml 里
 * 「Give the runner a git identity」那步写了 {@code if: always()} 之后，
 * 在 {@code Compile and static check} 红的情况下仍然执行。
 *
 * <p>规矩：这是**夹具**，不是产品代码；本笔永不合并（见 PR 正文）。
 * 红灯来自 {@code catch} 既不抛出也不生成拒绝记录（SC002），以及以默认值兜底返回（SC004）。
 */
public final class StaticCheckRedProbe {
    private StaticCheckRedProbe() {
    }

    public static int probe() {
        try {
            return Integer.parseInt("probe");
        } catch (NumberFormatException e) {
            System.nanoTime();
            return 0;
        }
    }
}
