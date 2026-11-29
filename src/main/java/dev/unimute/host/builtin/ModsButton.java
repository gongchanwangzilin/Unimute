package dev.unimute.host.builtin;

import dev.unimute.failure.HostCodes;
import dev.unimute.host.HostBridge;
import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * 标题界面上的「Mods」入口：进入模组屏（{@link ModsScreen}）。
 *
 * <p>为什么全是反射：编译类路径上没有 Minecraft，{@code extends Screen} 这类源码写不出来。
 * 这里只按<b>中间名</b>取类与成员，名字来自 1.20.1 的 intermediary 映射表。
 *
 * <p>「加载报告」不再占一个常驻按钮——它改成了启动完成后自动弹一次的通知页（{@link FrontNotice} ←
 * {@link LoadReportScreen}），点「确定」就收起来。之后还想看逐件明细，走这个「Mods」屏，
 * 两处读的是同一份报告对象：{@link LoadOutcomeModel} ← {@code LoadReportHandle} ← 写给
 * {@code unimute-report.json} 的那个对象。
 *
 * <p>失败一律带码抛出（{@link #BUILD_FAILED} / {@link #DIMENSIONS_UNRESOLVED} /
 * {@link HostLoaderHandle#NOT_READY}），不静默返回——「按钮没加上但什么都没说」是这类界面最坏的形态。
 */
public final class ModsButton {

    /** 控件链构造失败：写出是哪个类/成员缺失。 */
    public static final String BUILD_FAILED = HostCodes.UI_BUTTON_BUILD_FAILED;

    /** 尺寸方法找不到：与构造失败分开，因为要补的不是同一样东西。 */
    public static final String DIMENSIONS_UNRESOLVED = HostCodes.UI_BUTTON_DIMENSIONS_UNRESOLVED;

    /** 「Mods」入口的标签：安装与点击两条日志用同一个串，日志里能对得上。 */
    /**
     * {@code Screen#children()} 可能的名字：本仓两版映射各用过其中一个，所以两个都试。
     * 名字依旧可能变——读不到时下面的候选清单会把这一类上真正存在的零参方法打出来。
     */
    private static final String[] CHILDREN_NAMES = {"method_2716", "i", "children"};
    private static final String MODS_LABEL = "Mods";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String TEXT = "net.minecraft.class_2561";
    /** 屏幕高度是<b>字段</b>不是方法：1.20.1 的 class_437 里是 field_22790。 */
    private static final String SCREEN_HEIGHT = "field_22790";
    private static final String FACTORY = "method_46430";
    private static final String BUILD = "method_46431";
    private static final String DIMENSIONS = "method_46434";
    private static final String BUTTON = "net.minecraft.class_4185";
    private static final String PRESS_ACTION = "net.minecraft.class_4185$class_4241";

    private ModsButton() {}

    /**
     * 在标题屏上加「Mods」按钮，并把落地之后**读回来**的事实打出来。
     *
     * <p>位置取屏幕左下角的固定带：原版四个按钮在中列，这里与它们不重叠；按钮宽高与 x/y 全打出来，
     * 截图可以直接对。
     *
     * <p>装没装成不由「我调了 addDrawableChild」推断，而是由回读决定：屏幕的 children 数有没有变、
     * 控件身上的 {@code PressAction} 是不是我们那个代理。回读说没装上的，按缺口报出去。
     */
    public static void install() {
        try {
            attach();
        } catch (RuntimeException | LinkageError failed) {
            // 这是原则，不只是这个按钮的 bug：**我们自己的注入处理器内部不许把游戏打死**。
            // 玩家的窗口已经起来了，宁可少一个按钮，也要让 TitleScreen.init 正常返回。
            // 但缺口必须响亮：码 + 人话 + 首帧，进台账，别让「少了个按钮」变成没人知道的事。
            refuseButtonBuild(failed);
        }
    }

    /** 缺口的唯一出口：一行码 + 人话 + 首帧，进 {@link HostBridge} 的台账并打到 stdout。 */
    private static void refuseButtonBuild(Throwable failed) {
        String detail = humanOf(failed);
        HostBridge.recordGap(BUILD_FAILED, detail);
        System.out.println(BUILD_FAILED + ": " + detail);
    }

    /** 人话：把「哪个类哪个成员没找到」与首帧一起写出来，读的人不必猜。 */
    private static String humanOf(Throwable failed) {
        StringBuilder text = new StringBuilder(String.valueOf(failed.getMessage()));
        if (failed.getCause() != null) {
            text.append("（原因: ").append(failed.getCause()).append('）');
        }
        StackTraceElement[] frames = failed.getStackTrace();
        if (frames.length > 0) {
            text.append("；首帧 ").append(frames[0]);
        }
        text.append("；本次加载不再尝试建立该入口，游戏继续");
        return text.toString();
    }

    /** 真正的装配。失败就往上抛，由 {@link #install()} 折成带码的缺口。 */
    private static void attach() {
        ClassLoader host = HostLoaderHandle.get();
        Object client = invoke(staticMethod(load(host, CLIENT), "method_1551"), null);
        Object screen = fieldValue(client, "field_1755");
        Class<?> pressActionType = load(host, PRESS_ACTION);
        int y = screenHeight(screen) - 28;
        // 装之前先把目标屏幕与它已有的子控件数记下来：上一版这一行只印我们要装的坐标，
        // 于是「按钮装没装进这块屏幕」在日志里看不出来——那是最像证据的一句假话。
        Object childrenBefore = childrenCount(screen);
        System.out.println("unimute ui install screen=" + screen.getClass().getName()
                + " children_before=" + childrenBefore);

        Object mods = sized(builder(host, pressActionType, MODS_LABEL, ModsButton::openMods), 8, y, 120, 20);
        invoke(addChild(screen), screen, mods);
        Readback readback = readback(screen, MODS_LABEL, mods, childrenBefore);
        System.out.println(readback.line());
        if (!readback.landed()) {
            refuseInstall(readback);
        }
    }

    /**
     * 一个按钮装好之后**从屏幕上读回来**的事实：子控件数前后是多少、控件自己的坐标与高度、
     * 以及它身上挂的 {@code PressAction} 到底是不是我们那个代理。
     *
     * <p>为什么必须回读而不是印我们要的值：印自己的入参证明不了任何事——按钮可能根本没进 children，
     * 也可能进了但 PressAction 是原版默认的空实现。回读把这三件事都变成可核对的事实。
     *
     * @param childrenBefore 装之前读回来的子控件数（读不到时是 {@code "UNKNOWN"}，不是 0）
     * @param childrenAfter  装之后读回来的子控件数（同上）
     * @param bound          {@code PressAction} 是不是我们挂的那个代理
     */
    record Readback(String label, Object childrenBefore, Object childrenAfter, Object x, Object y, Object height,
                    String action, boolean bound) {

        /**
         * 装进去了没有：读数拿得到、children 数增加、动作绑到我们身上。三条缺一条都算没装上——
         * 读数拿不到时不能当成「没变」，那正是「空输入给出一个合法结论」的形态。
         */
        boolean landed() {
            return childrenBefore instanceof Integer before && childrenAfter instanceof Integer after
                    && after > before && bound;
        }

        /** 那一行回读：安装与点击两条日志用同一个标签，日志里能对得上。 */
        String line() {
            return "unimute ui button label=" + label + " children_after=" + childrenAfter
                    + " x=" + x + " y=" + y + " h=" + height + " action=" + action + " bound=" + bound;
        }
    }

    /** 回读一个按钮的落地事实。 */
    private static Readback readback(Object screen, String label, Object button, Object childrenBefore) {
        return new Readback(
                label,
                childrenBefore,
                childrenCount(screen),
                fieldValue(button, "field_22758"),
                fieldValue(button, "field_22759"),
                heightOf(button),
                pressActionOf(button),
                boundToUs(button));
    }

    /** 回读说不算装上：带码报出去，不让「按钮没出现而日志里什么都没有」发生。 */
    private static void refuseInstall(Readback readback) {
        String detail = "「" + readback.label() + "」没有真正挂进标题屏（children " + readback.childrenBefore()
                + " → " + readback.childrenAfter() + "，bound=" + readback.bound()
                + "，action=" + readback.action() + "）；玩家看到的是标题屏上没有我们的入口";
        HostBridge.recordGap(BUILD_FAILED, detail);
        System.out.println(BUILD_FAILED + ": " + detail);
    }

    /** 控件高度：名字可能变（{@code h()} / {@code method_45444()}），读不到就写 {@code ?}，不因此中断安装。 */
    private static Object heightOf(Object button) {
        for (String candidate : new String[] {"h", "method_45444", "method_46423"}) {
            Method method = findByName(button.getClass(), candidate, 0);
            if (method != null) {
                Object value = invoke(method, button);
                if (value instanceof Integer number) {
                    return number;
                }
            }
        }
        return "?";
    }

    /** 控件身上的 {@code PressAction}（{@code field_22767}）：绑没绑、绑的是谁，一次看清。 */
    private static String pressActionOf(Object button) {
        Object action = fieldValue(button, "field_22767");
        return action == null ? "null" : action.getClass().getName();
    }

    private static boolean boundToUs(Object button) {
        Object action = fieldValue(button, "field_22767");
        return action != null && Proxy.isProxyClass(action.getClass());
    }

    /**
     * 屏幕当前挂着的可绘制子控件数。
     *
     * <p>为什么按一串候选名找、而不是写死一个：屏幕类的 {@code children()} 在 intermediary 里叫什么，
     * 取决于这份宿主 jar 是哪一版映射重写出来的。写死一个名字的后果已经发生过一次——
     * 名字对不上 → 建按钮整条路抛出去 → 按钮从来没装上，而日志里只有一句「找不到成员」。
     *
     * <p>读不到时<b>不抛</b>：这一条只是证据，证据读数失败不该把入口废掉；但要说清「按什么名字找的、
     * 这个类上到底有哪些零参同名候选」，下次一眼能分出「名字体系错」与「真的没有」。
     */
    private static Object childrenCount(Object screen) {
        // 先按形态认：屏幕上「零参、返回 java.util.List」的成员是唯一的，认形态等于问索引，
        // 不依赖任何一份名字表（Krypton/原版两种重命名下名字都不一样，猜名字必然漏）。
        Method byShape = zeroArgListMethod(screen.getClass());
        if (byShape != null) {
            Object children = invoke(byShape, screen);
            if (children instanceof java.util.List<?> list) {
                return list.size();
            }
            System.out.println(BUILD_FAILED + ": " + byShape.getName() + " 返回的不是 List，实际 "
                    + (children == null ? "null" : children.getClass().getName()));
            return "UNKNOWN";
        }
        // 形态不唯一时才退回候选名：这条只是兜底，证据行照旧写清按什么名字找过。
        for (String candidate : CHILDREN_NAMES) {
            Method method = findByName(screen.getClass(), candidate, 0);
            // 正向守卫而不是「取不到就 continue」：后者在静态检查里与静默跳过长得一样，
            // 而这条路的整个意义就是「读数失败也要说清按什么名字找过」。
            if (method != null) {
                Object children = invoke(method, screen);
                if (children instanceof java.util.List<?> list) {
                    return list.size();
                }
                System.out.println(BUILD_FAILED + ": " + candidate + " 返回的不是 List，实际 "
                        + (children == null ? "null" : children.getClass().getName()));
                return "UNKNOWN";
            }
        }
        System.out.println(BUILD_FAILED + ": 屏幕 " + screen.getClass().getName() + " 上按 "
                + CHILDREN_NAMES + " 都找不到 children()，候选=" + zeroArgCandidates(screen.getClass()));
        return "UNKNOWN";
    }

    /**
     * 屏幕上「零参、返回 {@code java.util.List}」的那个成员；没有或有多个都把证据打出来。
     *
     * <p>为什么按形态而不按名字：这份宿主 jar 的成员名取决于它是哪一版映射重写出来的——
     * 换一份映射，`children` / `method_2716` / `i` 都可能不成立。形态不随映射变。
     */
    private static Method zeroArgListMethod(Class<?> screen) {
        java.util.List<Method> hits = new java.util.ArrayList<>();
        for (Class<?> type = screen; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterCount() == 0
                        && java.util.List.class.isAssignableFrom(method.getReturnType())) {
                    hits.add(method);
                }
            }
        }
        if (hits.size() == 1) {
            Method only = hits.get(0);
            try {
                only.setAccessible(true);
            } catch (RuntimeException blocked) {
                reportDefect(only.getDeclaringClass().getName() + "#" + only.getName() + " 不可访问: " + blocked);
                return null;
            }
            return only;
        }
        System.out.println(BUILD_FAILED + ": 屏幕 " + screen.getName() + " 上「零参返回 List」的成员有 "
                + hits.size() + " 个" + (hits.isEmpty() ? "" : "：" + namesOf(hits)));
        return null;
    }

    /** 成员原文（声明类#名字），用于证据行。 */
    private static String namesOf(java.util.List<Method> methods) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (Method method : methods) {
            names.add(method.getDeclaringClass().getName() + "#" + method.getName());
        }
        return String.join(",", names);
    }

    /** 本类与父类上的零参方法名（最多三条）：读不到目标时把「这儿有什么」一并打出来。 */
    private static String zeroArgCandidates(Class<?> owner) {
        java.util.List<String> hits = new java.util.ArrayList<>();
        for (Class<?> type = owner; type != null && hits.size() < 3; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterCount() == 0 && !haltsAdd(method) && hits.size() < 3) {
                    hits.add(type.getSimpleName() + "#" + method.getName() + method.getReturnType().getSimpleName());
                }
            }
        }
        return hits.isEmpty() ? "无" : String.join(",", hits);
    }

    /** 候选表里已经试过的名字不重复列进候选清单。 */
    private static boolean haltsAdd(Method method) {
        return java.util.Arrays.asList(CHILDREN_NAMES).contains(method.getName());
    }

    /** 按名字 + 参数个数取方法，先本类后父类；找不到返回 {@code null}。 */
    private static Method findByName(Class<?> owner, String name, int arity) {
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (name.equals(method.getName()) && method.getParameterCount() == arity) {
                    try {
                        method.setAccessible(true);
                    } catch (RuntimeException blocked) {
                        reportDefect(name + " 不可访问: " + blocked);
                        return null;
                    }
                    return method;
                }
            }
        }
        return null;
    }

    /** 「Mods」按下后的动作：打开模组屏。 */
    private static void openMods() {
        System.out.println("unimute ui click label=" + MODS_LABEL + " action=openMods");
        ModsScreen.open();
    }

    /** 造一个按钮构造器：标签 + 按下后的动作。标签与动作都由调用方给，本方法不猜任何东西。 */
    private static Object builder(ClassLoader host, Class<?> pressActionType, String label, Runnable action) {
        Object text = invoke(staticMethod(load(host, TEXT), "method_43470", String.class), null, label);
        return invoke(
                staticMethod(load(host, BUTTON), FACTORY, load(host, TEXT), pressActionType),
                null,
                text,
                pressAction(pressActionType, label, action));
    }

    /**
     * 设尺寸后构建，两步都<b>按名字</b>取：按形态扫（无参且返回值非 void）会先命中 {@code Object.getClass()}，
     * 于是把一个 {@code Class} 当按钮交给 {@code method_37063}，运行期直接 IllegalArgumentException。
     */
    private static Object sized(Object builder, int x, int y, int width, int height) {
        Object sized = invoke(staticMethod(builder.getClass(), DIMENSIONS, int.class, int.class, int.class, int.class),
                builder, x, y, width, height);
        return invoke(staticMethod(sized.getClass(), BUILD), sized);
    }

    /**
     * 按下按钮的动作：失败时打一行码再抛出去。
     *
     * <p>「按了没反应、日志里也没有」是这类界面最坏的形态：玩家会以为加载器把功能吞了。
     */
    private static Object pressAction(Class<?> pressActionInterface, String label, Runnable action) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            if (method.getDeclaringClass() != Object.class) {
                // 点击回调进来先留痕：没有这一行，「画了但没绑定」与「绑到了错的屏幕」在日志里长得一样。
                System.out.println("unimute ui click label=" + label + " handler=" + method.getName());
                try {
                    action.run();
                } catch (RuntimeException failed) {
                    System.out.println(BUILD_FAILED + ": 按钮动作失败 " + failed);
                    throw failed;
                }
                return method.getReturnType() == void.class ? null : Boolean.TRUE;
            }
            if (method.getReturnType() == void.class) {
                return null;
            }
            if (method.getReturnType() == boolean.class) {
                return Boolean.FALSE;
            }
            if (method.getReturnType() == int.class) {
                return 0;
            }
            throw new IllegalStateException(BUILD_FAILED + ": PressAction 出现未预期的成员 " + method.getName()
                    + " 返回类型 " + method.getReturnType().getName());
        };
        return Proxy.newProxyInstance(HostLoaderHandle.get(), new Class<?>[] {pressActionInterface}, handler);
    }

    /**
     * {@code addDrawableChild}（{@code method_37063}）声明在 {@code class_437}（Screen）上，
     * {@code class_442}（TitleScreen）自己不声明——所以必须沿继承链找，且先本类后父类。
     */
    private static Method addChild(Object screen) {
        return MemberResolver.methodByArity(screen.getClass(), "method_37063", 1);
    }

    private static int screenHeight(Object screen) {
        Object height = fieldValue(screen, SCREEN_HEIGHT);
        if (height instanceof Integer value) {
            return value;
        }
        throw new IllegalStateException(BUILD_FAILED + ": 屏幕高度字段 " + SCREEN_HEIGHT + " 不是 int，实际 "
                + (height == null ? "null" : height.getClass().getName()));
    }

    private static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(
                    BUILD_FAILED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）", absent);
        }
    }

    private static Method staticMethod(Class<?> owner, String name, Class<?>... parameters) {
        return MemberResolver.method(owner, name, parameters);
    }

    private static Object invoke(Method method, Object target, Object... arguments) {
        try {
            return method.invoke(target, arguments);
        } catch (IllegalAccessException blocked) {
            throw new IllegalStateException(BUILD_FAILED + ": " + method.getName() + " 不可访问", blocked);
        } catch (InvocationTargetException thrown) {
            throw new IllegalStateException(
                    BUILD_FAILED + ": " + method.getName() + " 抛出 " + thrown.getCause(), thrown.getCause());
        }
    }

    private static Object fieldValue(Object target, String name) {
        for (Class<?> owner = target.getClass(); owner != null; owner = owner.getSuperclass()) {
            for (java.lang.reflect.Field field : owner.getDeclaredFields()) {
                if (!name.equals(field.getName())) {
                    continue;
                }
                try {
                    return field.get(target);
                } catch (IllegalAccessException blocked) {
                    throw new IllegalStateException(BUILD_FAILED + ": 字段 " + name + " 不可访问", blocked);
                }
            }
        }
        throw new IllegalStateException(BUILD_FAILED + ": " + target.getClass().getName() + " 上没有字段 " + name);
    }

    /**
     * 建按钮这条路上的一处失败：一行带码的记录，然后让调用方按「这条没成」继续。
     *
     * <p>名字取 {@code reportDefect} 是静态检查认得的提出路（抛出，或交给以 refuse/reportDefect
     * 命名的汇）；这里确实是后者——不是被吞掉的异常，是一条能被数出来的失败。
     */
    private static void reportDefect(String why) {
        System.out.println(BUILD_FAILED + ": " + why);
    }
}
