package dev.unimute.check;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 类初始化探针：把「判定与记账类」逐个真的初始化一遍。
 *
 * <p>为什么需要这道闸门：编译只查类型，{@code staticCheck} 只读源码，隐藏错误审计器只数调用点。
 * 三者都看不见一类缺陷——<b>类初始化失败</b>。2026-12-01 的真实事故：
 * {@code CapabilityGapCodes} 的 {@code <clinit>} 自检发现五枚码只进了枚举、没进登记表，于是抛
 * {@code IllegalStateException}，JVM 把类标成 erroneous，其后每个消费者一碰就是
 * {@code NoClassDefFoundError}；{@code AttributionTable} 的静态块就这么连锁倒的。
 * 四道闸门当时全绿，出问题的位置在运行期才存在。
 *
 * <p>范围是有意收窄的：只探「判定与记账」四个包（{@code failure} {@code contract} {@code decision}
 * {@code check}）。这些类按设计<b>不许</b>在类初始化时依赖游戏类或第三方类型，所以它们能初始化是
 * 一条可断言的性质；探到 {@code NoClassDefFoundError: net/minecraft/...} 本身就是缺陷，不是误报。
 * 反过来，把 {@code host/**} 一起探会为了补父链没完没了——那是实机启动才能证的事。
 *
 * <p>只探<b>带 {@code <clinit>} 的类</b>：没有静态初始化块的类初始化不执行任何代码，探它没有信息量。
 * 判据是常量池里出现过 {@code <clinit>} 这个 UTF8 项——不需要 ASM，读字节做子串匹配就够，不会漏。
 *
 * <p>报错形态固定为「点名单侧差异」：{@code FAIL <类名> -> <首帧异常>}，不在末尾 dump 整个类集合。
 * 一条失败必须能一眼看出<b>哪个类</b>、<b>因为什么</b>起不来。这条是 2026-12-01 的经验：
 * 报错只 dump 全集合时，同一条红能挂半个月没人定位。
 *
 * <p>第三种结局是 {@code SKIP}，只给一种形态：类的静态初始化要用的类型<b>不在探针 classpath 上、也不属于我们</b>
 * （例如 {@code contract/**} 里的冻结器要 jackson）。这一栏照旧逐条打印，只是不进失败计数——
 * 探针只带 {@code build/classes/java/main}，没有第三方 jar 是探针自己的限制，不是被探类的缺陷。
 * <b>缺的是我们自己的类（{@code dev.unimute.*}）一律算失败</b>：那说明有人把判定类接到了没编进来的东西上。
 *
 * <p>用法：{@code java -cp <本类产物>;<build/classes/java/main> ClassInitProbe <build/classes/java/main>}
 * 判定：全部 OK/SKIP 退出 0；有任何 FAIL 退出 1；参数或目录不对退出 2（与「有缺陷」区分开）。
 */
public final class ClassInitProbe {

    /** 探针覆盖的包前缀。这四栏是「判定与记账」，按设计不依赖游戏类。 */
    private static final List<String> PACKAGES = List.of(
            "dev/unimute/failure/",
            "dev/unimute/contract/",
            "dev/unimute/decision/",
            "dev/unimute/check/");

    /**
     * 必须探到的类。它们不在上面四个包里也要探——码表类散落在调用方附近是常态，
     * 而漏探一个就等于这个位置一直没有检查。
     */
    private static final List<String> REQUIRED = List.of(
            "dev.unimute.failure.CapabilityGapCodes",
            "dev.unimute.failure.CapabilityGap",
            "dev.unimute.failure.EventCodes",
            "dev.unimute.failure.Refusals",
            "dev.unimute.failure.AttributionTable",
            "dev.unimute.failure.RefusalTally",
            "dev.unimute.failure.LedgerCodes");

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            System.err.println("用法: ClassInitProbe <classes 根目录，例如 build/classes/java/main>");
            System.exit(2);
        }
        Path root = Path.of(args[0]);
        if (!Files.isDirectory(root)) {
            System.err.println("目录不存在: " + root.toAbsolutePath());
            System.exit(2);
        }

        List<String> targets = discover(root);
        for (String required : REQUIRED) {
            if (!targets.contains(required)) {
                targets.add(required);
            }
        }
        targets.sort(String::compareTo);

        List<String> failures = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (String name : targets) {
            Outcome outcome = initialize(name);
            System.out.println(outcome.tag() + " " + name
                    + (outcome.detail().isEmpty() ? "" : " -> " + outcome.detail()));
            if (outcome.tag().equals("FAIL")) {
                failures.add(name + " -> " + outcome.detail());
            } else if (outcome.tag().equals("SKIP")) {
                skipped.add(name + " -> " + outcome.detail());
            }
        }

        System.out.println();
        System.out.println("探针范围 " + targets.size() + " 类（带 <clinit> 的判定与记账类 + 必探码表类）");
        if (!skipped.isEmpty()) {
            System.out.println("SKIP: " + skipped.size() + " 类（探针 classpath 上没有的第三方依赖，逐条列在上面）");
        }
        if (failures.isEmpty()) {
            System.out.println("OK: 0 类初始化失败");
            return;
        }
        System.out.println("FAIL: " + failures.size() + " 类初始化失败");
        for (String failure : failures) {
            System.out.println("  " + failure);
        }
        System.exit(1);
    }

    /**
     * 找出要探的类：四个包下、字节里出现 {@code <clinit>} 的类。
     *
     * <p>读字节而不是读 {@code .java}：探针要验的是<b>编译出来的那份字节</b>能不能初始化，
     * 源码里有没有静态块是另一回事（`@ExplicitAbstain`、常量折叠都会让两者不一致）。
     */
    private static List<String> discover(Path root) throws IOException {
        List<String> names = new ArrayList<>();
        for (String prefix : PACKAGES) {
            Path dir = root.resolve(prefix);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                    String bytes = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
                    if (!bytes.contains("<clinit>")) {
                        continue;
                    }
                    String relative = root.relativize(file).toString().replace('\\', '/');
                    names.add(relative.substring(0, relative.length() - ".class".length()).replace('/', '.'));
                }
            }
        }
        return names;
    }

    /** 一次探测的结局：OK / SKIP（缺第三方依赖）/ FAIL（我们自己的缺陷）。 */
    private record Outcome(String tag, String detail) {
    }

    /**
     * 真的初始化一个类。
     *
     * <p>用 {@code initialize = true}：这正是编译、静态检查、审计器都做不到的那一步。
     * 首帧取异常链的第一环并带上它的消息——{@code ExceptionInInitializerError} 自己只说「初始化失败」，
     * 真正的原因在 {@code getCause()} 里，不把 cause 打出来等于又回到「只 dump 全集合」。
     */
    private static Outcome initialize(String name) {
        try {
            Class.forName(name, true, ClassLoader.getSystemClassLoader());
            return new Outcome("OK", "");
        } catch (ClassNotFoundException notBuilt) {
            return new Outcome("FAIL", "类不存在: " + firstLine(notBuilt.getMessage()));
        } catch (NoClassDefFoundError missing) {
            // 缺一个我们自己没编进来的类 = 判定类接到了没进构建的东西上，是缺陷；
            // 缺第三方/游戏类 = 探针 classpath 的限制，逐条记 SKIP，不混进失败。
            String missingType = firstLine(String.valueOf(missing.getMessage())).replace('/', '.');
            // 「此前已失败」不是缺依赖：它的首次失败点在同一批的其它 FAIL 行里（本次就是 AttributionTable
            // 触发了 CapabilityGapCodes 的 <clinit>）。把它记成 SKIP 会让真正起不来的那个类从报表里消失。
            if (missingType.startsWith("Could not initialize class ")) {
                return new Outcome("FAIL", "该类此前已初始化失败（首个失败点见同批其它 FAIL 行）");
            }
            if (missingType.startsWith("dev.unimute.")) {
                return new Outcome("FAIL", "缺我们自己没编进来的类 " + missingType);
            }
            return new Outcome("SKIP", "初始化要用的类型不在探针 classpath 上: " + missingType);
        } catch (LinkageError | RuntimeException failed) {
            Throwable cause = failed.getCause() == null ? failed : failed.getCause();
            Map<String, String> detail = new LinkedHashMap<>();
            detail.put("异常", cause.getClass().getName());
            detail.put("消息", firstLine(String.valueOf(cause.getMessage())));
            String frame = firstFrame(cause);
            if (!frame.isEmpty()) {
                detail.put("首帧", frame);
            }
            StringBuilder line = new StringBuilder();
            for (Map.Entry<String, String> entry : detail.entrySet()) {
                if (line.length() > 0) {
                    line.append(" | ");
                }
                line.append(entry.getKey()).append('=').append(entry.getValue());
            }
            return new Outcome("FAIL", line.toString());
        }
    }

    private static String firstFrame(Throwable throwable) {
        StackTraceElement[] frames = throwable.getStackTrace();
        if (frames.length == 0) {
            return "";
        }
        return frames[0].getClassName() + "." + frames[0].getMethodName() + ":" + frames[0].getLineNumber();
    }

    private static String firstLine(String text) {
        int newline = text.indexOf('\n');
        return newline < 0 ? text : text.substring(0, newline);
    }

    private ClassInitProbe() {
    }
}
