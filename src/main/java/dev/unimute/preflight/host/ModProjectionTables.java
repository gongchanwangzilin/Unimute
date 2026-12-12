package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 模组字节投影要用的**成套**表：类与描述符那一半（{@code mojmap → intermediary}）之外，
 * 还必须带上成员名那一半（{@code srg → intermediary}）与拼写那一半（{@code mojmap → srg}）。
 *
 * <h2>为什么成套取，而不是只取启动命令行给的那一张</h2>
 *
 * <p>Forge / NeoForge 制品在运行期用的是「官方类名 + SRG 成员名」这套混合写法：类名 {@code Registries}
 * 是可以投的，成员名 {@code f_279569_} 只有 SRG 表认识。启动行只给一张
 * {@code official-mojmap-intermediary-*.tiny} 时，类名与描述符都换过去了、字段名留在 SRG，
 * 运行期就是 {@code NoSuchFieldError: Class net.minecraft.class_7924 does not have member field
 * 'net.minecraft.class_5321 f_279569_'}——**一半投影**比完全不投更难查，因为报错指向模组。
 *
 * <h2>另外两张从哪儿取</h2>
 *
 * <p>只从 {@link MappingTables} 取（classpath 优先、文件系统只在显式开发开关下）：启动行那张表
 * 由调用方给路径，其余两张必须来自发行物本身，否则「表在包里却没人读」会再发生一次。
 *
 * <p>取不到时**不留白**：缺哪一张写一条 {@code notes}，带码 {@link MappingTables#ABSENT_CODE} 与查过的位置。
 */
public final class ModProjectionTables {

    private static final String MOJMAP = "mojmap";

    private static final String SRG = "srg";

    private static final String INTERMEDIARY = "intermediary";

    private ModProjectionTables() {
    }

    /**
     * 一次装配的结果。
     *
     * @param projectionTables 按查找顺序排列：先 {@code mojmap → intermediary}，再 {@code srg → intermediary}
     * @param spelling         拼写表（{@code mojmap → srg}）；缺它是缺一张表，不是「不需要」
     * @param notes            缺了哪一张、查过哪些位置——0 条不印也算一种说法，这里如实给空表
     */
    public record Assembled(
            List<HostNameMappings> projectionTables, Optional<HostNameMappings> spelling, List<String> notes) {

        public Assembled {
            projectionTables = List.copyOf(projectionTables);
            notes = List.copyOf(notes);
        }
    }

    /**
     * 给出一张启动行里的映射表，组装出整套投影表。
     *
     * @throws IOException 给定的表读不出来（那是我们自己的数据问题，不许降级成「没有表」）
     */
    public static Assembled assemble(Path mappingsTiny) throws IOException {
        List<String> notes = new ArrayList<>();
        List<String> namespaces = headerNamespaces(mappingsTiny);
        HostNameMappings primary = HostNameMappings.fromTinyV2AllPairs(mappingsTiny)
                .pair(MOJMAP, INTERMEDIARY)
                .orElse(null);
        boolean primaryIsSrg = !namespaces.isEmpty() && SRG.equals(namespaces.get(0));
        if (primary == null) {
            // 老口径：第一列做键、目标 intermediary。二列表（srg → intermediary）走到这里仍然正确，
            // 三列表没命中 mojmap 对时这就是唯一还能用的读法——但它自己会被 notes 记下来。
            primary = HostNameMappings.fromTinyV2(INTERMEDIARY, mappingsTiny);
            notes.add("primary pair=" + MOJMAP + "->" + INTERMEDIARY + " absent namespaces=" + namespaces
                    + " fallback=first-column->" + INTERMEDIARY);
        }
        List<HostNameMappings> tables = new ArrayList<>();
        tables.add(primary);
        Optional<HostNameMappings> memberTable = primaryIsSrg
                // 启动行给的本来就是 SRG 表：成员名那一半已经在 tables 里，别装第二份。
                ? Optional.empty()
                : companion("srg-intermediary-", SRG, INTERMEDIARY, notes);
        memberTable.ifPresent(tables::add);
        Optional<HostNameMappings> spelling = companion("mojmap-srg-", MOJMAP, SRG, notes);
        return new Assembled(tables, spelling, notes);
    }

    /**
     * 取一张成套表。
     *
     * @param sourceNamespace 这张表的**源列**必须是什么命名空间（{@code srg} 或 {@code mojmap}）
     * @param targetNamespace 解析时取哪一列当目标（成员名表是 {@code intermediary}，拼写表是 {@code srg}）
     */
    private static Optional<HostNameMappings> companion(
            String prefix, String sourceNamespace, String targetNamespace, List<String> notes) throws IOException {
        MappingTables.Resolution resolution = MappingTables.find(prefix);
        if (resolution instanceof MappingTables.Resolution.Hit hit) {
            MappingTables.Found found = hit.found();
            requireDirection(namespacesOf(found.text()), sourceNamespace, found.label());
            return Optional.of(HostNameMappings.fromTinyV2(targetNamespace, found.text(), found.label()));
        }
        MappingTables.Resolution.Absent absent = (MappingTables.Resolution.Absent) resolution;
        notes.add(prefix + "*=absent code=" + absent.code() + " " + absent.detail()
                + " —— 缺这一张时模组字节里的"
                + (SRG.equals(sourceNamespace) ? " SRG 成员名" : " mojmap 描述符拼写")
                + "翻不过去，运行期会以 NoSuchFieldError/NoSuchMethodError 出现在模组身上");
        return Optional.empty();
    }

    /** 一张表的命名空间列表（第一个是源、最后一个是目标）；读不出来就是坏表，显式失败。 */
    static List<String> headerNamespaces(Path table) throws IOException {
        return namespacesOf(Files.readString(table, java.nio.charset.StandardCharsets.UTF_8));
    }

    private static List<String> namespacesOf(String text) {
        Optional<String> header = text.lines().findFirst();
        if (header.isEmpty()) {
            throw new IllegalArgumentException("映射表是空的：没有任何行，连表头都没有");
        }
        String[] cells = header.get().split("\t", -1);
        if (cells.length < 5 || !"tiny".equals(cells[0]) || !"2".equals(cells[1])) {
            throw new IllegalArgumentException("不是 tiny v2 表头（需为 tiny\\t2\\t0\\t<命名空间>…）: "
                    + header.get().replace('\t', '|'));
        }
        List<String> namespaces = new ArrayList<>();
        for (int index = 3; index < cells.length; index++) {
            namespaces.add(cells[index]);
        }
        return List.copyOf(namespaces);
    }

    /**
     * 方向判据：成员名表必须以 {@code srg} 起头（这样字节里的 SRG 名才是键），
     * 拼写表必须以 {@code mojmap} 起头。方向错了名字会整批翻不到——而日志上看起来「表已装上」。
     */
    private static void requireDirection(List<String> namespaces, String sourceNamespace, String label) {
        if (namespaces.isEmpty() || !sourceNamespace.equals(namespaces.get(0))) {
            throw new IllegalStateException("映射表方向不对：" + label + " 的命名空间是 " + namespaces
                    + "，这张位置要的是源列 = " + sourceNamespace + "（表头形如 tiny\\t2\\t0\\t"
                    + sourceNamespace + "\\tintermediary）");
        }
    }
}
