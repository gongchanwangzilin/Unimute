package dev.unimute.host.packs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资源层台账：哪些路径被盖住、哪些是合并语义、哪些只是同一个模组的两个构建。
 *
 * <p><b>为什么台账在装载期就定下来</b>：启动摘要要能一行一条地说出来，而资源在游戏里被读走的时机很晚，
 * 那时再算等于把「我们放弃了什么」藏进一次查询的副作用里。台账只算一次，摘要与 {@code unimute-report.json}
 * 读的是同一份。
 *
 * <p><b>同名不等于冲突</b>（2026-12-02 语料：61441 条条目、52332 条路径、8855 条同名，其中 8706 条是同一模组的
 * 两个加载器构建）。所以判据先归一到模组：同 modId 的多份制品算「同族重复」，只记一行计数，
 * 不逐条占用摘要；只有不同模组抢同一路径才是包优先级问题，逐条列。
 *
 * <p><b>这里没有「内容相同」的判断</b>：同族重复只比了路径名，没比字节。台账不许写「内容相同」。
 */
public final class PackLedger {

    /** 摘要里逐条列出的上限：真整合包可能出现上千条同名，摘要给人看，全量进 {@code unimute-report.json}。 */
    public static final int SUMMARY_CAP = 200;

    private final List<String> overrideLines;
    private final List<String> mergeLines;
    private final List<String> familyLines;
    private final List<String> illegalLines;
    private final int resources;
    private final int data;

    private PackLedger(List<String> overrideLines, List<String> mergeLines, List<String> familyLines,
            List<String> illegalLines, int resources, int data) {
        this.overrideLines = List.copyOf(overrideLines);
        this.mergeLines = List.copyOf(mergeLines);
        this.familyLines = List.copyOf(familyLines);
        this.illegalLines = List.copyOf(illegalLines);
        this.resources = resources;
        this.data = data;
    }

    public static PackLedger of(ModResourceIndex index) {
        List<String> overrides = new ArrayList<>();
        List<String> merges = new ArrayList<>();
        List<String> family = new ArrayList<>();
        for (boolean dataSide : new boolean[] {false, true}) {
            for (Map.Entry<String, ModResourceIndex.Owner> found : index.byPath(dataSide).entrySet()) {
                String path = found.getKey();
                ModResourceIndex.Owner owner = found.getValue();
                List<String> mods = ModResourceIndex.modIds(owner);
                if (owner.entries().size() < 2) {
                    continue;
                }
                if (mods.size() < 2) {
                    family.add("pack-same-family path=" + path + " mod=" + mods.get(0)
                            + " artifacts=" + artifactsOf(owner));
                    continue;
                }
                if (ModResourceIndex.isMerged(path)) {
                    merges.add("pack-merge path=" + path + " packs=" + String.join(",", mods));
                    continue;
                }
                overrides.add("pack-override path=" + path + " winner=" + mods.get(mods.size() - 1)
                        + " loser=" + String.join(",", mods.subList(0, mods.size() - 1)));
            }
        }
        List<String> illegal = new ArrayList<>();
        for (String path : index.illegalPaths()) {
            illegal.add("pack-illegal-path entry=" + path
                    + " reason=条目名不是合法的包内路径（不服务、不落盘）");
        }
        return new PackLedger(overrides, merges, family, illegal,
                index.resources().size(), index.data().size());
    }

    private static String artifactsOf(ModResourceIndex.Owner owner) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ModResourceIndex.Entry entry : owner.entries()) {
            counts.merge(entry.fileName(), 1, Integer::sum);
        }
        List<String> parts = new ArrayList<>();
        counts.forEach((name, count) -> parts.add(name + (count > 1 ? "x" + count : "")));
        return String.join(",", parts);
    }

    /** 台账行，摘要用：逐条列，超过 {@link #SUMMARY_CAP} 时截断并给出一行剩余计数。 */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        lines.addAll(capped("pack-override", overrideLines));
        lines.addAll(capped("pack-merge", mergeLines));
        if (!familyLines.isEmpty()) {
            lines.add("pack-same-family count=" + familyLines.size()
                    + "（同 modId 的多份制品，不是跨模组覆盖）");
        }
        lines.addAll(illegalLines);
        return lines;
    }

    /** 全量台账行（{@code unimute-report.json} 用）：不截断。 */
    public List<String> allLines() {
        List<String> lines = new ArrayList<>();
        lines.addAll(overrideLines);
        lines.addAll(mergeLines);
        lines.addAll(familyLines);
        lines.addAll(illegalLines);
        return lines;
    }

    private static List<String> capped(String kind, List<String> lines) {
        if (lines.size() <= SUMMARY_CAP) {
            return lines;
        }
        List<String> kept = new ArrayList<>(lines.subList(0, SUMMARY_CAP));
        kept.add(kind + "-more count=" + (lines.size() - SUMMARY_CAP));
        return kept;
    }

    /**
     * 计数行。{@code skipped} 与 {@code reasons} 必须一起给：0 条跳过要自己说 0——
     * 「没有跳过」与「没查」在报表上是两回事。
     */
    public String summary() {
        return "pack-summary resources=" + resources + " data=" + data
                + " overrides=" + overrideLines.size() + " merges=" + mergeLines.size()
                + " same_family=" + familyLines.size() + " illegal_paths=" + illegalLines.size()
                + " skipped=" + illegalLines.size()
                + " reasons:" + (illegalLines.isEmpty() ? "-" : "illegal-path");
    }

    /** 跨模组覆盖条数（{@code --strict} 下升级为拒绝的对象，见主导者 2026-12-02 裁定）。 */
    public int overrides() {
        return overrideLines.size();
    }

    public int merges() {
        return mergeLines.size();
    }
}
