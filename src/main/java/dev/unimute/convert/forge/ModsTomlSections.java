package dev.unimute.convert.forge;

import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.List;

/**
 * 一份 {@code META-INF/mods.toml} / {@code META-INF/neoforge.mods.toml} 里
 * <b>{@code [[mods]]} 各节声明了什么</b>——装载单元层读这个。
 *
 * <p><b>为什么单独一个类，而不是让单元层自己解析 TOML</b>：{@link ModsTomlScan} 是包内可见的，
 * 它回答的是「这一块归哪个去向（模组 / 混入 / 依赖 / 不支持）」，而单元层只问「第几节、写了哪个 modId、
 * 哪个版本、哪个侧别」。给它一个窄的公开入口，好过让单元层再写一遍 TOML 解析——仓里已经有两份 TOML
 * 分词器（{@code depend.NeoForgeModsToml} 与它的包装 {@link ModsTomlScan}），第三份只会让两边继续分叉。
 *
 * <p><b>这里的失败不是判决</b>：结构读不出来时只留一行说明并交出空表，<b>不</b>在这里拒绝——
 * 「这份 toml 到底能不能转换」由 {@link ForgeConverter} 那一条路判定（{@code FORGE_MOD_METADATA_INVALID}），
 * 两个地方各自判一次会让同一条坏声明有两个码、两种归因。
 */
public final class ModsTomlSections {

    private ModsTomlSections() {}

    /**
     * 一份 {@code [[mods]]} 节的声明。
     *
     * @param index   它在这份描述符里的第几节（从 0 起，按出现顺序），节指针 {@code /mods/<index>} 由它拼出
     * @param modId   该节写的 {@code modId} 原文；<b>没写</b>的节不会出现在结果里（见 {@link Result#notes()}）
     * @param version 该节写的 {@code version} 原文；{@code ${file.jarVersion}} 这类占位符<b>原样保留</b>，
     *                代入是转换器在 Mod 级做的事（{@code ForgeConverter#resolveVersion}）
     * @param side    该节的侧别：顶层 {@code clientSideOnly=true} 时是 {@link UmIr.Side#CLIENT}，
     *                否则 {@link UmIr.Side#BOTH}（Forge 1.20.1 的缺省是两侧）
     */
    public record Section(int index, String modId, String version, UmIr.Side side) {}

    /**
     * 一次读取的结果。
     *
     * @param sections 读得到的节，按出现顺序
     * @param notes    读不全时的说明行（结构问题、缺键），一行一条；<b>这些行不是拒绝</b>
     */
    public record Result(List<Section> sections, List<String> notes) {
        public Result {
            sections = List.copyOf(sections);
            notes = List.copyOf(notes);
        }
    }

    /** 读一份 toml 的 {@code [[mods]]} 各节。空串（没有该描述符）返回空结果。 */
    public static Result of(String toml, String descriptor) {
        List<String> notes = new ArrayList<>();
        ModsTomlScan.Scanned scan = ModsTomlScan.Scanned.of(toml);
        for (ModsTomlScan.Issue issue : scan.issues()) {
            notes.add("装载单元：" + descriptor + " 的结构问题（不据此拒绝，拒绝由转换器那条路给出）"
                    + " code=" + issue.code() + " detail=" + issue.detail());
        }
        UmIr.Side side = scan.clientSideOnly().orElse(false) ? UmIr.Side.CLIENT : UmIr.Side.BOTH;
        List<Section> sections = new ArrayList<>();
        List<ModsTomlScan.ParsedTable> tables = scan.modTables();
        for (int index = 0; index < tables.size(); index++) {
            ModsTomlScan.ParsedTable table = tables.get(index);
            ModsTomlScan.Field modId = table.fields().get("modId");
            ModsTomlScan.Field version = table.fields().get("version");
            if (modId == null || version == null) {
                notes.add("装载单元：" + descriptor + "/mods/" + index + " 缺 "
                        + (modId == null ? "modId" : "version")
                        + "，这一节无法成为一个单元（原文在第 " + table.startLine() + " 行起）");
                continue;
            }
            sections.add(new Section(index, modId.value(), version.value(), side));
        }
        return new Result(sections, notes);
    }
}
