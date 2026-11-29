package dev.unimute.host.builtin;

import dev.unimute.host.ClientBrand;
import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * 窗口标题的落地动作：**状态与逻辑都在这个普通类里**，不在注入处理器所在的类里。
 *
 * <p>为什么必须搬出来：注入器把处理器合进目标类（{@code class_1041}）时，处理器引用的本类静态字段
 * 也跟着搬过去，而那个字段的初始化没跟过去——目标类在自己的构造期调处理器，读到的就是一个 {@code null}
 * 的 {@code ThreadLocal}，于是 {@code ThreadLocal.get()} 直接 NPE，客户端死在标题屏之前。真实栈：
 * {@code class_1041.<init> → method_4474 → inject → enforce（ENFORCING 为 null）}。
 *
 * <p>搬出来之后，处理器只剩一句 {@code invokestatic}；这个类的初始化由 JVM 在第一次调用时完成，
 * 与目标类的构造顺序无关。
 */
public final class WindowBrand {

    /** 补标题失败：写出来是哪一步。 */
    public static final String ENFORCE_FAILED = "UI_BRAND_TITLE_FAILED";

    private static final String CLIENT_CLASS = "net.minecraft.class_310";

    private static final String WINDOW_CLASS = "net.minecraft.class_1041";

    private static final String CLIENT_INSTANCE = "method_1551";

    private static final String CLIENT_WINDOW = "method_22683";

    private static final String SET_TITLE = "method_4474";

    /** 品牌串里的游戏版本：与启动摘要那一行同一个数，不另编。 */
    private static final String GAME_VERSION = "1.20.1";

    /** 只有「第一次拿到窗口」才值得报失败：窗口建好之前的几次调用是正常的。 */
    private static final int PATIENCE = 8;

    private static final ThreadLocal<Boolean> ENFORCING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile String enforced;

    private static volatile boolean reportedFailure;

    private static int attempts;

    private WindowBrand() {}

    /**
     * 原版刚设完标题：换成我们的。
     *
     * <p>窗口/客户端还没建好（{@code getInstance()} 或 {@code getWindow()} 还是 {@code null}）时**什么都不做**，
     * 因为这是启动早期的正常形态；连续 {@value #PATIENCE} 次都拿不到才报一次失败。
     */
    public static void enforce() {
        if (ENFORCING.get()) {
            return;
        }
        String brand = ClientBrand.brand(GAME_VERSION);
        if (brand.equals(enforced)) {
            return;
        }
        ENFORCING.set(Boolean.TRUE);
        try {
            Object client = invokeStatic(CLIENT_CLASS, CLIENT_INSTANCE);
            Object window = client == null ? null : invoke(CLIENT_CLASS, client, CLIENT_WINDOW);
            if (window == null) {
                attempts++;
                if (attempts >= PATIENCE) {
                    reportDefect("连续 " + attempts + " 次拿不到窗口（Minecraft 实例或 Window 为 null）");
                }
                return;
            }
            Method setTitle = Class.forName(WINDOW_CLASS, false, hostLoader()).getMethod(SET_TITLE, String.class);
            setTitle.invoke(window, brand);
            enforced = brand;
            System.out.println("window-title enforced brand=" + brand
                    + " via=" + WINDOW_CLASS + "#" + SET_TITLE + "(Ljava/lang/String;)V");
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException absent) {
            reportDefect(String.valueOf(absent));
        } catch (InvocationTargetException threw) {
            reportDefect(String.valueOf(threw.getCause()));
        } catch (RuntimeException | LinkageError broke) {
            reportDefect(String.valueOf(broke));
        } finally {
            ENFORCING.set(Boolean.FALSE);
        }
    }

    /** 宿主类只能由宿主加载器解析：先 TCCL（接缝契约里它整条生命周期都在），再登记处。 */
    private static ClassLoader hostLoader() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        if (loads(context)) {
            return context;
        }
        ClassLoader registered = HostLoaderHandle.get();
        if (loads(registered)) {
            return registered;
        }
        throw new IllegalStateException(ENFORCE_FAILED + ": 按 TCCL(" + describe(context) + ") 与登记处("
                + describe(registered) + ") 都解析不到 " + CLIENT_CLASS);
    }

    private static boolean loads(ClassLoader loader) {
        // loader 可以是 bootstrap（`Class.forName(name, false, null)` 是合法形态），所以不写 null 守卫：
        // null 交给 forName 自己表达，查不到就是查不到，并且留一条码。
        try {
            Class.forName(CLIENT_CLASS, false, loader);
            return true;
        } catch (ClassNotFoundException absent) {
            reportDefect("按 " + describe(loader) + " 解析不到 " + CLIENT_CLASS + ": " + absent);
            return false;
        }
    }

    private static Object invokeStatic(String className, String method) {
        try {
            Method resolved = Class.forName(className, false, hostLoader()).getMethod(method);
            return resolved.invoke(null);
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException absent) {
            reportDefect(String.valueOf(absent));
            return null;
        } catch (InvocationTargetException threw) {
            reportDefect(String.valueOf(threw.getCause()));
            return null;
        }
    }

    private static Object invoke(String className, Object target, String method) {
        try {
            Method resolved = Class.forName(className, false, hostLoader()).getMethod(method);
            return resolved.invoke(target);
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException absent) {
            reportDefect(String.valueOf(absent));
            return null;
        } catch (InvocationTargetException threw) {
            reportDefect(String.valueOf(threw.getCause()));
            return null;
        }
    }

    private static String describe(ClassLoader loader) {
        return loader == null ? "null" : loader.getClass().getName();
    }

    /** 只报一次：{@code setTitle} 启动期会被调用多次，同一句重复几十遍会把真正那条证据淹掉。 */
    private static void reportDefect(String detail) {
        if (reportedFailure) {
            return;
        }
        reportedFailure = true;
        System.out.println(ENFORCE_FAILED + " 窗口标题没换成我们的: " + detail
                + "（目标是 " + WINDOW_CLASS + "#" + SET_TITLE + "(Ljava/lang/String;)V）");
    }
}
