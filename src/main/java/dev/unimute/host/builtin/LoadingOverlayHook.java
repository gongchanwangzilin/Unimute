package dev.unimute.host.builtin;

import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 加载层归我们：原版把它的 {@code LoadingOverlay} 挂上去之后，我们换成自己的那一份。
 *
 * <p>落点是 {@code class_310#method_18502(Lnet/minecraft/class_4071;)V}
 * （{@code setOverlay}）的 RETURN——原版构造完 {@code class_425} 之后正是走这一手把它存进
 * {@code private class_4071 aW}（见 {@code javap -p class_310}：{@code public void a(class_4071)}、
 * {@code public class_4071 aJ()}）。所以在它存好之后再用同一个 setter 存一次我们的，
 * 屏幕上的那块红底就换成了 {@link BrandLoadingOverlay}——**换对象，不叠层**。
 *
 * <p>重入：我们那次 setter 调用同样会走到本处理器。判据是「当前 overlay 已经是我们的了吗」——
 * 是就什么都不做，所以不会来回覆盖。这与标题那套线程本地标志是同一个形状，只是这里的判据更强：
 * 它读的是对象本身，而不是「我正在调」。
 *
 * <p>失败带码 {@link #ENFORCE_FAILED}，只报一次，不抛：加载层画不出来不该把启动打死，
 * 但玩家看到原版红底而日志里什么都没有，才是最坏的那种「我们什么都没做」。
 */
@Mixin(targets = LoadingOverlayHook.TARGET_CLASS)
public final class LoadingOverlayHook {

    /** 原版客户端类（intermediate 名）。 */
    public static final String TARGET_CLASS = "net.minecraft.class_310";

    /** {@code setOverlay(Overlay)}。 */
    public static final String SET_OVERLAY = "method_18502";

    public static final String SET_OVERLAY_DESCRIPTOR = "(Lnet/minecraft/class_4071;)V";

    /** 换加载层失败：写出来是哪一步。 */
    public static final String ENFORCE_FAILED = "UI_BRAND_OVERLAY_FAILED";

    private static final String OVERLAY_BASE = "net.minecraft.class_4071";

    private static final String CLIENT_INSTANCE = "method_1551";

    private static final String CLIENT_OVERLAY = "method_18506";

    private static final ThreadLocal<Boolean> REPLACING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile boolean reportedFailure;

    private static volatile boolean replaced;

    @Inject(method = "method_18502(Lnet/minecraft/class_4071;)V", at = @At("RETURN"))
    public void inject(CallbackInfo ci) {
        replace();
    }

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public LoadingOverlayHook() {}

    private static void replace() {
        if (REPLACING.get()) {
            return;
        }
        REPLACING.set(Boolean.TRUE);
        try {
            // 同上：X.class 是一条 SELF_TYPE 引用，合入后没有对应物；宿主加载器先问 TCCL，再问登记处。
            ClassLoader host = hostLoader();
            if (host == null) {
                reportFailure("按 TCCL 与登记处都解析不到 " + TARGET_CLASS
                        + "（TCCL=" + describe(Thread.currentThread().getContextClassLoader())
                        + " registered=" + describe(HostLoaderHandle.get()) + "）");
                return;
            }
            Class<?> clientType = Class.forName(TARGET_CLASS, false, host);
            Object client = clientType.getMethod(CLIENT_INSTANCE).invoke(null);
            if (client == null) {
                reportFailure("getInstance 返回 null");
                return;
            }
            Object current = clientType.getMethod(CLIENT_OVERLAY).invoke(client);
            if (current != null
                    && BrandLoadingOverlay.generatedClassName().equals(current.getClass().getName())) {
                return;
            }
            Class<?> overlayType = Class.forName(OVERLAY_BASE, false, host);
            Method setOverlay = clientType.getMethod(SET_OVERLAY, overlayType);
            Object ours = BrandLoadingOverlay.create();
            setOverlay.invoke(client, ours);
            replaced = true;
            System.out.println("loading-overlay replaced ours=" + ours.getClass().getName()
                    + " vanilla=" + (current == null ? "null" : current.getClass().getName())
                    + " via=" + TARGET_CLASS + "#" + SET_OVERLAY + SET_OVERLAY_DESCRIPTOR);
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException absent) {
            reportFailure(String.valueOf(absent));
        } catch (InvocationTargetException threw) {
            reportFailure(String.valueOf(threw.getCause()));
        } finally {
            REPLACING.set(Boolean.FALSE);
        }
    }

    /** 当前加载层是不是我们的（报告用；换过就是 true）。 */
    public static boolean replaced() {
        return replaced;
    }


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
        System.out.println(ENFORCE_FAILED + " 加载层没换成我们的: " + detail
                + "（目标是 " + TARGET_CLASS + "#" + SET_OVERLAY + SET_OVERLAY_DESCRIPTOR + "）");
    }
}
