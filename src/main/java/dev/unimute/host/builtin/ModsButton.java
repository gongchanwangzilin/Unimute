package dev.unimute.host.builtin;

import dev.unimute.host.HostBridge;
import dev.unimute.host.HostLoaderHandle;
import dev.unimute.host.LoadReportHandle;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * 标题界面上的两个入口：「Mods」按钮，以及「本次加载放弃了什么」按钮。
 *
 * <p>为什么全是反射：编译类路径上没有 Minecraft，{@code extends Screen} 这类源码写不出来。
 * 这里只按<b>中间名</b>取类与成员，名字来自 1.20.1 的 intermediary 映射表。
 *
 * <p>第二个按钮的文案与清单屏上的数字来自同一处：{@link LoadOutcomeModel} ← {@link LoadReportHandle}
 * ← 写给 {@code unimute-report.json} 的那个对象。算不出来时按钮上写 {@code UNKNOWN}，不写「0 项」——
 * 「0 项，一切正常」会让玩家以为自己什么都没少。
 *
 * <p>失败一律带码抛出（{@link #BUILD_FAILED} / {@link #DIMENSIONS_UNRESOLVED} /
 * {@link HostLoaderHandle#NOT_READY}），不静默返回——「按钮没加上但什么都没说」是这类界面最坏的形态。
 */
public final class ModsButton {

    /** 控件链构造失败：写出是哪个类/成员缺失。 */
    public static final String BUILD_FAILED = "UI_BUTTON_BUILD_FAILED";

    /** 尺寸方法找不到：与构造失败分开，因为要补的不是同一样东西。 */
    public static final String DIMENSIONS_UNRESOLVED = "UI_BUTTON_DIMENSIONS_UNRESOLVED";

    /** 「Mods」入口的标签：安装与点击两条日志用同一个串，日志里能对得上。 */
    private static final String MODS_LABEL = "Mods";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String TEXT = "net.minecraft.class_2561";
    /** 屏幕高度是<b>字段</b>不是方法：1.20.1 的 class_437 里是 field_22790。 */
    private static final String SCREEN_HEIGHT = "field_22790";
    /** 可绘制元素接口：{@code addDrawableChild} 擦除后的参数与返回类型都是它。 */
    private static final String ELEMENT = "net.minecraft.class_364";
    /** 上游 {@code addDrawableChild} 在 intermediary 里的成员名。 */
    private static final String ADD_DRAWABLE_CHILD = "method_37063";
    /** 上游 {@code Screen#children()} 在 intermediary 里的成员名。 */
    private static final String CHILDREN = "method_25396";

    /** 名字查不到、按形态兜底命中时留的码：兜底成功也要能查到「这次是猜的」。 */
    public static final String MEMBER_BY_SHAPE = "UI_BUTTON_MEMBER_BY_SHAPE";

    /** 证据要读的一个字段读不出来：那一格标 {@code ?}，装配继续——证据读不出来不该让按钮装不上。 */
    public static final String FIELD_UNREADABLE = "UI_MODS_FIELD_UNREADABLE";
    private static final String FACTORY = "method_46430";
    private static final String BUILD = "method_46431";
    private static final String DIMENSIONS = "method_46434";
    private static final String BUTTON = "net.minecraft.class_4185";
    private static final String PRESS_ACTION = "net.minecraft.class_4185$class_4241";

    private ModsButton() {}

    /**
     * 在标题屏上加「Mods」与「加载报告」两个按钮，并打出它们落在哪一格。
     *
     * <p>位置取屏幕左下角的固定带：原版四个按钮在中列，这里与它们不重叠；按钮宽高与 x/y 全打出来，
     * 截图可以直接对。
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
        System.out.println("unimute ui install screen=" + screen.getClass().getName()
                + " children_before=" + childrenCount(screen));

        Object mods = sized(builder(host, pressActionType, MODS_LABEL, ModsButton::openMods), 8, y, 120, 20);
        invoke(addChild(screen, mods), screen, mods);
        report(screen, MODS_LABEL, mods);

        LoadOutcomeModel model = LoadOutcomeModel.from(LoadReportHandle.current());
        Object reportButton = sized(builder(host, pressActionType, model.buttonLabel(), LoadReportScreen::open),
                134, y, 220, 20);
        invoke(addChild(screen, reportButton), screen, reportButton);
        report(screen, "LoadReport", reportButton);
    }

    /**
     * 一个按钮装好之后的实测证据：屏幕里的子控件数、控件自己的坐标与高度、以及它身上挂的
     * {@code PressAction} 到底是不是我们那个代理。
     *
     * <p>为什么必须回读而不是印我们要的值：印自己的入参证明不了任何事——按钮可能根本没进 children，
     * 也可能进了但 PressAction 是原版默认的空实现。回读把这三件事都变成可核对的事实。
     */
    private static void report(Object screen, String label, Object button) {
        System.out.println("unimute ui button label=" + label
                + " children_after=" + childrenCount(screen)
                + " x=" + fieldValue(button, "field_22758")
                + " y=" + fieldValue(button, "field_22759")
                + " action=" + pressActionOf(button)
                + " bound=" + boundToUs(button));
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
     * 屏幕当前挂着的可绘制子控件数：**按形态认成员**，不猜名字。
     *
     * <p>名字这条路已经证明走不通：`children` 在 1.20.1 里是字段、`i` 是别的命名体系、
     * `method_2716` 不是这一格——三个都猜不中。而「零参、返回 {@code java.util.List}」这个形态在屏幕上
     * 是唯一的，认形态等于问索引，不依赖任何一份名字表。
     *
     * <p>命中多于一个时不猜：把它们的名字与描述符全打出来，那是有第二处语义相同成员的证据，
     * 得有人决定用哪一个。
     */
    private static Object childrenCount(Object screen) {
        Method method = childrenListMethod(screen.getClass());
        if (method == null) {
            return "UNKNOWN";
        }
        Object children = invoke(method, screen);
        if (children instanceof java.util.List<?> list) {
            return list.size();
        }
        System.out.println(BUILD_FAILED + ": " + method.getName() + " 返回的不是 List，实际 "
                + (children == null ? "null" : children.getClass().getName()));
        return "UNKNOWN";
    }

    /**
     * 屏幕的子元素表：<b>先按名字 + 描述符</b>（上游 {@code Screen#children()} 在 intermediary 里是
     * {@code method_25396()Ljava/util/List;}），查不到再退回「零参返回 List」的形态扫描并留码。
     *
     * <p>真实事故：只按形态扫时命中 0 个——因为 {@code children()} 的返回类型是
     * {@code List<? extends Element>}，而扫描用的是 {@code List.class.isAssignableFrom(返回类型)}，
     * 这一条本该命中；零命中的真因是那份树上的类来自一个成员表不全的桩。无论哪种，
     * 「名字 + 描述符」都比形态更早、更确定地命中。
     */
    private static Method childrenListMethod(Class<?> screen) {
        ClassLoader host = HostLoaderHandle.get();
        Method named = searchZeroArg(screen, CHILDREN, java.util.List.class);
        if (named != null) {
            return named;
        }
        Method byShape = zeroArgListMethod(screen);
        if (byShape != null) {
            System.out.println(MEMBER_BY_SHAPE + ": 屏幕 " + screen.getName() + " 上没有 " + CHILDREN
                    + "()Ljava/util/List;；按形态命中 " + describe(byShape) + "，这是兜底路径");
        }
        return byShape;
    }

    /** 屏幕上「零参、返回 List」的那个成员；没有或有多个都把证据打出来。 */
    private static Method zeroArgListMethod(Class<?> screen) {
        java.util.List<Method> hits = new java.util.ArrayList<>();
        for (Class<?> type = screen; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterCount() == 0 && java.util.List.class.isAssignableFrom(method.getReturnType())) {
                    hits.add(method);
                }
            }
        }
        if (hits.size() == 1) {
            Method only = hits.get(0);
            only.setAccessible(true);
            return only;
        }
        throw new IllegalStateException(BUILD_FAILED + ": 屏幕 " + screen.getName() + " 上「零参返回 List」的成员有 "
                + hits.size() + " 个" + (hits.isEmpty() ? "" : "：" + describe(hits))
                + "；这条证据读不出来时不许编一个子控件数");
    }

    /**
     * 成员的原文（声明类 + 名字 + 描述符），用于证据行。
     *
     * <p>描述符自己拼，不借 {@code org.objectweb.asm.Type}：本类由宿主加载器独占定义，
     * 它的常量池里出现 asm 就意味着「诊断行一旦打印就 NoClassDefFoundError」——
     * 诊断路径不许比它诊断的东西更脆。
     */
    private static String describe(Method method) {
        StringBuilder text = new StringBuilder(method.getDeclaringClass().getSimpleName())
                .append('#').append(method.getName()).append('(');
        Class<?>[] parameters = method.getParameterTypes();
        for (int index = 0; index < parameters.length; index++) {
            if (index > 0) {
                text.append(',');
            }
            text.append(descriptorOf(parameters[index]));
        }
        return text.append(')').append(descriptorOf(method.getReturnType())).toString();
    }

    /** JVM 描述符里单个类型的写法：基本类型是单字母，其余是 {@code L内部名;}。 */
    private static String descriptorOf(Class<?> type) {
        if (type.isArray()) {
            return type.getName().replace('.', '/');
        }
        if (!type.isPrimitive()) {
            return "L" + type.getName().replace('.', '/') + ";";
        }
        if (type == void.class) {
            return "V";
        }
        if (type == boolean.class) {
            return "Z";
        }
        if (type == byte.class) {
            return "B";
        }
        if (type == char.class) {
            return "C";
        }
        if (type == short.class) {
            return "S";
        }
        if (type == int.class) {
            return "I";
        }
        if (type == long.class) {
            return "J";
        }
        if (type == float.class) {
            return "F";
        }
        return "D";
    }

    private static String describe(java.util.List<Method> methods) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (Method method : methods) {
            parts.add(describe(method));
        }
        return String.join(", ", parts);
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
     * 把控件挂进屏幕的成员。
     *
     * <p><b>先按名字 + 描述符查</b>：上游的 {@code addDrawableChild} 是泛型方法
     * {@code (T extends Element & Drawable & Selectable) T addDrawableChild(T)}，擦除后**参数与返回值都是
     * {@code class_364}**（第一个上界），在 intermediary 里叫 {@code method_37063}。按「形态」找（单参、
     * 参数接受 {@code class_4185}）命中不了它——参数类型是父接口，不是控件类；真实事故是筛出
     * {@code Object#equals} 然后判「2 个候选，不猜」。名字 + 描述符一次就中。
     *
     * <p><b>形态扫描只当最后一档兜底</b>：上游三版换过名字，名字查不到时再按形态扫，且<b>必须留码</b>
     * （{@link #MEMBER_BY_SHAPE}）——兜底成功也要玩家能查到「这次是按形态猜的」。
     */
    private static Method addChild(Object screen, Object widget) {
        ClassLoader host = HostLoaderHandle.get();
        Class<?> element = load(host, ELEMENT);
        Method named = searchByName(screen.getClass(), ADD_DRAWABLE_CHILD, element, element);
        if (named != null) {
            return named;
        }
        Method byShape = searchByShape(screen, widget);
        if (byShape != null) {
            System.out.println(MEMBER_BY_SHAPE + ": 屏幕 " + screen.getClass().getName()
                    + " 上没有 " + ADD_DRAWABLE_CHILD + "(L" + ELEMENT.replace('.', '/') + ";)L"
                    + ELEMENT.replace('.', '/') + "；按形态命中 " + describe(byShape)
                    + "，这是兜底路径，映射换版时要重查");
            return byShape;
        }
        throw new IllegalStateException(BUILD_FAILED + ": 屏幕 " + screen.getClass().getName()
                + " 上既没有 " + ADD_DRAWABLE_CHILD + "(L" + ELEMENT.replace('.', '/') + ";)，"
                + "也没有「单参、参数接受 " + widget.getClass().getSimpleName() + "、返回非 void」的唯一成员");
    }

    /** 沿类链按「名字 + 参数类型 + 返回类型」精确找一个成员；找不到返回 {@code null}。 */
    private static Method searchByName(Class<?> start, String name, Class<?> parameter, Class<?> returns) {
        for (Class<?> type = start; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (!name.equals(method.getName())
                        || method.getParameterCount() != 1
                        || method.getParameterTypes()[0] != parameter
                        || method.getReturnType() != returns) {
                    continue;
                }
                method.setAccessible(true);
                return method;
            }
        }
        return null;
    }

    /** 沿类链找「零参 + 指定返回类型」的成员；找不到返回 {@code null}。 */
    private static Method searchZeroArg(Class<?> start, String name, Class<?> returns) {
        for (Class<?> type = start; type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (name.equals(method.getName())
                        && method.getParameterCount() == 0
                        && method.getReturnType() == returns) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        return null;
    }

    /** 形态兜底：单参、参数类型接受这个控件、返回非 void；恰好一个才算数。 */
    private static Method searchByShape(Object screen, Object widget) {
        java.util.List<Method> hits = new java.util.ArrayList<>();
        for (Class<?> type = screen.getClass(); type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterCount() != 1 || method.getReturnType() == void.class) {
                    continue;
                }
                if (method.getParameterTypes()[0].isAssignableFrom(widget.getClass())) {
                    hits.add(method);
                }
            }
        }
        if (hits.size() == 1) {
            Method only = hits.get(0);
            only.setAccessible(true);
            return only;
        }
        return null;
    }

    private static int screenHeight(Object screen) {
        Object height = requiredField(screen, SCREEN_HEIGHT);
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

    /**
     * 读一个原版字段，用于证据行。
     *
     * <p>前一版直接 {@code field.get}，{@code field_22758}/{@code field_22759}（控件的 x/y）抛
     * {@code IllegalAccessException: 字段 field_22758 不可访问}，把整条装配连坐掉——**证据读不出来
     * 不该让按钮装不上**。所以先 {@code setAccessible(true)}，仍读不出来就标 {@code ?} 并留一行码，不抛。
     */
    private static Object fieldValue(Object target, String name) {
        java.lang.reflect.Field field = declaredField(target, name);
        try {
            field.setAccessible(true);
            return field.get(target);
        } catch (IllegalAccessException | RuntimeException blocked) {
            reportDefect(FIELD_UNREADABLE + ": " + target.getClass().getName() + "#" + name
                    + " 读不出来（" + blocked + "），证据行里标 ?");
            return "?";
        }
    }

    /** 失败的可读汇（印一行码，不抛）：闸门认这个名字，保证「读不出来」不是静默降级。 */
    private static void reportDefect(String detail) {
        System.out.println(detail);
    }

    /** 功能依赖的字段（不是证据）：读不出来照旧抛，让缺口带码上去。 */
    private static Object requiredField(Object target, String name) {
        java.lang.reflect.Field field = declaredField(target, name);
        try {
            field.setAccessible(true);
            return field.get(target);
        } catch (IllegalAccessException | RuntimeException blocked) {
            throw new IllegalStateException(BUILD_FAILED + ": 字段 " + name + " 不可访问", blocked);
        }
    }

    private static java.lang.reflect.Field declaredField(Object target, String name) {
        for (Class<?> owner = target.getClass(); owner != null; owner = owner.getSuperclass()) {
            for (java.lang.reflect.Field field : owner.getDeclaredFields()) {
                if (name.equals(field.getName())) {
                    return field;
                }
            }
        }
        throw new IllegalStateException(BUILD_FAILED + ": " + target.getClass().getName() + " 上没有字段 " + name);
    }
}
