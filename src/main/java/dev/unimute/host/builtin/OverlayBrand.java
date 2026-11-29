package dev.unimute.host.builtin;

import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * 加载层替换的落地动作：**状态与逻辑都在这个普通类里**，不在注入处理器所在的类里。
 *
 * <p>与 {@link WindowBrand} 同一个理由：处理器被合进目标类时，它引用的本类静态字段跟着搬过去，
 * 而字段初始化不跟——目标类在自己的构造期调处理器就会读到 {@code null}。那边的真实栈是
 * {@code class_1041.<init> → method_4474 → inject → ENFORCING 为 null → NPE}；这里的目标
 * {@code class_310} 的构造器同样会在构造期走 {@code method_18502}，同一个坑，先搬出来。
 *
 * <p>判据：当前 overlay 已经是我们的类名就什么都不做（读对象本身，不读我们的标志），
 * 所以「原版设一次、我们设一次」不会来回循环。
 */
public final class OverlayBrand {

    /** 换加载层失败：写出来是哪一步。 */
    public static final String ENFORCE_FAILED = "UI_BRAND_OVERLAY_FAILED";

    private static final String CLIENT_CLASS = "net.minecraft.class_310";

    private static final String OVERLAY_BASE = "net.minecraft.class_4071";

    private static final String CLIENT_INSTANCE = "method_1551";

    private static final String CLIENT_OVERLAY = "method_18506";

    private static final String SET_OVERLAY = "method_18502";

    /** 窗口/客户端没建好时的耐心次数：启动早期拿到 null 是正常形态，不是失败。 */
    private static final int PATIENCE = 8;

    private static final ThreadLocal<Boolean> REPLACING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile boolean reportedFailure;

    private static int attempts;

    private OverlayBrand() {}

    /** 原版刚把它的 overlay 存好：换成我们的。 */
    public static void replace() {
        if (REPLACING.get()) {
            return;
        }
        REPLACING.set(Boolean.TRUE);
        try {
            Object client = invokeStatic(CLIENT_CLASS, CLIENT_INSTANCE);
            if (client == null) {
                attempts++;
                if (attempts >= PATIENCE) {
                    reportDefect("连续 " + attempts + " 次拿不到 Minecraft 实例");
                }
                return;
            }
            Object current = invoke(CLIENT_CLASS, client, CLIENT_OVERLAY);
            if (current != null
                    && BrandLoadingOverlay.generatedClassName().equals(current.getClass().getName())) {
                return;
            }
            Class<?> overlayType = Class.forName(OVERLAY_BASE, false, hostLoader());
            Method setOverlay = Class.forName(CLIENT_CLASS, false, hostLoader()).getMethod(SET_OVERLAY, overlayType);
            Object ours = BrandLoadingOverlay.create();
            setOverlay.invoke(client, ours);
            System.out.println("loading-overlay replaced ours=" + ours.getClass().getName()
                    + " vanilla=" + (current == null ? "null" : current.getClass().getName())
                    + " via=" + CLIENT_CLASS + "#" + SET_OVERLAY + "(L" + OVERLAY_BASE.replace('.', '/') + ";)V");
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException absent) {
            reportDefect(String.valueOf(absent));
        } catch (InvocationTargetException threw) {
            reportDefect(String.valueOf(threw.getCause()));
        } catch (RuntimeException | LinkageError broke) {
            reportDefect(String.valueOf(broke));
        } finally {
            REPLACING.set(Boolean.FALSE);
        }
    }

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
        // loader 可能是 bootstrap（`Class.forName(name, false, null)` 是合法形态，表示由 bootstrap 查），
        // 所以这里不写 null 守卫：null 交给 forName 自己表达，异常就是「没查到」，并留一条码。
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

    private static void reportDefect(String detail) {
        if (reportedFailure) {
            return;
        }
        reportedFailure = true;
        System.out.println(ENFORCE_FAILED + " 加载层没换成我们的: " + detail
                + "（目标是 " + CLIENT_CLASS + "#" + SET_OVERLAY + "(" + OVERLAY_BASE + ")）");
    }
}
