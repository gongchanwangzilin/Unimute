package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Guard against tiny-table namespace drift: a member row's descriptor must spell its classes in the
 * same namespace as the class rows' first column.
 *
 * <p>为什么需要这条守卫：这一轮的真实事故是 {@code srg-intermediary-*.tiny} 的成员行把
 * <b>intermediary</b> 描述符写进了那一栏（应为 srg），于是「按 srg 名 + srg 描述符查成员」永远查空，
 * 名字映射整条丢失。这种错<b>看起来完全正常</b>——表能解析、类名在、行数对，只是查不中；
 * 症状要到运行期才以某个模组的 {@code NoSuchMethodError} 出现。格式守卫必须在生成侧当场红。
 *
 * <p>判据只有一条：成员行描述符里出现的类名，不得是<b>只以其它命名空间出现过</b>的名字。
 * 正向自证：断言这次真的读到了多少类行、多少成员行、多少描述符里的类名引用——0 违规必须配正数自证，
 * 否则「扫了个空」和「全合规」长得一模一样。
 */
final class TinyNamespaceGuardTest {

    /** 一条违规：哪一行、哪个类名、它只出现在哪个命名空间。 */
    record Violation(int lineNumber, String className, String onlyInNamespace) {}

    /** 一次扫描的事实：正数自证与违规清单一起返回，缺一项结论就只能记「没跑起来」。 */
    record Scan(int classRows, int memberRows, int classRefsInDescriptors, List<String> namespaces,
            List<Violation> violations) {}

    @Test
    void memberDescriptorNamespaceMustMatchClassRowNamespace(@TempDir Path directory) throws IOException {
        Path broken = directory.resolve("broken.tiny");
        Files.writeString(broken, String.join("\n",
                "tiny\t2\t0\tsrg\tintermediary",
                "c\tnet/minecraft/src/C_197_\tnet/minecraft/class_1906",
                "\tm\t(Lnet/minecraft/class_1906;)V\tm_216439_\tmethod_28140",
                "c\tnet/minecraft/src/C_3542_\tnet/minecraft/class_3542",
                "\tf\tLnet/minecraft/class_1906;\tf_1234_\tfield_5678"), StandardCharsets.UTF_8);
        Scan brokenScan = scan(broken);
        assertTrue(brokenScan.classRows() > 0, "类行一条都没读到，扫描没跑起来");
        assertTrue(brokenScan.memberRows() > 0, "成员行一条都没读到，扫描没跑起来");
        assertEquals(2, brokenScan.violations().size(),
                "描述符里写成 intermediary 拼写的类名必须逐条报出：" + brokenScan.violations());
        assertTrue(brokenScan.violations().stream()
                .allMatch(violation -> violation.className().startsWith("net/minecraft/class_")));

        Path clean = directory.resolve("clean.tiny");
        Files.writeString(clean, String.join("\n",
                "tiny\t2\t0\tsrg\tintermediary",
                "c\tnet/minecraft/src/C_197_\tnet/minecraft/class_1906",
                "\tm\t(Lnet/minecraft/src/C_197_;)V\tm_216439_\tmethod_28140",
                "\tf\tLnet/minecraft/src/C_197_;\tf_1234_\tfield_5678"), StandardCharsets.UTF_8);
        Scan cleanScan = scan(clean);
        assertEquals(0, cleanScan.violations().size(), cleanScan.violations().toString());
        assertTrue(cleanScan.classRefsInDescriptors() >= 2, "干净样本也要有正数自证：实际读了 "
                + cleanScan.classRefsInDescriptors() + " 处描述符类名");
    }

    @Test
    void realSrgToIntermediaryTableKeepsDescriptorsInTheSourceNamespace() throws IOException {
        Optional<Path> table = realTable();
        if (table.isEmpty()) {
            // 缺席不是通过：打一行机器可读的 UNVERIFIED，把「没取到」与「合规」分开。
            System.out.println("SRG_TABLE_GUARD UNVERIFIED path=" + DEFAULT_TABLE
                    + " reason=本机没有这张生成产物（用 -D" + TABLE_PROPERTY + " 指定完整文件名）");
        }
        Assumptions.assumeTrue(table.isPresent(), "本机没有 srg→intermediary 生成产物，本用例不参与判决");
        Scan scan = scan(table.get());
        System.out.println("SRG_TABLE_GUARD table=" + table.get().getFileName()
                + " classRows=" + scan.classRows()
                + " memberRows=" + scan.memberRows()
                + " classRefs=" + scan.classRefsInDescriptors()
                + " namespaces=" + scan.namespaces()
                + " violations=" + scan.violations().size());
        assertTrue(scan.classRows() > 1000, "真实表读到的类行太少，扫描没跑起来：" + scan.classRows());
        assertTrue(scan.memberRows() > 10_000, "真实表读到的成员行太少：" + scan.memberRows());
        assertTrue(scan.classRefsInDescriptors() > 10_000,
                "描述符里读到的类名引用太少：" + scan.classRefsInDescriptors());
        assertFalse(!scan.violations().isEmpty(),
                "成员行描述符用了其它命名空间的拼写（" + scan.violations().size() + " 处），"
                        + "前三条：" + scan.violations().subList(0, Math.min(3, scan.violations().size())));
    }

    private static final String TABLE_PROPERTY = "unimute.srgIntermediaryTable";
    private static final Path DERIVED =
            Path.of(System.getProperty("user.home"), ".capy", "work", "host-jar", "maps", "derived");
    private static final Path DEFAULT_TABLE = DERIVED.resolve("srg-intermediary-a11f5271.tiny");

    /**
     * 真实产物路径：显式属性优先，其次当前这一版生成物的完整文件名。
     *
     * <p>不按目录里「最新的一张」猜：生成物按内容寻址，最新不是版本语义；猜错表得出的结论会集体指向模组。
     */
    private static Optional<Path> realTable() {
        Optional<Path> explicit = Optional.ofNullable(System.getProperty(TABLE_PROPERTY))
                .filter(value -> !value.isBlank())
                .map(Path::of);
        if (explicit.isPresent()) {
            return explicit.filter(Files::isRegularFile);
        }
        return Optional.of(DEFAULT_TABLE).filter(Files::isRegularFile);
    }

    /** 扫一张 tiny v2：类行给两个命名空间的名字集合，成员行描述符里的类名必须落在源命名空间里。 */
    static Scan scan(Path table) throws IOException {
        List<String> lines = Files.readAllLines(table, StandardCharsets.UTF_8);
        List<String> namespaces = new ArrayList<>();
        String[] header = lines.get(0).split("\t");
        for (int column = 3; column < header.length; column++) {
            namespaces.add(header[column]);
        }
        String sourceNamespace = namespaces.isEmpty() ? "?" : namespaces.get(0);
        Set<String> sourceNames = new LinkedHashSet<>();
        Set<String> targetNames = new LinkedHashSet<>();
        List<int[]> memberLines = new ArrayList<>();
        List<String[]> memberDescriptors = new ArrayList<>();
        for (int index = 1; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.startsWith("\t") ? line.substring(1).split("\t") : line.split("\t");
            if ("c".equals(parts[0]) && parts.length >= 2) {
                sourceNames.add(parts[1]);
                if (parts.length >= 3) {
                    targetNames.add(parts[2]);
                }
            } else if (("m".equals(parts[0]) || "f".equals(parts[0])) && parts.length >= 3) {
                memberLines.add(new int[] {index + 1});
                memberDescriptors.add(parts);
            }
        }
        List<Violation> violations = new ArrayList<>();
        int classRefs = 0;
        for (int index = 0; index < memberDescriptors.size(); index++) {
            String[] parts = memberDescriptors.get(index);
            int lineNumber = memberLines.get(index)[0];
            for (String className : classesIn(parts[1])) {
                classRefs++;
                if (sourceNames.contains(className)) {
                    continue;
                }
                if (targetNames.contains(className)) {
                    violations.add(new Violation(lineNumber, className,
                            namespaces.size() >= 2 ? namespaces.get(1) : "target"));
                }
            }
        }
        return new Scan(sourceNames.size(), memberDescriptors.size(), classRefs, namespaces, violations);
    }

    /** 描述符里 {@code L...;} 形式的类名；数组与泛型不用管，tiny 的描述符只有一种写法。 */
    private static List<String> classesIn(String descriptor) {
        List<String> found = new ArrayList<>();
        int index = 0;
        while (index < descriptor.length()) {
            if (descriptor.charAt(index) == 'L') {
                int end = descriptor.indexOf(';', index);
                if (end < 0) {
                    break;
                }
                found.add(descriptor.substring(index + 1, end));
                index = end + 1;
            } else {
                index++;
            }
        }
        return found;
    }
}
