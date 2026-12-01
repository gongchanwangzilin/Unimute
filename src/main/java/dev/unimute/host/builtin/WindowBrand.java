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
    public static final String ENFORCE_FAILED =
            dev.unimute.failure.CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code();

    private static final String CLIENT_CLASS = "net.minecraft.class_310";

    private static final String WINDOW_CLASS = "net.minecraft.class_1041";

    private static final String CLIENT_INSTANCE = "method_1551";

    private static final String CLIENT_WINDOW = "method_22683";

    private static final String SET_TITLE = "method_4474";

    /** 原版缓存标题的字段（{@code private String title}）；{@code method_4474} 只写它。 */
    private static final String CACHED_TITLE_FIELD = "field_5192";

    /** 真正推给窗口的方法：内部就是 {@code GLFW.glfwSetWindowTitle}。 */
    private static final String PUSH_TITLE = "method_24286";

    /** 窗口标题的第一条通路：GLFW 自己。窗口刚建好时客户端对象还可能拿不到，它一直在。 */
    private static final String GLFW_CLASS = "org.lwjgl.glfw.GLFW";

    private static final String GLFW_CURRENT_CONTEXT = "glfwGetCurrentContext";

    private static final String GLFW_SET_TITLE = "glfwSetWindowTitle";

    /** 只有「第一次拿到窗口」才值得报失败：窗口建好之前的几次调用是正常的。 */
    private static final int PATIENCE = 8;

    private static final ThreadLocal<Boolean> ENFORCING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile String enforced;

    private static volatile boolean reportedFailure;

    private static volatile GlfwApi glfwApi;

    private static volatile WindowApi windowApi;

    private static int attempts;

    private WindowBrand() {}

    /**
     * 把窗口标题**收敛**到我们的品牌串。
     *
     * <p><b>为什么不能只是「设一次」</b>：原版把标题分开两处存——{@code class_1041#method_4474(String)}
     * 只把串缓存到字段 {@code field_5192}（{@code javap -c} 原文就一条 {@code putfield}），真正推给窗口的是
     * {@code method_24286(String)}（内部 {@code GLFW.glfwSetWindowTitle}）。原版在自己的初始化里又设了一次
     * {@code Minecraft* 1.20.1}，于是我们先写的那一次被盖掉——玩家截图里 t=32s 是我们的、t=55s 变回原版，
     * 就是这么来的。
     *
     * <p>所以这里改成收敛：每次被调用都
     * <ol>
     *   <li>把原版缓存的那个串改成我们的——此后原版任何一次「把缓存推给窗口」推的都是我们的串；</li>
     *   <li>立刻推一次窗口（走原版自己的 {@code method_24286}，它就是 {@code glfwSetWindowTitle}）；</li>
     *   <li>窗口对象还没有时退回 GLFW 直改（启动第一帧就要是我们的）。</li>
     * </ol>
     * 幂等：缓存已经是我们的串且窗口已经是我们的标题时，什么都没发生。
     *
     * <p>窗口/客户端还没建好（{@code getInstance()} 或 {@code getWindow()} 还是 {@code null}）时**什么都不做**，
     * 因为这是启动早期的正常形态；连续 {@value #PATIENCE} 次都拿不到才报一次失败。
     */
    public static void enforce() {
        if (ENFORCING.get()) {
            return;
        }
        String brand = ClientBrand.brand(SplashStatus.targetVersion());
        ENFORCING.set(Boolean.TRUE);
        try {
            // 第一条通路：GLFW 自己的标题。第一帧就要是我们的，不能等 class_310 这条链建好。
            applyGlfwTitle(brand);
            Object client = invokeStatic(CLIENT_CLASS, CLIENT_INSTANCE);
            Object window = client == null ? null : invoke(CLIENT_CLASS, client, CLIENT_WINDOW);
            if (window == null) {
                attempts++;
                if (attempts >= PATIENCE) {
                    reportDefect("连续 " + attempts + " 次拿不到窗口（Minecraft 实例或 Window 为 null）");
                }
                return;
            }
            WindowApi api = windowApi;
            if (api == null) {
                api = WindowApi.of(Class.forName(WINDOW_CLASS, false, hostLoader()));
                windowApi = api;
            }
            api.apply(window, brand);
            if (!brand.equals(enforced)) {
                enforced = brand;
                System.out.println("window-title enforced brand=" + brand
                        + " via=" + WINDOW_CLASS + "#" + SET_TITLE + "(Ljava/lang/String;)V+" + PUSH_TITLE + "()");
            }
        } catch (ClassNotFoundException | IllegalAccessException absent) {
            reportDefect(String.valueOf(absent));
        } catch (InvocationTargetException threw) {
            reportDefect(String.valueOf(threw.getCause()));
        } catch (RuntimeException | LinkageError broke) {
            reportDefect(String.valueOf(broke));
        } finally {
            ENFORCING.set(Boolean.FALSE);
        }
    }

    /** 窗口标题的两处：原版缓存的字段与真正推给 GLFW 的方法（{@code javap -c class_1041} 原文）。 */
    private static final class WindowApi {

        private final java.lang.reflect.Field cachedTitle;

        private final Method push;

        /** 上一次真正推给窗口的串：用来省掉重复的 {@code glfwSetWindowTitle}。 */
        private volatile String pushed;

        private WindowApi(java.lang.reflect.Field cachedTitle, Method push) {
            this.cachedTitle = cachedTitle;
            this.push = push;
        }

        static WindowApi of(Class<?> windowType) {
            try {
                java.lang.reflect.Field cached = windowType.getDeclaredField(CACHED_TITLE_FIELD);
                cached.setAccessible(true);
                Method push = windowType.getDeclaredMethod(PUSH_TITLE, String.class);
                push.setAccessible(true);
                return new WindowApi(cached, push);
            } catch (NoSuchFieldException | NoSuchMethodException absent) {
                throw new IllegalStateException(ENFORCE_FAILED + ": " + windowType.getName()
                        + " 上没有标题字段/方法: " + absent, absent);
            }
        }

        /**
         * 两步都做：先把原版缓存改成我们的，再推一次窗口。
         *
         * <p>幂等在这里守：推窗口这一步每一帧都调一次就是每秒六十次 {@code glfwSetWindowTitle}——
         * 只有「原版缓存变了」或「我们还没推过这个串」时才推。缓存已经是我们的串时，
         * 原版自己把它推给窗口也是推我们的，所以省这一步不会让标题变回去。
         */
        void apply(Object window, String brand) throws IllegalAccessException, InvocationTargetException {
            boolean changed = !brand.equals(cachedTitle.get(window));
            if (changed) {
                cachedTitle.set(window, brand);
            }
            if (changed || !brand.equals(pushed)) {
                push.invoke(window, brand);
                pushed = brand;
            }
        }
    }

    /**
     * 第一条通路：直接用 GLFW 改标题。
     *
     * <p>为什么要有这一条：窗口是 {@code glfwCreateWindow} 建出来的，标题在那一刻就定下了，而
     * {@code class_1041#method_4474} 那条通路要等客户端对象与 Window 对象都能反射拿到。第一帧就要是我们的标题，
     * 就不能只押后一条。
     *
     * <p>拿不到当前上下文（窗口还没建）是**正常形态**，直接返回，不算失败。
     */
    private static void applyGlfwTitle(String brand) {
        try {
            GlfwApi glfw = glfwApi;
            if (glfw == null) {
                glfw = GlfwApi.of(hostLoader());
                glfwApi = glfw;
            }
            long handle = glfw.currentContext();
            if (handle == 0L) {
                return;
            }
            glfw.setTitle(handle, brand);
        } catch (RuntimeException | LinkageError broke) {
            reportDefect(String.valueOf(broke));
        }
    }

    /** 一次解析好的 GLFW 手段：每帧都要用，不在每一帧里重新找方法。 */
    private static final class GlfwApi {

        private final Method currentContext;

        private final Method setTitle;

        private GlfwApi(Method currentContext, Method setTitle) {
            this.currentContext = currentContext;
            this.setTitle = setTitle;
        }

        static GlfwApi of(ClassLoader host) {
            try {
                Class<?> glfw = Class.forName(GLFW_CLASS, false, host);
                return new GlfwApi(
                        glfw.getMethod(GLFW_CURRENT_CONTEXT),
                        glfw.getMethod(GLFW_SET_TITLE, long.class, CharSequence.class));
            } catch (ClassNotFoundException | NoSuchMethodException absent) {
                throw new IllegalStateException(
                        ENFORCE_FAILED + ": 运行期拿不到 lwjgl 的 GLFW 标题通路: " + absent, absent);
            }
        }

        long currentContext() {
            return ((Number) call(currentContext)).longValue();
        }

        void setTitle(long handle, String brand) {
            call(setTitle, handle, brand);
        }

        private Object call(Method method, Object... arguments) {
            try {
                return method.invoke(null, arguments);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(ENFORCE_FAILED + ": " + method.getName() + " 不可访问", blocked);
            } catch (InvocationTargetException threw) {
                throw new IllegalStateException(ENFORCE_FAILED + ": " + method.getName() + " 抛出 "
                        + threw.getCause(), threw.getCause());
            }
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
