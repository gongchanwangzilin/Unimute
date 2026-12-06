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
 * 类初始化探针：把「判定与记账类」和「运行期垫片」逐个真的初始化一遍。
 *
 * <p>为什么需要这道闸门：编译只查类型，{@code staticCheck} 只读源码，隐藏错误审计器只数调用点。
 * 三者都看不见一类缺陷——<b>类初始化失败</b>。2026-12-01 的真实事故：
 * {@code CapabilityGapCodes} 的 {@code <clinit>} 自检发现五枚码只进了枚举、没进登记表，于是抛
 * {@code IllegalStateException}，JVM 把类标成 erroneous，其后每个消费者一碰就是
 * {@code NoClassDefFoundError}；{@code AttributionTable} 的静态块就这么连锁倒的。
 * 四道闸门当时全绿，出问题的位置在运行期才存在。
 *
 * <p>为什么连垫片一起探：模组真正跑起来时最先碰的就是这些类的静态表——{@code ToolActions} 的常量表、
 * {@code ToolAction.get} 的 {@code computeIfAbsent}、{@code CallbackInfo} 家族。静态块顺序错一个，
 * 只会在模组真去读那个常量时炸，而三道闸门全都看不见。
 *
 * <p>三种结局，一种都不静默：
 *
 * <ul>
 *   <li>{@code OK}：真的起来了。</li>
 *   <li>{@code FAIL}：我们自己的缺陷——初始化抛异常，或缺了我们自己没编进来的类。</li>
 *   <li>{@code REQUIRES-GAME}：<b>边界</b>，不是通融：这个类的静态初始化要求游戏已 bootstrap
 *       （{@code IllegalArgument}「Not bootstrapped」）、要求宿主加载器已在位
 *       （{@code UI_HOST_LOADER_UNAVAILABLE}）、或要求 LWJGL 本地库。离线进程里它<b>不可能</b>成功，
 *       唯一能证它的是实机启动。这类每一次运行都逐条打印，名单不会自己变大。</li>
 * </ul>
 *
 * <p>探针必须带着<b>产品的运行期 classpath</b>跑（`./gradlew classInitProbe` 已经这么跑了）：在这个前提下，
 * 一个类初始化时要用的类型取不到，就不再是「探针视野窄」，而是缺陷。
 *
 * <p>用法：{@code java -cp <本类产物>;<产品运行期 classpath> dev.unimute.check.ClassInitProbe <classes 根>}
 * 判定：全部 OK / REQUIRES-GAME 退出 0；有任何 FAIL 退出 1；参数或目录不对退出 2（与「有缺陷」区分开）。
 */
public final class ClassInitProbe {

    /**
     * 探针覆盖的包前缀。两栏，理由不同：
     *
     * <ol>
     *   <li><b>判定与记账</b>（{@code failure} {@code contract} {@code decision} {@code check}）：
     *       按设计不依赖游戏类，它们能初始化是一条可断言的性质；</li>
     *   <li><b>运行期第一条路径</b>（{@code host} {@code inject} {@code adapt} 与四族上游垫片）：
     *       模组跑起来时最先碰的是这些类的静态表，而那正是三道闸门的盲区。</li>
     * </ol>
     */
    private static final List<String> PACKAGES = List.of(
            "dev/unimute/failure/",
            "dev/unimute/contract/",
            "dev/unimute/decision/",
            "dev/unimute/check/",
            "dev/unimute/host/",
            "dev/unimute/inject/",
            "dev/unimute/adapt/",
            "net/minecraftforge/",
            "net/fabricmc/",
            "org/spongepowered/",
            "org/apache/logging/");

    /**
     * 一律不探的类：静态初始化会触达 LWJGL / blaze3d。
     *
     * <p>{@code org.lwjgl.glfw.GLFW} 自己的 {@code <clinit>} 就会去加载本地库，而本机有条明令：
     * 不许碰 GLFW/OpenGL。这一栏固定、每次运行都打印，新增一条就得在这里多写一行名字。
     */
    private static final List<String> GL_BOUND = List.of(
            "dev.unimute.host.builtin.WindowBrand",
            "net.minecraftforge.client.ItemDecoratorHandler",
            "net.minecraftforge.client.gui.overlay.ForgeGui",
            "net.minecraftforge.client.settings.KeyModifier");

    /** 只能由实机启动证的那一类。{@link #reportDefect} 是唯一写入方。 */
    private static final List<String> REQUIRES_GAME = new ArrayList<>();

    /** 本轮的真缺陷。{@link #reportDefect} 是唯一写入方。 */
    private static final List<String> DEFECTS = new ArrayList<>();

    /** 必须探到的类。它们不在上面那些包里也要探：码表类散落在调用方附近是常态。 */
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
            System.err.println("REFUSED/USAGE: 需要一个参数 —— 用法: ClassInitProbe <classes 根目录，例如 build/classes/java/main>");
            System.exit(2);
        }
        Path root = Path.of(args[0]);
        if (!Files.isDirectory(root)) {
            System.err.println("REFUSED/USAGE: 目录不存在: " + root.toAbsolutePath());
            System.exit(2);
        }

        List<String> targets = discover(root);
        for (String required : REQUIRED) {
            if (!targets.contains(required)) {
                targets.add(required);
            }
        }
        targets.sort(String::compareTo);

        List<String> glBound = new ArrayList<>();
        for (String name : targets) {
            if (GL_BOUND.contains(name)) {
                glBound.add(name);
                continue;
            }
            Outcome outcome = initialize(name);
            System.out.println(outcome.tag() + " " + name
                    + (outcome.detail().isEmpty() ? "" : " -> " + outcome.detail()));
        }

        System.out.println();
        System.out.println("探针范围 " + targets.size() + " 类（带 <clinit> 的判定与记账类、运行期垫片、必探码表类）");
        if (!glBound.isEmpty()) {
            System.out.println("SKIP-GL: " + glBound.size() + " 类因静态初始化触达 LWJGL/blaze3d 未探（本机禁令：不许碰 GL）："
                    + glBound);
        }
        if (!REQUIRES_GAME.isEmpty()) {
            System.out.println("REQUIRES-GAME: " + REQUIRES_GAME.size()
                    + " 类只能由实机启动证（静态初始化要求游戏已 bootstrap / 宿主加载器在位 / LWJGL 本地库）：");
            for (String boundary : REQUIRES_GAME) {
                System.out.println("  " + boundary);
            }
        }
        if (DEFECTS.isEmpty()) {
            System.out.println("OK: 0 类初始化失败");
            return;
        }
        System.out.println("FAIL: " + DEFECTS.size() + " 类初始化失败");
        for (String defect : DEFECTS) {
            System.out.println("  " + defect);
        }
        System.exit(1);
    }

    /**
     * 找出要探的类：上面那些包里、字节里出现 {@code <clinit>} 的类。
     *
     * <p>读字节而不是读源码：探针要验的是<b>编译出来的那份字节</b>能不能初始化。
     */
    private static List<String> discover(Path root) throws IOException {
        List<String> names = new ArrayList<>();
        for (String prefix : PACKAGES) {
            Path dir = root.resolve(prefix);
            if (!Files.isDirectory(dir)) {
                // 「配置里列了这个包、目录却不在」与「这个包里没有类」在日志上必须分开：
                // 前者是包路径写错或包被删了，后者是探针范围正常。留一行，别静默跳过。
                System.out.println("探针范围 package=" + prefix
                        + " absent（配置里列了这个包，但产物里没有这个目录：包路径写错，或这个包已不存在；"
                        + "本包一个类都没探）");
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

    /** 一次探测的结局：起来了 / 我们自己的缺陷 / 只能由实机启动证。 */
    private record Outcome(String tag, String detail) {
    }

    /**
     * 失败的唯一出口：分类，然后记进对应的那一栏。
     *
     * <p>分类判据写在这里，是因为它决定了「这条算不算我们的缺陷」——散在三个 catch 里就会各自漂移。
     * 别处不许再起第二个失败汇的名字（SC008 的教训：一个类里两个失败汇，重写时必然分叉）。
     */
    private static Outcome reportDefect(String name, Throwable failed) {
        // 走到链底：一个类的 <clinit> 去初始化另一个类，失败会被包成两层 ExceptionInInitializerError，
        // 只看第一层就会把「同一个 Not bootstrapped」判成我们的缺陷。
        Throwable cause = rootCause(failed);
        String message = firstLine(String.valueOf(cause.getMessage()));
        String detail = describe(cause, message);
        String missing = cause instanceof NoClassDefFoundError || cause instanceof ClassNotFoundException
                ? message.replace('/', '.')
                : "";
        boolean needsGame = boundaryMarker(failed)
                || missing.startsWith("org.lwjgl.")
                || missing.startsWith("com.mojang.blaze3d.");
        if (needsGame) {
            REQUIRES_GAME.add(name + " -> " + detail);
            return new Outcome("REQUIRES-GAME", detail);
        }
        DEFECTS.add(name + " -> " + detail);
        return new Outcome("FAIL", detail);
    }

    /**
     * 整条异常链上有没有「离线不可能成功」的标记。
     *
     * <p>扫全链而不是只看根：一个类的 {@code <clinit>} 去初始化另一个同样要求 bootstrap 的类时，
     * 现场是若干层 {@code ExceptionInInitializerError} 套着那个 {@code Not bootstrapped}，
     * 根节点的消息往往是 {@code null}——只看根或只看第一层都会把同一条边界误判成我们的缺陷。
     */
    private static boolean boundaryMarker(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            String message = firstLine(String.valueOf(current.getMessage()));
            if (message.startsWith("Not bootstrapped")
                    || message.startsWith("UI_HOST_LOADER_UNAVAILABLE")
                    || message.startsWith("Could not initialize class")) {
                return true;
            }
            Throwable next = current.getCause();
            current = next == current ? null : next;
        }
        return false;
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    /** 「异常 | 消息 | 首帧」一行。首帧是给读日志的人直接跳到出事那一行用的。 */
    private static String describe(Throwable cause, String message) {
        Map<String, String> detail = new LinkedHashMap<>();
        detail.put("异常", cause.getClass().getName());
        detail.put("消息", message);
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
        return line.toString();
    }

    /**
     * 真的初始化一个类。
     *
     * <p>用 {@code initialize = true}：这正是编译、静态检查、审计器都做不到的那一步。
     * 一个 catch 收全部 Throwable——{@link ExceptionInInitializerError} 自己只说「初始化失败」，
     * 真正的原因在 {@code getCause()} 里，所以分类放在 {@link #reportDefect} 里做。
     */
    private static Outcome initialize(String name) {
        try {
            Class.forName(name, true, ClassLoader.getSystemClassLoader());
            return new Outcome("OK", "");
        } catch (Throwable failed) {
            return reportDefect(name, failed);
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
