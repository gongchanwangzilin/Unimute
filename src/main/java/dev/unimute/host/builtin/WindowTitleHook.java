package dev.unimute.host.builtin;

import dev.unimute.host.ClientBrand;
import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 窗口标题归我们：原版把标题设成 {@code Minecraft*} 之后，立刻改成 {@code ClientBrand} 那一串。
 *
 * <p>为什么挂在 {@code setTitle} 的 RETURN 上，而不是挂在主类里设一次：原版在启动过程中会设好几次标题
 * （构造窗口、加载进度、进入世界后）。只在某一处覆盖，后面那次就把我们的名字换回去了——用户在截图里
 * 看到的正是这个形态：窗口标题是 {@code Minecraft* 1.20.1}。挂在这里的语义是「原版每次设标题，
 * 我们都在它之后补一次我们的」，与「谁后写谁赢」这条窗口事实对齐。
 *
 * <p>目标与方法名都是 1.20.1 的 intermediate 名：{@code class_1041}（Window）、
 * {@code method_4474(Ljava/lang/String;)V}（{@code setTitle}）。取实例走
 * {@code class_310.method_1551()}（{@code getInstance}）与 {@code method_22683()}（{@code getWindow}）。
 *
 * <p>重入：我们补标题时调用的还是同一个方法，所以会再次走到本处理器。用线程本地标志挡住，
 * 否则就是无限递归——这不是防御式代码，是这个挂法成立的前提。
 *
 * <p>失败不打死游戏（玩家的窗口已经起来了），但必须响亮：带码打一行，且只打一次，
 * 因为 {@code setTitle} 在启动过程中会被调用多次，同一句失败重复几十遍等于没有信息。
 */
@Mixin(targets = WindowTitleHook.TARGET_CLASS)
public final class WindowTitleHook {

    /** 原版窗口类（intermediate 名）。 */
    public static final String TARGET_CLASS = "net.minecraft.class_1041";

    /** {@code Window#setTitle(String)}。 */
    public static final String SET_TITLE = "method_4474";

    public static final String SET_TITLE_DESCRIPTOR = "(Ljava/lang/String;)V";

    /** 补标题失败：写出来是哪一步（取实例、取窗口、调 setTitle）。 */
    public static final String ENFORCE_FAILED = "UI_BRAND_TITLE_FAILED";

    private static final String CLIENT_CLASS = "net.minecraft.class_310";

    private static final String CLIENT_INSTANCE = "method_1551";

    private static final String CLIENT_WINDOW = "method_22683";

    /** 品牌串里那个游戏版本：与 {@code LoaderMain} 打的那一行同一个数，不另编。 */
    private static final String GAME_VERSION = "1.20.1";

    /** 我们自己正在设标题：此时再进来必须让开，否则递归。 */
    private static final ThreadLocal<Boolean> ENFORCING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile boolean reportedFailure;

    private static volatile String enforced;

    /**
     * 原版刚设完标题。
     *
     * <p>不声明参数：本处理器不需要知道原版设的是什么，只需要在它之后补我们的。
     */
    @Inject(method = "method_4474(Ljava/lang/String;)V", at = @At("RETURN"))
    public void inject(CallbackInfo ci) {
        enforce();
    }

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public WindowTitleHook() {}

    private static void enforce() {
        if (ENFORCING.get()) {
            return;
        }
        String brand = ClientBrand.brand(GAME_VERSION);
        if (brand.equals(enforced)) {
            return;
        }
        ENFORCING.set(Boolean.TRUE);
        try {
            // 处理器链里不许出现「本类当类型用」（X.class 就是一条 SELF_TYPE 引用）：
            // 合入目标之后那份引用没有对应物，注入器会按 MERGE_SELF_TYPE_REFERENCE 拒掉整条钩子。
            ClassLoader loader = hostLoader();
            if (loader == null) {
                reportFailure("按 TCCL 与登记处都解析不到 " + TARGET_CLASS
                        + "（TCCL=" + describe(Thread.currentThread().getContextClassLoader())
                        + " registered=" + describe(HostLoaderHandle.get()) + "）");
                return;
            }
            Class<?> client = Class.forName(CLIENT_CLASS, false, loader);
            Object instance = client.getMethod(CLIENT_INSTANCE).invoke(null);
            if (instance == null) {
                reportFailure("getInstance 返回 null（窗口还没建好）");
                return;
            }
            Object window = client.getMethod(CLIENT_WINDOW).invoke(instance);
            if (window == null) {
                reportFailure("getWindow 返回 null（窗口还没建好）");
                return;
            }
            Method setTitle = Class.forName(TARGET_CLASS, false, loader).getMethod(SET_TITLE, String.class);
            setTitle.invoke(window, brand);
            enforced = brand;
            System.out.println("window-title enforced brand=" + brand
                    + " via=" + TARGET_CLASS + "#" + SET_TITLE + SET_TITLE_DESCRIPTOR);
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException absent) {
            reportFailure(String.valueOf(absent));
        } catch (InvocationTargetException threw) {
            reportFailure(String.valueOf(threw.getCause()));
        } finally {
            ENFORCING.set(Boolean.FALSE);
        }
    }

    /**
     * 报一次失败并停在那里。
     *
     * <p>只报一次：{@code setTitle} 启动期会被调用多次，同一句重复几十遍会让真正的那条证据淹掉。
     * 不抛：此时玩家窗口已经在屏幕上，为一个标题把游戏打死是本末倒置；代价是名字没换成——
     * 所以必须有这一行，且带码。
     */

    /**
     * 宿主类只能由宿主加载器解析：接缝契约里 TCCL 在整条游戏生命周期都指向它，
     * 所以先问 TCCL，再问登记的那个；两个都不行才放弃，并把两个都写进拒绝行。
     *
     * <p>走默认类加载器（{@code Class.forName(name)}）会是「类不在运行期 classpath 上」——
     * app loader 里只有我们自己的类，游戏类一个都不在。
     */
    private static ClassLoader hostLoader() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        if (loads(context)) {
            return context;
        }
        ClassLoader registered = HostLoaderHandle.get();
        if (loads(registered)) {
            return registered;
        }
        return null;
    }

    private static boolean loads(ClassLoader loader) {
        if (loader == null) {
            return false;
        }
        try {
            Class.forName(TARGET_CLASS, false, loader);
            return true;
        } catch (ClassNotFoundException absent) {
            return false;
        }
    }

    private static String describe(ClassLoader loader) {
        return loader == null ? "null" : loader.getClass().getName();
    }

    private static void reportFailure(String detail) {
        if (reportedFailure) {
            return;
        }
        reportedFailure = true;
        System.out.println(ENFORCE_FAILED + " 窗口标题没换成我们的: " + detail
                + "（目标是 " + TARGET_CLASS + "#" + SET_TITLE + SET_TITLE_DESCRIPTOR + "）");
    }
}
