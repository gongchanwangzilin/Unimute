package dev.unimute.host;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * 游戏起来之后再崩，要崩在**玩家认得的那一页**上。
 *
 * <p>原来的做法是接住主类异常、带码拒绝、退出——对 stdout 判决是对的，对玩家是黑的：窗口已经开着，
 * 突然消失，日志在别处。「我们能看见，不代表用户能看见。」
 *
 * <p>所以这里把未捕获异常导到原版自己的崩溃路径（{@code CrashReport} + {@code Minecraft#crash}），
 * 并在正文里加我们的一节：码、制品、视野自述、注册扫描行、报告加载路径。
 *
 * <p>三条边界，写死在这里：
 * <ul>
 *   <li><b>判据是「{@code Minecraft} 实例在不在」，不是「有没有异常」。</b>窗口还没起来时归引导链那一层，
 *       本类只回 {@link Outcome#NO_WINDOW}——把窗口期的失败塞进一个还不存在的窗口，只会多一条伪造的路径；</li>
 *   <li>所有原版类型都在传入的宿主加载器里反射解析，本类的常量池里不许出现 {@code net.minecraft.*}
 *       （所以这里看不到任何一个原版类型的名字，只有字符串）；</li>
 *   <li>接不上就抛 {@link Unavailable}，由调用方落一条带码的拒绝记录，绝不假装已经展示过——
 *       那是把「用户没看见」记成「看见过」。</li>
 * </ul>
 */
final class GameCrashReport {

    /** 崩溃页里我们那一节：每一项都是可以直接读的事实，算不出来的写 UNKNOWN。 */
    record Context(String artifacts, String hostIndex, String registry, String reportPath) {}

    /** 这一次到底走到哪儿了：两态分开，「没窗口」不是缺陷，「接不上」是。 */
    enum Outcome {
        /** 原版崩溃页真的被调用了一次。 */
        SHOWN,
        /** 窗口还没起来（类或实例不在）：这条路本来就不该走，归引导链那一层。 */
        NO_WINDOW
    }

    /** 页面接不上：窗口在，但我们没能把异常导过去。这是加载器缺陷，必须留码。 */
    static final class Unavailable extends RuntimeException {

        private static final long serialVersionUID = 1L;

        Unavailable(String detail) {
            super(detail);
        }
    }

    private static final String MINECRAFT = "net.minecraft.client.Minecraft";
    private static final String CRASH_REPORT = "net.minecraft.CrashReport";
    private static final String MINECRAFT_ENTRY = "net/minecraft/client/Minecraft.class";

    private GameCrashReport() {}

    /**
     * 把这次崩溃导到原版崩溃页。
     *
     * @param loader  宿主加载器（原版类型只能在这里解析）
     * @param thrown  未捕获的异常
     * @param code    这次失败的拒绝码（页面上第一行就是它）
     * @param context 我们那一节的内容
     * @return 页面上真的调到了（{@link Outcome#SHOWN}），或窗口还不在（{@link Outcome#NO_WINDOW}）
     * @throws Unavailable 窗口在，但原版崩溃路径接不上
     */
    static Outcome present(ClassLoader loader, Throwable thrown, String code, Context context) {
        if (loader.getResource(MINECRAFT_ENTRY) == null) {
            return Outcome.NO_WINDOW;
        }
        Object minecraft = call(staticMethod(loader, MINECRAFT, "getInstance"), null);
        if (minecraft == null) {
            return Outcome.NO_WINDOW;
        }
        Object report = crashReport(loader, thrown, code, context);
        call(method(minecraft.getClass(), "crash", report.getClass()), minecraft, report);
        return Outcome.SHOWN;
    }

    private static Object crashReport(ClassLoader loader, Throwable thrown, String code, Context context) {
        Class<?> reportType = load(loader, CRASH_REPORT);
        Object report = construct(
                constructor(reportType, Throwable.class, String.class),
                thrown,
                "Unimute：加载器在运行期遇到未处理的异常（" + code + "）");
        Object category = call(method(reportType, "getCategory"), report);
        for (String line : lines(code, context)) {
            section(category, line);
        }
        return report;
    }

    /** 我们那一节的正文：一行一项，左边的名字是玩家能在页面上找到的坐标。 */
    private static String[] lines(String code, Context context) {
        return new String[] {
            "码 = " + code,
            "制品 = " + context.artifacts(),
            "视野 = " + context.hostIndex(),
            "注册扫描 = " + context.registry(),
            "加载报告 = " + context.reportPath(),
            "说明 = 先看「码」再看加载报告；如果是加载器自己的缺陷，报告里会有对应的一条。"
        };
    }

    /** 往崩溃页的类别里塞一节：1.20.1 的两种重载都试，都没有就抛（由调用方折成带码的拒绝）。 */
    private static void section(Object category, String line) {
        Method add = methodIfPresent(category.getClass(), "addCrashSection", String.class, String.class);
        if (add != null) {
            call(add, category, "Unimute", line);
            return;
        }
        call(
                method(category.getClass(), "addCrashSectionCallable", String.class, java.util.concurrent.Callable.class),
                category,
                "Unimute",
                (java.util.concurrent.Callable<String>) () -> line);
    }

    private static Class<?> load(ClassLoader loader, String binaryName) {
        try {
            return Class.forName(binaryName, false, loader);
        } catch (ClassNotFoundException absent) {
            throw new Unavailable("宿主加载器里没有 " + binaryName + "：" + absent);
        }
    }

    private static Method staticMethod(ClassLoader loader, String binaryName, String name) {
        return method(load(loader, binaryName), name);
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameterTypes) {
        Method found = methodIfPresent(owner, name, parameterTypes);
        if (found == null) {
            throw new Unavailable(owner.getName() + "#" + name + " 不存在（原版崩溃路径对不上）");
        }
        return found;
    }

    /**
     * 按签名找方法：用枚举而不是 {@code getMethod}，因为「这个方法不存在」在这里是**预期**的一种形态
     * （1.20.1 的崩溃页有两个重载，另一个在调用方接），不该当成异常往返一趟。
     */
    private static Method methodIfPresent(Class<?> owner, String name, Class<?>... parameterTypes) {
        for (Method candidate : owner.getMethods()) {
            if (candidate.getName().equals(name) && Arrays.equals(candidate.getParameterTypes(), parameterTypes)) {
                candidate.setAccessible(true);
                return candidate;
            }
        }
        return null;
    }

    private static Constructor<?> constructor(Class<?> owner, Class<?>... parameterTypes) {
        for (Constructor<?> candidate : owner.getConstructors()) {
            if (Arrays.equals(candidate.getParameterTypes(), parameterTypes)) {
                return candidate;
            }
        }
        throw new Unavailable(owner.getName() + " 的构造器签名对不上（原版崩溃报告要 Throwable + String）");
    }

    private static Object construct(Constructor<?> constructor, Object... arguments) {
        try {
            return constructor.newInstance(arguments);
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException broken) {
            throw new Unavailable("构造原版崩溃报告失败：" + broken);
        }
    }

    private static Object call(Method method, Object target, Object... arguments) {
        try {
            return method.invoke(target, arguments);
        } catch (IllegalAccessException | InvocationTargetException broken) {
            throw new Unavailable(method.getDeclaringClass().getName() + "#" + method.getName() + " 调用失败：" + broken);
        }
    }
}
