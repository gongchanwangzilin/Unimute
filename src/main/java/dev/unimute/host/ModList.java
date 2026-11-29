package dev.unimute.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 模组列表的唯一数据源：加载器自身 + 每个模组的身份、来源格式、状态与未承载声明。
 *
 * <p>这份列表<b>不能各算一遍</b>：界面、启动日志、加载报告读的是同一批对象——{@link UmIr.Mod}
 * 提供身份与来源格式，{@link HostRunner.Report} 提供缺口，拒绝记录提供失败码。任何一处另算一份，
 * 都会立刻出现「界面说 PASS、日志说 degraded」这类假账。
 *
 * <p>加载器自身永远排第一行、不可移除：即使一个模组都没装，它也是这个加载器的第一条登记。
 *
 * <p>状态只有三种，与加载报告的三种结论一一对应：
 * <ul>
 *   <li>{@link Status#PASS}：全部声明都被承载；</li>
 *   <li>{@link Status#DEGRADED}：模组整体可用，但有 N 条声明没承载（逐条见 {@link Entry#gaps()}）；</li>
 *   <li>{@link Status#REFUSED}：带了拒绝码，这个模组没有被加载。</li>
 * </ul>
 */
public final class ModList {

    /** 加载器自身的模组标识：固定、不可移除、永远第一行。 */
    public static final String LOADER_ID = "unimute";
    public static final String LOADER_NAME = "Unimute";
    /** 加载器自身在列表里的来源格式：它不是被转换来的模组，标成「原生（本加载器）」。 */
    public static final String LOADER_SOURCE = "原生（本加载器）";

    public enum Status {
        PASS,
        DEGRADED,
        REFUSED
    }

    /**
     * 一行模组登记。
     *
     * @param id           模组标识；加载器自身为 {@value #LOADER_ID}
     * @param name         显示名
     * @param version      版本
     * @param sourceFormat 来源格式：{@code FABRIC} / {@code NEOFORGE} / {@code FORGE}，或加载器自身的
     *                     {@value #LOADER_SOURCE}
     * @param status       加载结论
     * @param code         仅 {@link Status#REFUSED} 时有值：拒绝码
     * @param gaps         仅 {@link Status#DEGRADED} 时有值：未承载的声明
     */
    public record Entry(
            String id,
            String name,
            String version,
            String sourceFormat,
            Status status,
            String code,
            List<HostRunner.Gap> gaps) {

        public Entry {
            requireText(id, "entry.id");
            requireText(name, "entry.name");
            requireText(version, "entry.version");
            requireText(sourceFormat, "entry.sourceFormat");
            Objects.requireNonNull(status, "entry.status");
            gaps = List.copyOf(Objects.requireNonNull(gaps, "entry.gaps"));
            if (status == Status.REFUSED && (code == null || code.isBlank())) {
                throw new IllegalArgumentException("REFUSED 的条目必须带拒绝码: " + id);
            }
            if (status != Status.REFUSED && code != null && !code.isBlank()) {
                throw new IllegalArgumentException("只有 REFUSED 的条目才带拒绝码: " + id);
            }
        }

        /** 加载器自身：不可移除，永远第一行。 */
        public boolean isLoader() {
            return LOADER_ID.equals(id);
        }

        /** 界面与日志共用的一行文本：{@code PASS} / {@code PASS(degraded, N gaps)} / {@code REFUSED(code)}。 */
        public String statusLabel() {
            return switch (status) {
                case PASS -> "PASS";
                case DEGRADED -> "PASS(degraded, " + gaps.size() + " gaps)";
                case REFUSED -> "REFUSED(" + code + ")";
            };
        }

        /** 一行可读登记：{@code <序号> <id> <name> <version> <来源格式> <状态>}。 */
        public String line(int index) {
            return "modlist " + index + " " + id + " " + name + " " + version + " " + sourceFormat + " "
                    + statusLabel();
        }
    }

    private ModList() {}

    /**
     * 由一次加载的同一批事实构造列表：加载器自身第一行，其余按模组标识升序。
     *
     * @param loaderVersion 加载器版本（显示用）
     * @param mods          已放行的 UMIR
     * @param report        {@link HostRunner} 的加载报告（缺口从这里取，不另算）
     * @param refusals      拒绝记录（失败码从这里取，不另算）
     */
    public static List<Entry> of(
            String loaderVersion, List<UmIr.Mod> mods, HostRunner.Report report, List<LoadRefusal> refusals) {
        Objects.requireNonNull(loaderVersion, "loaderVersion");
        Objects.requireNonNull(mods, "mods");
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(refusals, "refusals");

        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(LOADER_ID, LOADER_NAME, loaderVersion, LOADER_SOURCE, Status.PASS, null, List.of()));

        Map<String, List<HostRunner.Gap>> gapsByMod = new LinkedHashMap<>();
        for (HostRunner.Gap gap : report.gaps()) {
            gapsByMod.computeIfAbsent(gap.modId(), key -> new ArrayList<>()).add(gap);
        }
        Map<String, String> codeByMod = new LinkedHashMap<>();
        for (LoadRefusal refusal : refusals) {
            codeByMod.putIfAbsent(refusal.subject(), refusal.code());
        }

        List<UmIr.Mod> ordered = new ArrayList<>(mods);
        ordered.sort(Comparator.comparing(mod -> mod.mod().id()));
        for (UmIr.Mod mod : ordered) {
            String id = mod.mod().id();
            List<HostRunner.Gap> gaps = List.copyOf(gapsByMod.getOrDefault(id, List.of()));
            String code = codeByMod.get(id);
            Status status = code != null ? Status.REFUSED : gaps.isEmpty() ? Status.PASS : Status.DEGRADED;
            entries.add(new Entry(
                    id,
                    mod.mod().name() == null || mod.mod().name().isBlank() ? id : mod.mod().name(),
                    mod.mod().version(),
                    mod.sourceLoader(),
                    status,
                    status == Status.REFUSED ? code : null,
                    status == Status.DEGRADED ? gaps : List.of()));
        }
        return List.copyOf(entries);
    }

    /** 列表整体的一行摘要：{@code modlist total=N degraded=D refused=R}。 */
    public static String summary(List<Entry> entries) {
        int degraded = 0;
        int refused = 0;
        for (Entry entry : entries) {
            if (entry.status() == Status.DEGRADED) {
                degraded++;
            }
            if (entry.status() == Status.REFUSED) {
                refused++;
            }
        }
        return "modlist total=" + entries.size() + " degraded=" + degraded + " refused=" + refused;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("ModList 字段不得为空: " + field);
        }
    }
}
