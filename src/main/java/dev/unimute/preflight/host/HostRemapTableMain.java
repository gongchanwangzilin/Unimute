package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 把 {@code official ↔ intermediary} 映射导出成宿主加载器可直接读的预编译表。
 *
 * <p>用法（三个选项都必须给）：
 *
 * <pre>
 * java -cp &lt;classes;asm&gt; dev.unimute.preflight.host.HostRemapTableMain \
 *   --intermediary &lt;intermediary-1.20.1-v2.jar&gt; \
 *   --official-index &lt;原版混淆客户端 jar&gt; \
 *   --out &lt;host-remap-1.20.1.bin&gt;
 * </pre>
 *
 * <p>导出后顺手做一次表完整性自检（{@link HostRemapTable#unmappedImplementations}），把
 * 「接口方法有对照、实现类同签名方法没有」的脱节列出来——这类不一致必须在这里就暴露，
 * 不能让它在运行期第一次调用时变成 {@code AbstractMethodError}。
 */
public final class HostRemapTableMain {

    private HostRemapTableMain() {}

    public static void main(String[] args) throws IOException {
        Map<String, String> options = parseOptions(args);
        Path intermediary = Path.of(require(options, "intermediary"));
        Path officialIndex = Path.of(require(options, "official-index"));
        Path out = Path.of(require(options, "out"));

        HostClassIndex index = HostClassIndex.ofJars(List.of(officialIndex));
        HostNameMappings naming = HostNameMappings.fromTinyV2("intermediary", intermediary);
        HostRemapTable table = HostRemapTable.capture(naming).completedWith(index);
        table.write(out);
        List<String> violations = table.unmappedImplementations(index);
        Map<String, List<String>> knownTruths = new LinkedHashMap<>();
        knownTruths.put("net/minecraft/class_310", List.of("method_1551"));
        knownTruths.put("net/minecraft/class_437", List.of("method_25426"));
        // 不把 class_442（TitleScreen）#method_25426 放进来：tiny 里该类只有 32 条成员条目、没有这一条，
        // init()V 的映射挂在声明者 class_437（Screen）上。拿它当闸门会永远红，把真实的回归盖住。
        knownTruths.put("net/minecraft/class_442", List.of("method_44692"));
        HostRemapTable.SelfCheck check = table.selfCheck(200, knownTruths);

        StringBuilder report = new StringBuilder();
        report.append("table=").append(out).append('\n');
        report.append("classes=").append(table.classCount()).append('\n');
        report.append("members=").append(table.memberCount()).append('\n');
        report.append("official.classes.indexed=").append(index.classCount()).append('\n');
        report.append("identity.classes.in.table=").append(table.identityClassCount()).append('\n');
        // 要报的是「索引里有、映射表里没有」的类。此前算的是 index − table，而表是 index ∪ tiny 的并集，
        // 这个差值恒 ≤ 0，于是这一行永远是 0——一道从来没拦过东西的闸。方向反过来才看得见漏了谁。
        // 两栏，判据只用一个确定事实：这张表的**目标命名空间**里有没有这个类名、有没有它的成员名。
        // 只按「表里有没有这个类名」一刀切会把整份索引算成漏项——索引本来就在目标命名空间里
        // （实测 7436 个索引类只有 10 个能按源名命中），所以还要看成员：表认得它的成员、却不认得它的
        // 类名，才是可疑的漏项；表连成员都不认得，说明这一类本来就是最终形态（Mojang 平台类）。
        Set<String> producedMemberNames = new TreeSet<>();
        for (HostNameMappings.MemberEntry entry : naming.memberEntries()) {
            producedMemberNames.add(entry.mappedName());
        }
        List<String> unaccountedObfuscated = new ArrayList<>();
        List<String> unaccountedOfficial = new ArrayList<>();
        for (String dotted : index.classNames()) {
            if (naming.sourceClassName(dotted.replace('.', '/')).isPresent()) {
                continue;
            }
            boolean tableKnowsMembers = index.facts(dotted)
                    .map(facts -> facts.methods().stream()
                                    .anyMatch(member -> producedMemberNames.contains(memberName(member)))
                            || facts.fields().stream()
                                    .anyMatch(member -> producedMemberNames.contains(memberName(member))))
                    .orElse(false);
            if (tableKnowsMembers) {
                unaccountedObfuscated.add(dotted);
            } else {
                unaccountedOfficial.add(dotted);
            }
        }
        report.append("unaccounted.classes=")
                .append(unaccountedObfuscated.size() + unaccountedOfficial.size())
                .append('\n');
        report.append("unaccounted.obfuscated=")
                .append(unaccountedObfuscated.size())
                .append("  # 表认得它的成员却不认得它的类名：可疑，可能是我们漏了映射\n");
        report.append("unaccounted.alreadyOfficial=")
                .append(unaccountedOfficial.size())
                .append("  # 表连它的成员都不认得：本来就是最终形态，不需要映射\n");
        report.append("unaccounted.note=")
                .append(unaccountedObfuscated.isEmpty()
                        ? "无可疑漏项：索引里的类名要么在表里，要么其成员也不在表里（最终形态）"
                        : "有 " + unaccountedObfuscated.size() + " 个可疑漏项，见下")
                .append('\n');
        int unaccountedListed = 0;
        for (String className : unaccountedObfuscated) {
            if (unaccountedListed++ >= 40) {
                report.append("  ... 余下 ")
                        .append(unaccountedObfuscated.size() - 40)
                        .append(" 条省略\n");
                break;
            }
            report.append("  unaccounted.obfuscated=").append(className).append('\n');
        }
        int officialListed = 0;
        for (String className : unaccountedOfficial) {
            if (officialListed++ >= 40) {
                report.append("  ... 余下 ")
                        .append(unaccountedOfficial.size() - 40)
                        .append(" 条省略\n");
                break;
            }
            report.append("  unaccounted.alreadyOfficial=").append(className).append('\n');
        }
        report.append("lookup.cost=").append(table.lookupCost(12)).append('\n');
        report.append("selfcheck.clean=").append(check.clean()).append('\n');
        report.append("selfcheck.bidirectional.mismatches=")
                .append(check.bidirectionalMismatches())
                .append('\n');
        report.append("selfcheck.orphan.member.owners=")
                .append(check.orphanMemberOwners())
                .append('\n');
        report.append("selfcheck.known.truths.missing=")
                .append(check.missingKnownTruths())
                .append('\n');
        report.append("violations=").append(violations.size()).append('\n');
        int listed = 0;
        for (String violation : violations) {
            if (listed++ >= 40) {
                report.append("  ... 余下 ").append(violations.size() - 40).append(" 条省略\n");
                break;
            }
            report.append("  violation=").append(violation).append('\n');
        }
        for (Map.Entry<String, String> code : HostRemapTable.violationCodes().entrySet()) {
            report.append("code.")
                    .append(code.getKey())
                    .append('=')
                    .append(code.getValue())
                    .append('\n');
        }
        Files.writeString(
                Path.of(out.toString() + ".report.txt"), report.toString(), java.nio.charset.StandardCharsets.UTF_8);
        System.out.print(report);
    }

    /** 成员文本 → 名字：方法在 {@code (} 处断开，字段在 {@code :} 处断开。 */
    private static String memberName(String memberText) {
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            return memberText.substring(0, paren);
        }
        int colon = memberText.indexOf(':');
        return colon > 0 ? memberText.substring(0, colon) : memberText;
    }

    private static Map<String, String> parseOptions(String[] args) {        Map<String, String> options = new LinkedHashMap<>();
        for (int index = 0; index < args.length; index++) {
            String arg = args[index];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("无法识别的参数（选项必须以 -- 开头）: " + arg);
            }
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("选项缺少取值: " + arg);
            }
            options.put(arg.substring(2), args[++index]);
        }
        return options;
    }

    private static String require(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少必需选项 --" + key);
        }
        return value;
    }
}
