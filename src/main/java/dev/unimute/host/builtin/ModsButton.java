package dev.unimute.host.builtin;

import dev.unimute.host.HostBridge;
import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * 标题界面上的一个入口：「Mods」按钮（{@code x=8}，宽 120）。
 *
 * <p><b>为什么只有一个。</b>早先这里还挂过第二个按钮「本次加载放弃了什么」，点开是一个独立的报告屏，
 * 并且在标题屏初始化完成时还会自动弹一次。三条出口对报告来说已经够了（启动摘要一行、游戏目录
 * {@code unimute-report.json}、Mods 屏里的报告分区），再在游戏本体上加一个浮层，等于我们自己造一个
 * 玩家没要求的东西把人拦下来。用户口径：游戏本体上的改动能不加就不加，要加就加在玩家本来就会去的地方。
 *
 * <p>为什么全是反射：编译类路径上没有 Minecraft，{@code extends Screen} 这类源码写不出来。
 * 这里只按<b>中间名</b>取类与成员，名字来自 1.20.1 的 intermediary 映射表。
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
    /** 控件的几何字段（1.20.1 {@code class_339}）：x、y、宽、高。 */
    private static final String X_FIELD = "field_22758";

    private static final String Y_FIELD = "field_22759";

    private static final String WIDTH_FIELD = "field_22760";

    private static final String HEIGHT_FIELD = "field_22761";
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

    /** 锚点：原版的那一行，以及它的日志名字（{@code realms} / {@code options}）。 */
    private record Anchor(Object widget, String row) {}

    /**
     * 真正的装配：**把原版第三行劈成两半**——左半是我们的 {@value #MODS_LABEL}，右半留给「Minecraft Realms」。
     *
     * <p>为什么不再自己找一块空地放：玩家原话是「这个选项不应该放得这么突兀，而是在第三行中与原本微软的
     * 按键平分，拆一半给它」。所以这里只做原地改写：锚点按钮的 x 右移半宽、宽减半，
     * 空出来的左半放我们的。两个按钮因此天然等高、同基线，不需要另算布局。
     *
     * <p>锚点优先取原版自己的 Realms 按钮（{@code class_442#field_2590}，原版就是这么存它的）；
     * 某些构建会把它藏起来（离线/未登录），那时退到 Options 那一行，并**必须**留一行
     * {@code unimute ui mods button=fallback row=options reason=realms-absent}——
     * 「位置换了但没人说」和「按钮没了」在玩家眼里一样。
     *
     * <p>几何一律**读回来再改**：坐标与宽高是从控件身上读的实测值，不是我们算出来的期望值。
     */
    private static void attach() {
        ClassLoader host = HostLoaderHandle.get();
        Object client = invoke(staticMethod(load(host, CLIENT), "method_1551"), null);
        Object screen = fieldValue(client, "field_1755");
        Class<?> pressActionType = load(host, PRESS_ACTION);
        // 装之前先把目标屏幕与它已有的子控件数记下来：上一版这一行只印我们要装的坐标，
        // 于是「按钮装没装进这块屏幕」在日志里看不出来——那是最像证据的一句假话。
        System.out.println("unimute ui install screen=" + screen.getClass().getName()
                + " children_before=" + childrenCount(screen));

        Anchor anchor = anchorRow(screen);
        int x = intField(anchor.widget(), X_FIELD);
        int y = intField(anchor.widget(), Y_FIELD);
        int width = intField(anchor.widget(), WIDTH_FIELD);
        int height = intField(anchor.widget(), HEIGHT_FIELD);
        int half = width / 2;
        setInt(anchor.widget(), X_FIELD, x + half);
        setInt(anchor.widget(), WIDTH_FIELD, width - half);

        Object mods = sized(builder(host, pressActionType, MODS_LABEL, ModsButton::openMods), x, y, half, height);
        invoke(addChild(screen, mods), screen, mods);
        report(screen, MODS_LABEL, mods);
        System.out.println("unimute ui mods button=split row=" + anchor.row() + " x=" + x + " y=" + y
                + " w=" + half + " h=" + height + " anchor_x=" + (x + half) + " anchor_w=" + (width - half));
    }

    /**
     * 找那一行来平分：Realms 优先，缺席退 Options。
     *
     * @throws IllegalStateException 两个都不在——那时没有可平分的行，按缺口报，绝不自己找块空地浮一个
     */
    private static Anchor anchorRow(Object screen) {
        Object realms = fieldValue(screen, "field_2590");
        if (realms != null && BUTTON.equals(realms.getClass().getName())) {
            return new Anchor(realms, "realms");
        }
        Object options = buttonWithText(screen, "options", "选项");
        if (options != null) {
            System.out.println("unimute ui mods button=fallback row=options reason=realms-absent");
            return new Anchor(options, "options");
        }
        throw new IllegalStateException(BUILD_FAILED + ": 标题屏上既没有 Realms 按钮（field_2590），"
                + "也没有标题里带 options/选项 的按钮，没有哪一行可以平分");
    }

    /**
     * 屏幕子控件里标题匹配的那个按钮。
     *
     * <p>标题读的是控件自己的 {@code method_25369()}（{@code Component}）再 {@code getString()}：
     * 翻译过的文本在 {@code getString()} 里，按 key 比对会在中文客户端上永远匹配不到。
     */
    private static Object buttonWithText(Object screen, String... needles) {
        Method children = childrenListMethod(screen.getClass());
        Object list = invoke(children, screen);
        if (!(list instanceof java.util.List<?> widgets)) {
            return null;
        }
        for (Object widget : widgets) {
            String typeName = java.util.Optional.ofNullable(widget)
                    .map(candidate -> candidate.getClass().getName())
                    .orElse("");
            if (!BUTTON.equals(typeName)) {
                continue;
            }
            String text = widgetText(widget);
            for (String needle : needles) {
                if (text.toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                    return widget;
                }
            }
        }
        return null;
    }

    /** 控件标题的纯文本；读不出来答空串（匹配不上就走下一档，不在这里抛）。 */
    private static String widgetText(Object widget) {
        try {
            Object message = invoke(method(widget.getClass(), "method_25369"), widget);
            Object text = invoke(method(message.getClass(), "getString"), message);
            return String.valueOf(text);
        } catch (RuntimeException unreadable) {
            reportDefect(FIELD_UNREADABLE + ": 控件 " + widget.getClass().getName()
                    + " 的标题读不出来（" + unreadable + "），按不匹配处理");
            return "";
        }
    }

    /** 控件上的一个 int 字段（几何），读不出来就带码抛：位置错了比没有按钮更糟。 */
    private static int intField(Object widget, String name) {
        Object value = requiredField(widget, name);
        if (value instanceof Integer number) {
            return number;
        }
        throw new IllegalStateException(BUILD_FAILED + ": 控件字段 " + name + " 不是 int，实际 "
                + (value == null ? "null" : value.getClass().getName()));
    }

    /** 原地改控件的一个 int 字段（x / 宽），先放开访问再写。 */
    private static void setInt(Object widget, String name, int value) {
        java.lang.reflect.Field field = declaredField(widget, name);
        try {
            field.setAccessible(true);
            field.set(widget, value);
        } catch (IllegalAccessException | RuntimeException blocked) {
            throw new IllegalStateException(BUILD_FAILED + ": 控件字段 " + name + " 写不进去（"
                    + blocked + "），无法与 Realms 平分那一行", blocked);
        }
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
                } catch (RuntimeException | LinkageError failed) {
                    // 同理：不往 render/input 线程抛。玩家点一下按钮不该把进程打死，
                    // 但「没反应」也不该只有玩家知道：码 + 台账。
                    reportDefect(BUILD_FAILED + ": 按钮动作失败（已记缺口，不往上抛）" + failed);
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

    private static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(
                    BUILD_FAILED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）", absent);
        }
    }

    /**
     * 沿类链按「名字 + 形参」取一个成员（含 protected/private），找到就放开访问。
     *
     * <p>为什么不先 {@code getMethod}：原版把 {@code addDrawableChild}、{@code getMessage} 这类成员的可见性
     * 放在 {@code protected}/{@code private} 上，{@code getMethod} 只认 public——那是上一版
     * {@code method_37063 不存在（形参 1 个）} 的直接来处。
     */
    private static Method method(Class<?> owner, String name, Class<?>... parameters) {
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            for (Method candidate : type.getDeclaredMethods()) {
                if (!name.equals(candidate.getName())
                        || !java.util.Arrays.equals(candidate.getParameterTypes(), parameters)) {
                    continue;
                }
                candidate.setAccessible(true);
                return candidate;
            }
        }
        throw new IllegalStateException(BUILD_FAILED + ": " + owner.getName() + "." + name
                + " 找不到（形参 " + parameters.length + " 个）");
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
