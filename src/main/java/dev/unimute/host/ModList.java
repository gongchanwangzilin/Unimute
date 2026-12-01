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
 * 模组列表的唯一数据源：加载器自身 + 每个模组的身份、原加载器、状态、缺口与运行台账。
 *
 * <p>这份列表<b>不能各算一遍</b>：身份与来源格式来自 {@link UmIr.Mod}，缺口与运行台账来自
 * {@link HostRunner.Report}，失败码来自拒绝记录的 subject。界面、启动日志、加载报告共用同一批事实——
 * 否则马上就会出现「界面说 PASS、日志说 degraded」这类假账。
 *
 * <p>「原加载器」是一等公民：我们是三种格式的统一入口，模组原本写给谁决定了它走哪条代码路径，
 * 所以这一栏与版本要求一起显示，不是脚注。加载器自身的条目显示「原生（本加载器）」。
 *
 * <p>状态只有三种：{@link Status#PASS}、{@link Status#DEGRADED}（带 N 条缺口）、{@link Status#REFUSED}（带码）。
 */
public final class ModList {

    /** 加载器自身的模组标识：固定、不可移除、永远第一行。 */
    public static final String LOADER_ID = "unimute";
    public static final String LOADER_NAME = "Unimute";
    /** 加载器自身在列表里的原加载器一栏：它不是被转换来的模组。 */
    public static final String LOADER_SOURCE = "原生（本加载器）";
    /** 元数据没给简介时的显示文本；不是错误，也不是默认值兜底——它就是「没有简介」这个事实。 */
    public static final String NO_DESCRIPTION = "（元数据未提供简介）";

    public enum Status {
        PASS,
        DEGRADED,
        REFUSED
    }

    /**
     * 运行台账：入口点个数来自 UMIR，其余来自加载报告，注入三态是整次运行的计数。
     *
     * @param registrationsMeasured 注册栏量过没有。{@code false} 时界面印 {@code UNKNOWN} 而不是 0
     *                              ——装配点没接线时，0 的来处是「没有输入」，不是「没有落地」。
     *                              <b>三栏各自成立</b>：事件栏端到端量过不等于注册栏量过，折回一个布尔就会
     *                              让「我们没量」和「我们没有落地」重新混成一个数
     */
    public record RuntimeLedger(
            int entrypoints,
            int registrations,
            int subscriptions,
            int clientHooks,
            InjectionTally injection,
            boolean registrationsMeasured,
            boolean subscriptionsMeasured,
            boolean clientHooksMeasured) {

        /** 「哪一栏量过没有」的家：三栏各自成立，不许折回一个布尔。 */
        public enum Column {
            REGISTRATIONS,
            SUBSCRIPTIONS,
            CLIENT_HOOKS
        }

        public RuntimeLedger {
            Objects.requireNonNull(injection, "ledger.injection");
        }

        /** 三个计数确实量过时的调用点。 */
        public RuntimeLedger(
                int entrypoints, int registrations, int subscriptions, int clientHooks, InjectionTally injection) {
            this(entrypoints, registrations, subscriptions, clientHooks, injection, true, true, true);
        }

        /** 某一栏量过没有。 */
        public boolean measured(Column column) {
            return switch (column) {
                case REGISTRATIONS -> registrationsMeasured;
                case SUBSCRIPTIONS -> subscriptionsMeasured;
                case CLIENT_HOOKS -> clientHooksMeasured;
            };
        }

        /** 一个有量过的数，或者 {@code UNKNOWN}：两者在日志里必须长得不一样。 */
        private static String count(int value, boolean measured) {
            return measured ? Integer.toString(value) : "UNKNOWN";
        }

        public String registrationsText() {
            return count(registrations, registrationsMeasured);
        }

        public String subscriptionsText() {
            return count(subscriptions, subscriptionsMeasured);
        }

        public String clientHooksText() {
            return count(clientHooks, clientHooksMeasured);
        }
    }

    /** 注入三态计数（整次运行）。三种状态分开，绝不合并：LOCATED 不是 APPLIED。 */
    public record InjectionTally(int applied, int located, int refused) {

        public static InjectionTally none() {
            return new InjectionTally(0, 0, 0);
        }

        public String label() {
            return "APPLIED=" + applied + " LOCATED=" + located + " REFUSED=" + refused;
        }
    }

    /**
     * 一行模组登记。
     *
     * @param id                模组标识；加载器自身为 {@value #LOADER_ID}
     * @param name              显示名
     * @param version           版本
     * @param sourceFormat      原加载器：{@code FABRIC} / {@code NEOFORGE} / {@code FORGE} / {@value #LOADER_SOURCE}
     * @param loaderRequirement 对原加载器的版本要求（fabric 的 {@code depends.fabricloader}、forge 的
     *                          {@code loaderVersion}）；没有声明时为空串
     * @param description       简介；元数据未提供时为 {@value #NO_DESCRIPTION}
     * @param iconPath          图标在制品内的路径；没有声明时为空串。图标只从制品内读，不联网
     * @param status            加载结论
     * @param code              仅 {@link Status#REFUSED} 时有值：拒绝码
     * @param gaps              仅 {@link Status#DEGRADED} 时有值：未承载的声明
     * @param ledger            运行台账
     */
    public record Entry(
            String id,
            String name,
            String version,
            String sourceFormat,
            String loaderRequirement,
            String description,
            String iconPath,
            Status status,
            String code,
            List<HostRunner.Gap> gaps,
            RuntimeLedger ledger) {

        public Entry {
            requireText(id, "entry.id");
            requireText(name, "entry.name");
            requireText(version, "entry.version");
            requireText(sourceFormat, "entry.sourceFormat");
            loaderRequirement = loaderRequirement == null ? "" : loaderRequirement;
            description = description == null || description.isBlank() ? NO_DESCRIPTION : description;
            iconPath = iconPath == null ? "" : iconPath;
            Objects.requireNonNull(status, "entry.status");
            gaps = List.copyOf(Objects.requireNonNull(gaps, "entry.gaps"));
            Objects.requireNonNull(ledger, "entry.ledger");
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

        /** 界面与日志共用的状态文本：{@code PASS} / {@code PASS(degraded, N gaps)} / {@code REFUSED(code)}。 */
        public String statusLabel() {
            return switch (status) {
                case PASS -> "PASS";
                case DEGRADED -> "PASS(degraded, " + gaps.size() + " gaps)";
                case REFUSED -> "REFUSED(" + code + ")";
            };
        }

        /** 一行可读登记：{@code modlist <序号> <id> <名称> <版本> <原加载器> <状态>}。 */
        public String line(int index) {
            // 加载器自己那一行要能一眼认出（UNIM-56 的 Mods 屏按这一栏把「我们是加载器」与模组分开）。
            return "modlist " + index + " " + id + " " + name + " " + version + " " + sourceFormat + " "
                    + (isLoader() ? "loader " : "") + statusLabel();
        }

        /** 详情页的运行台账一行：{@code ledger entrypoints=E registrations=R subscriptions=S clientHooks=C injection ...}。 */
        public String ledgerLine() {
            return "ledger " + id + " entrypoints=" + ledger.entrypoints() + " registrations="
                    + ledger.registrationsText() + " subscriptions=" + ledger.subscriptionsText() + " clientHooks="
                    + ledger.clientHooksText() + " injection " + ledger.injection().label();
        }
    }

    private ModList() {}

    /**
     * 由一次加载的同一批事实构造列表：加载器自身第一行，其余按模组标识升序。
     *
     * @param loaderVersion 加载器版本（显示用）
     * @param mods          已放行的 UMIR
     * @param report        {@link HostRunner} 的加载报告
     * @param refusals      拒绝记录（失败码从这里取）
     * @param injection     整次运行的注入三态计数
     */
    public static List<Entry> of(
            String loaderVersion,
            List<UmIr.Mod> mods,
            HostRunner.Report report,
            List<LoadRefusal> refusals,
            InjectionTally injection) {
        Objects.requireNonNull(loaderVersion, "loaderVersion");
        Objects.requireNonNull(mods, "mods");
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(refusals, "refusals");
        Objects.requireNonNull(injection, "injection");

        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(
                LOADER_ID,
                LOADER_NAME,
                loaderVersion,
                LOADER_SOURCE,
                "",
                "统一加载 Fabric / Forge / NeoForge 模组的加载器",
                "",
                Status.PASS,
                null,
                List.of(),
                new RuntimeLedger(0, report.registered().size(), report.subscribed().size(),
                        report.clientHooks().size(), injection,
                        // 这一行是加载器自己，三项数是全体模组的汇总，所以三栏都用聚合口径
                        // （`allCountsMeasured()` 由三栏派生，不是第二份事实）。
                        report.allCountsMeasured(),
                        report.allCountsMeasured(),
                        report.allCountsMeasured())));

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
                    loaderRequirement(mod),
                    NO_DESCRIPTION,
                    "",
                    status,
                    status == Status.REFUSED ? code : null,
                    status == Status.DEGRADED ? gaps : List.of(),
                    new RuntimeLedger(
                            mod.entrypoints().size(),
                            report.registrationsOf(id),
                            report.subscriptionsOf(id),
                            report.clientHooksOf(id),
                            injection,
                            report.measured(RuntimeLedger.Column.REGISTRATIONS, id),
                            report.measured(RuntimeLedger.Column.SUBSCRIPTIONS, id),
                            report.measured(RuntimeLedger.Column.CLIENT_HOOKS, id))));
        }
        return List.copyOf(entries);
    }

    /** 对原加载器的版本要求：依赖表里指向加载器自己的那一条（fabricloader / neoforge / forge / minecraft 之外不加）。 */
    static String loaderRequirement(UmIr.Mod mod) {
        List<String> wanted = List.of("fabricloader", "forge", "neoforge", "fml");
        for (UmIr.Dependency dependency : mod.dependencies()) {
            if (wanted.contains(dependency.modId())) {
                return dependency.modId() + " " + dependency.versionRange();
            }
        }
        return "";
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
        long loaders = entries.stream().filter(Entry::isLoader).count();
        return "modlist total=" + entries.size() + " degraded=" + degraded + " refused=" + refused
                + " loader-rows=" + loaders;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("ModList 字段不得为空: " + field);
        }
    }
}
