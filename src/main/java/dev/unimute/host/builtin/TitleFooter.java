package dev.unimute.host.builtin;

import dev.unimute.failure.HostCodes;
import dev.unimute.host.ClientBrand;
import dev.unimute.host.FabricModIndex;
import dev.unimute.host.HostBridge;
import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 主菜单左下角那一行加载器身份：名字 + 版本 + 这次真正加载的模组件数。
 *
 * <p><b>画在原版左下角，不画在标题上</b>：原版主菜单左下角本来就有一行版本串
 * （{@code Minecraft 1.20.1/unimute (Modded)}，绘制点是 {@code class_442#method_25394} 里的
 * {@code iconst_2} / {@code height-10}，见 javap 原文）。这一行身份是同一段落的第二行——同一个左端点、
 * 同一种小号字体、同一个 {@code drawString}（带阴影，与原版那行是同一个方法 {@code class_332#method_25303}），
 * 只是颜色暗一档。**不居中、不斜排、不画在标题正下方**：用户原话是「这个信息是会显示到左下角
 * 而不是融入标题页面」。
 *
 * <p><b>为什么在我们上面那一行</b>：版本串的基线是 {@code height - 10}，字形盒 9px。
 * 它下面到窗口底边只剩 10 个 GUI 像素，再放一行 9px 的字在任何缩放下都会被底边裁掉（甚至会画到窗口外面）。
 * 所以同一段落写成两行，上面那行是我们的、下面那行还是原版的版本串——两行都完整可见，谁也不压谁。
 *
 * <p><b>模组件数取自本次运行的模组表</b>（{@link FabricModIndex#containers()}，与启动画面那一行同源），
 * 不是常量、不是上一次的数。拿不到时只印名字与版本，并打一行
 * {@code unimute ui footer count=absent reason=…}——绝不编一个数字。
 *
 * <p>所有原版成员一律反射：本类的常量池里不出现 {@code net.minecraft.*} 类型，宿主加载器换版时
 * 缺的只是反射解析，不是类链接。
 */
public final class TitleFooter {

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String GRAPHICS = "net.minecraft.class_332";
    private static final String FONT = "net.minecraft.class_327";

    /** 原版版本串的左端点（{@code class_442#method_25394} 里 {@code iconst_2}）。 */
    private static final int LEFT_INSET = 2;

    /** 我们与版本串基线的距离：字体高 9 + 1 像素空隙。 */
    private static final int LINE_LIFT = 10;

    /** 颜色：原版版本串是白色（{@code 16777215}），我们暗一档，读起来是「同一段落里的次要一行」。 */
    private static final int COLOR = 0xFF9A9A9A;

    /** 绘制失败只报一次：这一行每帧都画，几十条同一句会把真正的信号埋掉。 */
    private static final AtomicBoolean reportedFailure = new AtomicBoolean();

    /** 「模组件数拿不到」只报一次（原因固定，重复打没有新信息）。 */
    private static final AtomicBoolean reportedAbsentCount = new AtomicBoolean();

    /** 上一次打进日志的那一行文字：内容变了才再打一条，避免每帧一行。 */
    private static volatile String loggedText;

    private static Api api;

    private TitleFooter() {}

    /**
     * 画这一行。**唯一的调用点是原版主菜单 {@code class_442#method_25394} 的 {@code RETURN}**
     * （见 {@link TitleScreenFooterHook}）。
     *
     * @param graphics 原版 {@code class_332}（每帧都是新对象，不能缓存）
     */
    public static void draw(Object graphics) {
        try {
            Api resolved = api();
            resolved.instance().ifPresent(client -> drawFor(resolved, graphics, client));
        } catch (RuntimeException | LinkageError failed) {
            reportDefect(failed);
        }
    }

    /** 真正落笔：只写字，不铺底、不画框、不动 z 序。 */
    private static void drawFor(Api resolved, Object graphics, Object client) {
        int height = (Integer) resolved.invoke(resolved.height, graphics);
        int mods = modCount();
        String text = text(mods);
        int y = height - LINE_LIFT - LINE_LIFT;
        resolved.invoke(resolved.drawText, graphics, resolved.fontOf(client),
                text, LEFT_INSET, y, COLOR);
        logOnce(text, y, mods);
    }

    /**
     * 这一行要写的字：{@code Unimute <版本> | <N> mods}。
     *
     * <p>只用 ASCII：这一行早期就会上屏，字库资源到位之前写中文一定是永久方块。
     * 主语是加载器自己的名字与模组数，不出现「我们」——玩家会读到这一行。
     *
     * @param mods 本次加载的模组件数；{@code -1} 表示拿不到（此时只印名字与版本，不编数字）
     */
    static String text(int mods) {
        String identity = "Unimute " + ClientBrand.loaderVersion();
        return mods < 0 ? identity : identity + " | " + mods + " mods";
    }

    /** 本次加载的模组件数；模组表还没装配时给 {@code -1} 并留一行原因。 */
    private static int modCount() {
        return FabricModIndex.containers()
                .map(Collection::size)
                .orElseGet(TitleFooter::absentCount);
    }

    /** 模组表还没装配：留一行原因，返回「拿不到」这个明确的值。 */
    private static int absentCount() {
        reportAbsentCount("本次运行的模组表还没装配（FabricModIndex.containers 为空）");
        return -1;
    }

    /** 模组件数拿不到时的唯一出口：一行原因，只打一次。 */
    private static void reportAbsentCount(String reason) {
        if (reportedAbsentCount.compareAndSet(false, true)) {
            System.out.println("unimute ui footer count=absent reason=" + reason);
        }
    }

    /** 这一行画出去之后留一条可核的证据：内容、坐标、件数。内容变了才再打。 */
    private static void logOnce(String text, int y, int mods) {
        if (text.equals(loggedText)) {
            return;
        }
        loggedText = text;
        System.out.println("unimute ui footer line=\"" + text + "\" x=" + LEFT_INSET + " y=" + y
                + " mods=" + (mods < 0 ? "absent" : Integer.toString(mods)));
    }

    /** 失败的可读汇：一行码 + 一句人话，只报一次。 */
    private static void reportDefect(Throwable failed) {
        if (!reportedFailure.compareAndSet(false, true)) {
            return;
        }
        String detail = failed + "；主菜单左下角那行加载器身份这次没画出来（原版版本串不受影响）";
        HostBridge.FacadeGap gap = HostBridge.recordGap(HostCodes.UI_SPLASH_STATUS_FAILED, "主菜单左下角身份行",
                detail, HostBridge.ATTRIBUTION_OURS);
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

        private final Method height;
        private final Method drawText;
        private final java.lang.reflect.Field font;
        private final Method instance;

        private Api(Method height, Method drawText, java.lang.reflect.Field font, Method instance) {
            this.height = height;
            this.drawText = drawText;
            this.font = font;
            this.instance = instance;
        }

        static Api of(ClassLoader host) {
            Class<?> graphics = load(host, GRAPHICS);
            Class<?> client = load(host, CLIENT);
            Class<?> fontType = load(host, FONT);
            try {
                java.lang.reflect.Field fontField = client.getField("field_1772");
                fontField.setAccessible(true);
                return new Api(
                        graphics.getMethod("method_51443"),
                        graphics.getMethod("method_25303", fontType, String.class,
                                int.class, int.class, int.class),
                        fontField,
                        client.getMethod("method_1551"));
            } catch (NoSuchMethodException | NoSuchFieldException absent) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED
                        + ": 宿主加载器里缺成员: " + absent, absent);
            }
        }

        /** 客户端实例；还没到那一步时为空（这一帧不画，也不是失败）。 */
        Optional<Object> instance() {
            return Optional.ofNullable(invoke(instance, null));
        }

        Object fontOf(Object client) {
            try {
                return font.get(client);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED
                        + ": 字体字段 field_1772 不可访问", blocked);
            }
        }

        Object invoke(Method method, Object target, Object... arguments) {
            try {
                method.setAccessible(true);
                return method.invoke(target, arguments);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": " + method.getName()
                        + " 不可访问", blocked);
            } catch (InvocationTargetException threw) {
                throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": " + method.getName()
                        + " 抛出 " + threw.getCause(), threw.getCause());
            }
        }
    }

    private static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(HostCodes.UI_SPLASH_STATUS_FAILED + ": 宿主加载器里没有 "
                    + binaryName + "（映射名对不上）", absent);
        }
    }
}
