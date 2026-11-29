package dev.unimute.host;

import dev.unimute.host.builtin.BootstrapHook;
import dev.unimute.host.builtin.HostLoaderHandle;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 启动接缝：把**我们自己的类加载器**架在游戏主类前面，整条游戏生命周期都在它的 TCCL 里跑。
 *
 * <p>为什么需要它：{@code aa52b71a} 那次启动把参数原样交给原版的 {@code net.minecraft.client.main.Main}，
 * 于是注入管线一次都没执行（{@code injection applied} 0 条、零个 {@code UI_BUTTON_*} 码），
 * 游戏起来了但起它的不是我们。接缝就是把这条路堵死：主类只在本加载器里解析、只由它定义，
 * 参数原样透传，TCCL 从进入前设到进程结束。
 *
 * <p>三条边界写死在这里：
 *
 * <ol>
 *   <li><b>加载器不许提前关</b>：整个游戏生命周期都在它里面，任何 try-with-resources 都会让运行期
 *       的类解析在半路炸掉。本方法自己不开也不关它。</li>
 *   <li><b>参数原样透传</b>：不筛、不改、不补。启动器的参数里有 {@code --gameDir} 这类由玩家决定的位置，
 *       我们改一个字节就等于替玩家搬家。</li>
 *   <li><b>三个码各自只说一种事实</b>：{@value #HOST_LOADER_UNRESOLVED}（宿主加载器建不起来）/
 *       {@value #GAME_MAIN_ABSENT}（宿主加载器里解析不到主类）/
 *       {@value #GAME_MAIN_THREW}（主类 {@code main} 抛出，带首帧）。</li>
 * </ol>
 *
 * <p>入口点的触发点也在这一层定：② 的钩子（{@code BootstrapHook}）装上了，就由
 * {@code Bootstrap.bootStrap()} 的 RETURN 触发；没装上则在调 {@code Main} 之前由我们反射引导一次，
 * 然后走同一个触发器（① 兜底）。引导状态是我们自己记的布尔，不从原版私有字段猜——猜错一次就是引导两遍。
 * 兜底失败各有一个码：{@value #BOOTSTRAP_FALLBACK_UNRESOLVED} / {@value #BOOTSTRAP_FALLBACK_THREW}。
 */
public final class HostLauncher {

    /** 宿主类加载器建不起来：类表、注入变换或加载器构造本身失败。 */
    public static final String HOST_LOADER_UNRESOLVED = "HOST_LOADER_UNRESOLVED";
    /** 宿主加载器里解析不到游戏主类（或其 {@code main([Ljava/lang/String;)V}）。 */
    public static final String GAME_MAIN_ABSENT = "GAME_MAIN_ABSENT";
    /** 游戏主类 {@code main} 抛了异常，证据带首帧。 */
    public static final String GAME_MAIN_THREW = "GAME_MAIN_THREW";
    /** ② 的钩子没装上，兜底也找不到原版引导类或它的 {@code bootStrap()V}：入口点没有可用的触发点。 */
    public static final String BOOTSTRAP_FALLBACK_UNRESOLVED = "BOOTSTRAP_FALLBACK_UNRESOLVED";
    /** 兜底引导时原版 {@code bootStrap()} 自己抛了，证据带首帧。 */
    public static final String BOOTSTRAP_FALLBACK_THREW = "BOOTSTRAP_FALLBACK_THREW";

    /** 游戏主类的官方（混淆/mojmap）内部名：接缝唯一的入口。 */
    static final String GAME_MAIN = "net/minecraft/client/main/Main";

    private HostLauncher() {}

    /** 接缝拒绝：码 + 证据。调用方折成退出码与拒绝记录，不在这里 {@code System.exit}。 */
    public static final class LaunchRefused extends Exception {

        private static final long serialVersionUID = 1L;

        private final String code;

        LaunchRefused(String code, String evidence, Throwable cause) {
            super(code + ": " + evidence, cause);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /**
     * 用我们的加载器拉起客户端。
     *
     * @param gameArgs 启动参数，原样透传给主类 {@code main}
     * @param hostJar  客户端 jar（给了 {@code mappings} 时是官方混淆名）
     * @param mappings official→intermediary 的 Tiny v2 映射；不为 {@code null} 时宿主类会被改写成 intermediary
     * @param libraries 第三方库 jar：游戏类的父链、帧计算与 {@code ClassLoader} 的父范围都要它
     * @param modJars  待加载的模组 jar；零个是合法调用（只加载宿主类与内置注入源）
     * @throws LaunchRefused 接缝上的三种失败之一，带码与证据
     * @throws IOException   输入不可读（坏 jar、坏映射），由调用方按 {@code LIBRARY_JAR_UNUSABLE} 处理
     */
    public static void launch(
            List<String> gameArgs,
            Path hostJar,
            Path mappings,
            List<Path> libraries,
            List<Path> modJars)
            throws LaunchRefused, IOException {
        IntermediaryNames names = IntermediaryNames.load(mappings, hostJar);
        Map<String, byte[]> hostClasses = RemappedGameClasses.prepare(HostClassLoader.readClasses(hostJar), names).allBytes();
        // 注入的类表 = 宿主字节 + 库字节：帧计算要解析父链，而 netty、brigadier、datafixerupper
        // 这些父类只在库里。少了它们，注入会以 FRAME_HIERARCHY_UNRESOLVED 收场——那是我们的类表不全。
        Map<String, byte[]> classTable = new LinkedHashMap<>(hostClasses);
        for (Path library : libraries) {
            for (Map.Entry<String, byte[]> entry : HostClassLoader.readClasses(library).entrySet()) {
                classTable.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
        JarInjectionTargetRegistry index =
                JarInjectionTargetRegistry.fromClassesDirectory(LoaderMain.rewrittenHostClasses(hostJar, mappings));
        LoaderPipeline.Verdict verdict = new LoaderPipeline().load(modJars, index);
        if (verdict instanceof LoaderPipeline.Verdict.Refused refused) {
            throw new LaunchRefused(
                    refused.refusals().isEmpty() ? HOST_LOADER_UNRESOLVED : refused.refusals().get(0).code(),
                    refused.refusals().isEmpty() ? "预检拒绝但没有给出拒绝记录" : refused.refusals().get(0).detail(),
                    null);
        }
        if (!(verdict instanceof LoaderPipeline.Verdict.Planned planned)) {
            throw new LaunchRefused(HOST_LOADER_UNRESOLVED, "装配层返回了未登记的判决形态: " + verdict, null);
        }
        Map<String, Path> jarsByFileName = new LinkedHashMap<>();
        for (Path modJar : modJars) {
            jarsByFileName.put(modJar.getFileName().toString(), modJar);
        }
        InjectionWiring.Applied injection = InjectionWiring.apply(planned.mods(), jarsByFileName, classTable);

        HostClassLoader loader;
        try {
            loader = HostClassLoader.openRemapped(hostJar, injection.transformedClasses(), names, libraries);
        } catch (IOException | RuntimeException | LinkageError unusable) {
            throw new LaunchRefused(HOST_LOADER_UNRESOLVED, String.valueOf(unusable), unusable);
        }
        // 整个游戏生命周期都在这个 TCCL 里：不关、不恢复。恢复成父加载器会让运行期后加载的类
        // 走回原版字节，等于接缝只在前几秒存在。
        Thread.currentThread().setContextClassLoader(loader);
        HostLoaderHandle.set(loader);
        try {
            ForgeCompat.install(loader);
            FabricCompat.install(loader);
        } catch (RuntimeException | LinkageError unusable) {
            throw new LaunchRefused(HOST_LOADER_UNRESOLVED, "兼容垫片装不进宿主加载器: " + unusable, unusable);
        }

        Class<?> mainClass;
        Method main;
        String intermediaryName = names.mapClass(GAME_MAIN);
        try {
            mainClass = Class.forName(intermediaryName.replace('/', '.'), false, loader);
        } catch (ClassNotFoundException | LinkageError absent) {
            throw new LaunchRefused(GAME_MAIN_ABSENT,
                    GAME_MAIN + " → " + intermediaryName + " 在宿主加载器里不存在: " + absent, absent);
        }
        try {
            main = mainClass.getMethod("main", String[].class);
        } catch (NoSuchMethodException absent) {
            throw new LaunchRefused(GAME_MAIN_ABSENT,
                    mainClass.getName() + " 没有 public static void main(String[]): " + absent, absent);
        }
        // 入口点必须在原版引导之后才跑，而 Main 自己会调 Bootstrap.bootStrap()——所以触发点只有两个：
        // ② 的 RETURN 注入（装上了就什么都不做，等它来触发），或这里在调 Main 之前自己引导一次（① 兜底）。
        if (!injection.bootstrapHook().applied()) {
            ensureBootstrappedBeforeMain(loader, injection.bootstrapHook());
        }
        try {
            main.invoke(null, (Object) gameArgs.toArray(new String[0]));
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause() == null ? thrown : thrown.getCause();
            throw new LaunchRefused(GAME_MAIN_THREW, firstFrame(cause), cause);
        } catch (IllegalAccessException | IllegalArgumentException unusable) {
            throw new LaunchRefused(HOST_LOADER_UNRESOLVED, "主类 main 不可调用: " + unusable, unusable);
        }
    }

    /** 首帧证据：异常类名 + 最内层我们或游戏的帧，够人一眼看出崩在哪。 */
    private static String firstFrame(Throwable failure) {
        StackTraceElement[] frames = failure.getStackTrace();
        String frame = frames.length == 0 ? "无帧" : frames[0].toString();
        return failure.getClass().getName() + ": " + failure.getMessage() + " @ " + frame;
    }

    /**
     * ① 兜底：在调 {@code Main} 之前由我们反射调用原版引导，再触发待执行入口点。
     *
     * <p>只有 ② 没装上时才走到这里。引导类或方法解析不到不是「跳过」，而是拒绝：入口点没有触发点，
     * 继续往下就等于静默不跑入口点，而玩家只会看到模组没生效。
     */
    private static void ensureBootstrappedBeforeMain(HostClassLoader loader, InjectionWiring.HookStatus hook)
            throws LaunchRefused {
        Class<?> bootstrap;
        try {
            bootstrap = Class.forName(BootstrapHook.TARGET_CLASS, false, loader);
        } catch (ClassNotFoundException | LinkageError absent) {
            throw new LaunchRefused(BOOTSTRAP_FALLBACK_UNRESOLVED,
                    BootstrapHook.TARGET_CLASS + " 在宿主加载器里不存在，入口点没有可用的触发点: " + absent, absent);
        }
        Method bootStrap;
        try {
            bootStrap = bootstrap.getMethod(BootstrapHook.BOOT_STRAP);
        } catch (NoSuchMethodException absent) {
            throw new LaunchRefused(BOOTSTRAP_FALLBACK_UNRESOLVED,
                    BootstrapHook.TARGET_CLASS + " 没有 public " + BootstrapHook.BOOT_STRAP
                            + BootstrapHook.BOOT_STRAP_DESCRIPTOR + ": " + absent, absent);
        }
        try {
            PendingEntrypoints.bootstrapBeforeMain(() -> invokeBootStrap(bootStrap), hook, System.out::println);
        } catch (IllegalStateException failed) {
            // 受检异常穿不过 Runnable，invokeBootStrap 已按码包成 IllegalStateException；这里折成接缝拒绝记录。
            throw new LaunchRefused(BOOTSTRAP_FALLBACK_THREW, failed.getMessage(), failed.getCause());
        }
    }

    /** 反射调用原版引导；异常按码包成 IllegalStateException（码在消息首行，接缝据此拒绝）。 */
    private static void invokeBootStrap(Method bootStrap) {
        try {
            bootStrap.invoke(null);
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause() == null ? thrown : thrown.getCause();
            throw new IllegalStateException(BOOTSTRAP_FALLBACK_THREW + ": 原版引导抛出 " + firstFrame(cause), cause);
        } catch (IllegalAccessException unusable) {
            throw new IllegalStateException(BOOTSTRAP_FALLBACK_THREW + ": 引导方法不可调用: " + unusable, unusable);
        }
    }

}
