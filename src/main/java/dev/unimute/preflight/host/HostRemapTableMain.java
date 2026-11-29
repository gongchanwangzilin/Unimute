package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        List<String> unaccounted = index.classNames().stream()
                .filter(className -> naming.sourceClassName(className.replace('.', '/')).isEmpty())
                .sorted()
                .toList();
        report.append("unaccounted.classes=").append(unaccounted.size()).append('\n');
        int unaccountedListed = 0;
        for (String className : unaccounted) {
            if (unaccountedListed++ >= 40) {
                report.append("  ... 余下 ").append(unaccounted.size() - 40).append(" 条省略\n");
                break;
            }
            report.append("  unaccounted ").append(className).append('\n');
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

    private static Map<String, String> parseOptions(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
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
