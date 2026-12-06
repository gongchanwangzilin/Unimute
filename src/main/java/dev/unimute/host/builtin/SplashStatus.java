package dev.unimute.host.builtin;

import dev.unimute.failure.HostCodes;
import dev.unimute.host.ClientBrand;
import dev.unimute.host.HostBridge;
import dev.unimute.host.HostLoaderHandle;
import dev.unimute.host.LoadReportHandle;
import dev.unimute.host.PendingEntrypoints;
import dev.unimute.host.shims.LoaderIdentity;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 启动画面上我们的那几行字：**画在原版加载层的语言里**，不铺底、不画框、不用自己的字体。
 *
 * <p>为什么不再自绘一层：上一版把原版加载层整个换成我们自己的（深色面板 + 黄色等宽字），
 * 结果是「另一个启动器」而不是「原版多了几行状态字」，而且那块面板没按缩放换算，右半屏全黑。
 * 用户口径：不要自绘一套启动画面，回到原版，只往它的语言里灌数据。
 *
 * <p>所以绘制点是原版 {@code class_425}（加载屏）的 {@code render} 末尾：原版画完它的 logo 与进度条，
 * 我们紧接着用自己的字体类（就是原版那个 {@code class_327}）在进度条上方写几行。
 *
 * <p><b>每一行都是一条我们真的持有的事实</b>：模组数来自本次装配的模组表，入口点 ran/total 来自
 * 登记簿，缺口数来自 {@code LoadReport}。拿不到的写 {@code UNKNOWN}，**不许用 {@code 0/0} 冒充**。
 */
public final class SplashStatus {

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String GRAPHICS = "net.minecraft.class_332";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String FONT = "net.minecraft.class_327";

    /** 原版加载屏的中间名：我们的绘制只跟着它走（它不渲染，我们就不存在）。 */
    static final String LOADING_OVERLAY = "net.minecraft.class_425";

    /** 原版清空 overlay 时打的台账行；判据是这一整行前缀，别改措辞（验收按它数）。 */
    static final String DETACHED_LEDGER = "unimute ui loading-overlay detached";

    /** 当前屏字段：{@code private Screen currentScreen}，台账里 {@code screen=} 说的就是它。 */
    private static final String SCREEN_FIELD = "field_1755";

    private static final int BRAND_COLOR = 0xFFFF80;
    private static final int FACT_COLOR = 0xD0D0D0;
    private static final int CURRENT_COLOR = 0xFFFFFF;

    /** 行高与原版字体一致（9px 字形 + 2px 行距）。 */
    private static final int LINE_HEIGHT = 11;

    /** 文字块的底边到窗口底部的距离：原版进度条在 h-30 附近，我们停在它上方。 */
    private static final int BOTTOM_MARGIN = 38;

    /** 左对齐的起点：与原版进度条左端对齐（条宽固定 200，居中）。 */
    private static final int LEFT_INSET = 100;

    private static boolean reportedFailure;

    private static Api api;

    /** 本阶段我们真的画过帧。只用于「停」这件事的台账，<b>不参与要不要画的判断</b>。 */
    private static final java.util.concurrent.atomic.AtomicBoolean DRAWN =
            new java.util.concurrent.atomic.AtomicBoolean();

    /** 「已经停了」这句台账只打一次，避免原版每换一次 overlay 就重复一行。 */
    private static final java.util.concurrent.atomic.AtomicBoolean DETACHED_REPORTED =
            new java.util.concurrent.atomic.AtomicBoolean();

    private SplashStatus() {}

    /**
     * 画几行状态。**唯一的调用点是原版加载屏 {@code class_425#method_25394} 的 RETURN**：
     * 原版那一屏在画，我们就画；原版收工、不再渲染，我们就一个字都不会再写。
     *
     * <p>这条判据用的是原版自己的状态，不是我们自己的布尔——那个布尔只用来证明「我们停过」。
     *
     * @param graphics 原版 {@code class_332}（每次调用都是新的，不能缓存）
     */
    public static void draw(Object graphics) {
        try {
            Api resolved = api();
            resolved.instance().ifPresent(client -> drawFor(resolved, graphics, client));
        } catch (RuntimeException | LinkageError failed) {
            reportDefect(failed);
        }
    }

    /** 真正落笔：只写字，不铺底、不画框、不动 z 序、不设 currentScreen。 */
    private static void drawFor(Api resolved, Object graphics, Object client) {
        int width = (Integer) resolved.invoke(resolved.width, graphics);
        int height = (Integer) resolved.invoke(resolved.height, graphics);
        Object font = resolved.fontOf(client);
        List<String> lines = lines();
        int y = height - BOTTOM_MARGIN - (lines.size() - 1) * LINE_HEIGHT;
        int index = 0;
        for (String line : lines) {
            if (!line.isEmpty()) {
                Object component = resolved.invoke(resolved.textOf, null, line);
                resolved.invoke(resolved.drawText, graphics, font, component,
                        Math.max(4, width / 2 - LEFT_INSET), y, colorOf(index));
            }
            y += LINE_HEIGHT;
            index++;
        }
        DRAWN.set(true);
    }

    /**
     * 原版换了 overlay（{@code class_310#method_18502} 的 RETURN；由 {@code LoadingPhaseHook} 的注入处理器调用）。
     *
     * <p>原版加载屏自己在收工时把 overlay 换成 {@code null}，所以这一步是「原版收工」的原始信号：
     * 换成别的（含 {@code null}）就是**我们从此不再绘制**，此刻打一行台账，
     * 让日志能证明时序——截图只能看到一瞬间，日志能证明「音乐响的时候我们没在写正在加载」。
     *
     * <p><b>必须 public</b>：处理器被合进 {@code net.minecraft.class_310}，调用点就住在那个类里，
     * 跨包访问非 public 成员得到的是 {@code IllegalAccessError}（真实事故：游戏死在
     * {@code Initializing game}）。这条不是风格要求，是「被别人的字节码调用」的固有条件。
     *
     * @param overlay 新的 overlay；{@code null} 表示原版清空了它
     */
    public static void overlayReplaced(Object overlay) {
        boolean loading = overlay != null && LOADING_OVERLAY.equals(overlay.getClass().getName());
        if (loading) {
            // 新的加载阶段（例如资源重载又挂了一次加载屏）：重新开始记「画过没有」。
            DRAWN.set(false);
            DETACHED_REPORTED.set(false);
            return;
        }
        if (DRAWN.get() && DETACHED_REPORTED.compareAndSet(false, true)) {
            System.out.println(DETACHED_LEDGER + " screen=" + currentScreen());
        }
    }

    /** 当前原版屏的名字（{@code class_310.field_1755}）；没有屏时答 {@code none}。 */
    private static String currentScreen() {
        try {
            return api().screen().map(screen -> screen.getClass().getName()).orElse("none");
        } catch (RuntimeException | LinkageError failed) {
            reportDefect(failed);
            return "unknown";
        }
    }

    /**
     * 这一次要写的几行：品牌、计数、以及（有的话）当前那件要人知道的事。
     *
     * <p>顺序即绘制顺序；最后一行最靠下（贴着进度条）。
     */
    static List<String> lines() {
        List<String> lines = new ArrayList<>(3);
        lines.add(ClientBrand.brand(targetVersion()));
        lines.add(countsLine());
        String current = currentLine();
        if (current != null) {
            lines.add(current);
        }
        return lines;
    }

    /** 目标版本第一次问出来的结果（成功或失败都记住）：绘制每帧都读它，但同一件事只报一次。 */
    private static String targetVersionCache;

    /**
     * 目标版本来自契约表；读不到就答 UNKNOWN 并记缺口，绝不在这里写死一个版本号。
     *
     * <p><b>只问一次</b>：这一行每帧都要画，从前每帧都去问一次契约表、失败就每帧打一条码，
     * 几十行同一句会把真正的信号埋掉（与 {@code UI_MODS_FIELD_UNREADABLE} 是同一族）。
     * 结果（含失败）缓存在这里，之后每帧拿同一个值。
     */
    static String targetVersion() {
        if (targetVersionCache == null) {
            targetVersionCache = resolveTargetVersion();
        }
        return targetVersionCache;
    }

    private static String resolveTargetVersion() {
        try {
            return LoaderIdentity.minecraft();
        } catch (RuntimeException absent) {
            reportDefect(HostCodes.UI_SPLASH_VERSION_UNKNOWN, String.valueOf(absent.getMessage()));
            return "UNKNOWN";
        }
    }

    /** {@code 模组 N 个 · 入口点 ran/total · 缺口 G}：三项各自独立，拿不到就写 UNKNOWN。 */
    static String countsLine() {
        int mods = dev.unimute.host.FabricModIndex.containers().map(Collection::size).orElse(-1);
        int pending = PendingEntrypoints.pendingCountSnapshot();
        int ran = PendingEntrypoints.ranCountSnapshot();
        LoadOutcomeModel model = LoadOutcomeModel.from(LoadReportHandle.current());
        String gaps = model.unknownCode() == null ? Integer.toString(model.gaps()) : "UNKNOWN";
        String entrypoints = pending < 0 || ran < 0 ? "UNKNOWN" : ran + "/" + pending;
        // 早期屏幕只用 ASCII：这一刻字库还没加载，CJK 画出来必然是豆腐块（UNIM-34 实测）。
        // 门面默认英文、中文作为本地化，且只在语言管理器就绪后才显示。
        // 量词是消歧用的，不是装饰：同一个词「Gaps」在模组屏那一行指的是**件数**（带缺口的制品件数），
        // 这里指的是**条数**（我们放弃的能力条数）。两处各自带单位，玩家才不会把两个数记混。
        return "Mods " + (mods < 0 ? "UNKNOWN" : Integer.toString(mods))
                + " | Entrypoints " + entrypoints
                + " | Gaps " + gaps + " items";
    }

    /**
     * 当前那件要人知道的事：优先报**入口点级失败**（那是玩家马上会感觉到的「这个模组没生效」），
     * 没有失败就报第一条有缺失的制品；两样都没有就返回 {@code null}——没有事实就不占一行。
     */
    static String currentLine() {
        var failures = PendingEntrypoints.failuresSnapshot();
        if (!failures.isEmpty()) {
            var first = failures.get(0);
            return "Now: " + first.subject() + " (" + first.code() + ", skipped)";
        }
        LoadOutcomeModel model = LoadOutcomeModel.from(LoadReportHandle.current());
        for (LoadOutcomeModel.Row row : model.rows()) {
            if (!row.missing().isEmpty()) {
                return "Now: " + row.artifact() + " (" + row.status() + ")";
            }
        }
        return null;
    }

    private static int colorOf(int index) {
        return switch (index) {
            case 0 -> BRAND_COLOR;
            case 1 -> FACT_COLOR;
            default -> CURRENT_COLOR;
        };
    }

    /** 失败的可读汇：一条带码台账 + 一行 stdout。闸门认这个名字，保证「画不出来」不是静默降级。 */
    private static void reportDefect(Throwable failed) {
        if (reportedFailure) {
            return;
        }
        reportedFailure = true;
        String detail = failed + "；启动画面上的状态字这次没画出来（原版那一屏不受影响）";
        HostBridge.FacadeGap gap = HostBridge.recordGap(HostCodes.UI_SPLASH_STATUS_FAILED, "启动画面状态字",
                detail, HostBridge.ATTRIBUTION_OURS);
        System.out.println(gap.line());
    }

    /** 记一条缺口码并印一行：契约与绘制两处的失败都走这一个汇。 */
    private static void reportDefect(String code, String detail) {
        HostBridge.FacadeGap gap = HostBridge.recordGap(code, "启动画面状态字", detail,
                HostBridge.ATTRIBUTION_OURS);
        System.out.println(gap.line());
    }

    // ---- 原版成员：一律反射，本类的常量池里不出现原版类型 ----

    private static Api api() {
        Api resolved = api;
        if (resolved == null) {
            resolved = Api.of(HostLoaderHandle.get());
            api = resolved;
        }
        return resolved;
    }

    /** 一次解析好的绘制手段：每帧都要用，不在每一帧里重新找方法。 */
    private static final class Api {

        private final Method width;
        private final Method height;
        private final Method drawText;
        private final Method textOf;
        private final java.lang.reflect.Field font;
        private final Method instance;
        private final java.lang.reflect.Field screen;

        private Api(Method width, Method height, Method drawText, Method textOf,
                java.lang.reflect.Field font, Method instance, java.lang.reflect.Field screen) {
            this.width = width;
            this.height = height;
            this.drawText = drawText;
            this.textOf = textOf;
            this.font = font;
            this.instance = instance;
            this.screen = screen;
        }

        static Api of(ClassLoader host) {
            Class<?> graphics = load(host, GRAPHICS);
            Class<?> text = load(host, TEXT);
            Class<?> client = load(host, CLIENT);
            Class<?> fontType = load(host, FONT);
            try {
                java.lang.reflect.Field fontField = client.getField("field_1772");
                fontField.setAccessible(true);
                java.lang.reflect.Field screenField = client.getField(SCREEN_FIELD);
                screenField.setAccessible(true);
                return new Api(
                        graphics.getMethod("method_51421"),
                        graphics.getMethod("method_51443"),
                        graphics.getMethod("method_27535", fontType, text, int.class, int.class, int.class),
                        text.getMethod("method_43470", String.class),
                        fontField,
                        client.getMethod("method_1551"),
                        screenField);
            } catch (NoSuchMethodException | NoSuchFieldException absent) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": 宿主加载器里缺成员: " + absent, absent);
            }
        }

        /** 客户端实例；启动早期还没有它时为空（这一帧不画，也不是失败）。 */
        Optional<Object> instance() {
            return Optional.ofNullable(invoke(instance, null));
        }

        /** 当前屏；没有屏（还在加载）时为空。 */
        Optional<Object> screen() {
            return instance().flatMap(this::readScreen);
        }

        private Optional<Object> readScreen(Object client) {
            try {
                return Optional.ofNullable(screen.get(client));
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": 当前屏字段 " + SCREEN_FIELD + " 不可访问", blocked);
            }
        }

        Object fontOf(Object client) {
            try {
                return font.get(client);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": 字体字段 field_1772 不可访问", blocked);
            }
        }

        Object invoke(Method method, Object target, Object... arguments) {
            try {
                method.setAccessible(true);
                return method.invoke(target, arguments);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": " + method.getName() + " 不可访问", blocked);
            } catch (InvocationTargetException threw) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": " + method.getName() + " 抛出 "
                        + threw.getCause(), threw.getCause());
            }
        }
    }

    private static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）",
                    absent);
        }
    }
}
