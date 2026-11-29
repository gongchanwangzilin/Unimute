package dev.unimute.host.builtin;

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

    /** 这几行画不出来：带码，只报一次。绘制失败不影响加载，也不影响原版那一屏。 */
    public static final String DRAW_FAILED = "UI_SPLASH_STATUS_FAILED";

    /** 契约里的目标版本读不到：品牌行写 UNKNOWN 并记一条缺口（这不是「1.20.1」的替身）。 */
    public static final String VERSION_UNKNOWN = "UI_SPLASH_VERSION_UNKNOWN";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String GRAPHICS = "net.minecraft.class_332";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String FONT = "net.minecraft.class_327";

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

    private SplashStatus() {}

    /**
     * 画几行状态（由原版加载屏的 {@code render} 末尾调用）。
     *
     * @param graphics 原版 {@code class_332}（每次调用都是新的，不能缓存）
     */
    public static void draw(Object graphics) {
        try {
            Api resolved = api();
            // 启动早期还没有客户端实例是正常形态（这一帧什么都不画，也不是失败），
            // 所以这里不写「拿到 null 就 return」那条分支——用 Optional 让「没有实例」这条分支根本不存在。
            resolved.instanceOptional().ifPresent(client -> drawFor(resolved, client, graphics));
        } catch (RuntimeException | LinkageError failed) {
            reportDefect(failed);
        }
    }

    /** 真的画那几行：只在拿到客户端实例时调用。 */
    private static void drawFor(Api resolved, Object client, Object graphics) {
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

    /** 目标版本来自契约表；读不到就答 UNKNOWN 并记缺口，绝不在这里写死一个版本号。 */
    static String targetVersion() {
        try {
            return LoaderIdentity.minecraft();
        } catch (RuntimeException absent) {
            reportDefect(VERSION_UNKNOWN, String.valueOf(absent.getMessage()));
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
        return "模组 " + (mods < 0 ? "UNKNOWN" : mods + " 个")
                + " · 入口点 " + entrypoints
                + " · 缺口 " + gaps;
    }

    /**
     * 当前那件要人知道的事：优先报**入口点级失败**（那是玩家马上会感觉到的「这个模组没生效」），
     * 没有失败就报第一条有缺失的制品；两样都没有就返回 {@code null}——没有事实就不占一行。
     */
    static String currentLine() {
        var failures = PendingEntrypoints.failuresSnapshot();
        if (!failures.isEmpty()) {
            var first = failures.get(0);
            return "当前：" + first.subject() + "（" + first.code() + "，已跳过）";
        }
        LoadOutcomeModel model = LoadOutcomeModel.from(LoadReportHandle.current());
        for (LoadOutcomeModel.Row row : model.rows()) {
            if (!row.missing().isEmpty()) {
                return "当前：" + row.artifact() + "（" + row.status() + "）";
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
        HostBridge.recordGap(DRAW_FAILED, detail);
        System.out.println(DRAW_FAILED + ": " + detail);
    }

    /** 记一条缺口码并印一行：契约与绘制两处的失败都走这一个汇。 */
    private static void reportDefect(String code, String detail) {
        HostBridge.recordGap(code, detail);
        System.out.println(code + ": " + detail);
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

        private Api(Method width, Method height, Method drawText, Method textOf,
                java.lang.reflect.Field font, Method instance) {
            this.width = width;
            this.height = height;
            this.drawText = drawText;
            this.textOf = textOf;
            this.font = font;
            this.instance = instance;
        }

        static Api of(ClassLoader host) {
            Class<?> graphics = load(host, GRAPHICS);
            Class<?> text = load(host, TEXT);
            Class<?> client = load(host, CLIENT);
            Class<?> fontType = load(host, FONT);
            try {
                java.lang.reflect.Field fontField = client.getField("field_1772");
                fontField.setAccessible(true);
                return new Api(
                        graphics.getMethod("method_51421"),
                        graphics.getMethod("method_51443"),
                        graphics.getMethod("method_27535", fontType, text, int.class, int.class, int.class),
                        text.getMethod("method_43470", String.class),
                        fontField,
                        client.getMethod("method_1551"));
            } catch (NoSuchMethodException | NoSuchFieldException absent) {
                throw new IllegalStateException(DRAW_FAILED + ": 宿主加载器里缺成员: " + absent, absent);
            }
        }

        /** 客户端实例：启动早期还没有就是空（那是正常形态），不返回 null 让调用方去判。 */
        java.util.Optional<Object> instanceOptional() {
            return java.util.Optional.ofNullable(invoke(instance, null));
        }

        Object fontOf(Object client) {
            try {
                return font.get(client);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(DRAW_FAILED + ": 字体字段 field_1772 不可访问", blocked);
            }
        }

        Object invoke(Method method, Object target, Object... arguments) {
            try {
                method.setAccessible(true);
                return method.invoke(target, arguments);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(DRAW_FAILED + ": " + method.getName() + " 不可访问", blocked);
            } catch (InvocationTargetException threw) {
                throw new IllegalStateException(DRAW_FAILED + ": " + method.getName() + " 抛出 "
                        + threw.getCause(), threw.getCause());
            }
        }
    }

    private static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(DRAW_FAILED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）",
                    absent);
        }
    }
}
