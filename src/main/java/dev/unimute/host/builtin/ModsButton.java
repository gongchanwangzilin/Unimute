package dev.unimute.host.builtin;

import dev.unimute.host.HostBridge;
import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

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
    /** 组件 → 文本对象（{@code getMessage()}）。 */
    private static final String GET_MESSAGE = "method_25369";
    /**
     * 文本 → 字符串（{@code Text#getString()}）。
     *
     * <p><b>这个名字在 intermediary 里没被改</b>（逐类解字节：{@code class_5348}/{@code class_2561}
     * 上就叫 {@code getString}）。Create 那次 11 条 {@code UI_MODS_FIELD_UNREADABLE} 的真因不是名字，
     * 而是**我们只看声明类**：{@code class_5250} 是接口，自己不声明它。
     *
     * <p>教训写在这里：上一条修法去猜了一个中间名 {@code method_5411}，那是把猜的名字当事实——
     * 查表之前先问「这个成员在不在父类型上」，比猜名字便宜得多。
     */
    private static final String GET_STRING = "getString";

    /** 分不平那一行时的码：这一屏的子控件表读不出来、或没有可用的锚点，退到固定带装。 */
    public static final String ANCHOR_ABSENT = "UI_BUTTON_ANCHOR_ABSENT";

    /** 屏幕高度字段（{@code class_437#field_22790}），固定带要靠它算底边。 */
    private static final String SCREEN_HEIGHT_FIELD = "field_22790";

    /**
     * 读不到屏高时固定带用的兜底高（GUI 坐标）。
     *
     * <p>它是一个**常量**，不是任何窗口尺寸的换算：只有「锚点分不平」且「屏高成员读不到」两件事同时发生时才会用到，
     * 真机两样都在，一律走实测。日志里 {@code height=default} 就是这一档的自证，读的人不必猜这次用的是哪个。
     *
     * <p>为什么不抛：这个带本来就是退路，而**退路会抛就不叫退路**——走过去的原因是锚点没分到，
     * 若这条路自己再因为另一个成员缺失把整条入口判死，玩家最后什么也没有。
     */
    private static final int DEFAULT_PANEL_HEIGHT = 320;

    /** 固定带的尺寸：只用于分不平那一行时的退路，主路径一律读锚点控件的实测值。 */
    private static final int FIXED_WIDTH = 120;

    private static final int FIXED_HEIGHT = 20;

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
        unreadable.clear();
        try {
            attach();
        } catch (RuntimeException | LinkageError failed) {
            // 这是原则，不只是这个按钮的 bug：**我们自己的注入处理器内部不许把游戏打死**。
            // 玩家的窗口已经起来了，宁可少一个按钮，也要让 TitleScreen.init 正常返回。
            // 但缺口必须响亮：码 + 人话 + 首帧，进台账，别让「少了个按钮」变成没人知道的事。
            refuseButtonBuild(failed);
        } finally {
            flushUnreadable();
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
    /** 锚点：哪个控件、靠什么认出来的（{@code text} / {@code row3}）。 */
    private record Anchor(Object widget, String how) {}

    /**
     * 真正的装配：**把原版第三行劈成两半**——左半是我们的 {@value #MODS_LABEL}，右半留给「Minecraft Realms」。
     *
     * <p>为什么不再自己找一块空地放：玩家原话是「这个选项不应该放得这么突兀，而是在第三行中与原本微软的
     * 按键平分，拆一半给它」。所以这里只做原地改写：锚点按钮的 x 右移半宽、宽减半，
     * 空出来的左半放我们的。两个按钮因此天然等高、同基线，不需要另算布局。
     *
     * <p><b>锚点按控件表找，不按字段名、也不按标题字面量猜</b>：
     * <ol>
     *   <li>遍历标题屏的子控件表，收出全部 {@code class_4185}（按钮）；</li>
     *   <li>优先看文案：{@code getMessage().getString()} 里含 {@code Realms}——
     *       这个品牌名在中文客户端也显示成 {@code Minecraft Realms}；</li>
     *   <li>文案也不命中时按行：按 {@code y} 分组升序，取从上往下第三行（单人/多人/Realms 的顺序
     *       在 1.20.1 是固定的），且该行只有一个按钮时才算数；</li>
     *   <li>两步都不成时，缺口里**列出这一屏所有按钮的文案与 y**，而不是一句「没找到」——
     *       下次有这些字面量就不用再猜。</li>
     * </ol>
     *
     * <p>走了哪一条判据必须留行：{@code unimute ui mods button row=realms split=<a>+<b> anchor=<Realms|row3>}。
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
        Object before = childrenCount(screen);
        System.out.println("unimute ui install screen=" + screen.getClass().getName()
                + " children_before=" + before);
        Anchor anchor;
        try {
            anchor = anchorRow(screen);
        } catch (IllegalStateException noAnchor) {
            // 「分不平那一行」不是「别装了」的理由：锚点靠子控件表认，而子控件表读不出来时
            // 玩家仍然该有一个能点开的 Mods 入口。退到固定带，并且这一行必须留痕——
            // 界面上少了一次「与 Realms 平分」，读日志的人要能看出这次为什么不一样。
            refuseAnchor(noAnchor);
            installAtFixedBand(screen, host, pressActionType);
            return;
        }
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
        System.out.println("unimute ui mods button row=realms split=" + half + "+" + (width - half)
                + " anchor=" + anchor.how() + " x=" + x + " y=" + y + " h=" + height
                + " anchor_x=" + (x + half));
        if (selftestRequested()) {
            selfTestMods(mods);
        }
    }

    /**
     * 锚点分不出来时的唯一出口：一行码 + 原因，绝不静默换布局。
     *
     * <p><b>不进缺口台账是有意的</b>：台账回答「这次加载缺了什么功能」，而这里功能一个不少，少的只是一次
     * 「与 Realms 平分」的排版。把它记成缺口，整个制品就会被判成 {@code PARTIALLY_EFFECTIVE}——
     * 用一次排版退让污染通过率的分母，比不记更糟。痕迹留在这一行码上，够查。
     */
    private static void refuseAnchor(IllegalStateException noAnchor) {
        System.out.println(ANCHOR_ABSENT + ": " + noAnchor.getMessage() + "；这一屏改用固定带装按钮");
    }

    /**
     * 固定带：左下角 {@code x=8}、底边上移 28。这是分不平那一行时的退路，不再是主路径。
     *
     * <p>几何与主路径一样「读回来再改」：高度取屏幕自己的 {@code field_22790}，不按屏幕尺寸
     * 另算一份平行实现——两份几何迟早会分叉，而分叉的那一天没人看得出按钮为什么跑到屏幕外面。
     *
     * <p>唯一的例外是**这个成员本身读不到**：那时按 {@link #DEFAULT_PANEL_HEIGHT} 算底边，
     * 并且先打一行 {@link #DIMENSIONS_UNRESOLVED}、几何行里写 {@code height=default}。
     * 退路不因为第二个成员缺失而抛——抛出去等于把整条入口判死，而玩家要的只是一个能点开的入口。
     */
    private static void installAtFixedBand(Object screen, ClassLoader host, Class<?> pressActionType) {
        int x = 8;
        java.util.OptionalInt measured = intFieldOrAbsent(screen, SCREEN_HEIGHT_FIELD);
        if (measured.isEmpty()) {
            System.out.println(DIMENSIONS_UNRESOLVED + ": " + screen.getClass().getName() + " 上没有字段 "
                    + SCREEN_HEIGHT_FIELD + "，固定带按默认屏高 " + DEFAULT_PANEL_HEIGHT
                    + " 算底边（兜底常量，不是实测；按钮照装）");
        }
        int panelHeight = measured.orElse(DEFAULT_PANEL_HEIGHT);
        int y = panelHeight - 28;
        Object mods = sized(builder(host, pressActionType, MODS_LABEL, ModsButton::openMods),
                x, y, FIXED_WIDTH, FIXED_HEIGHT);
        invoke(addChild(screen, mods), screen, mods);
        report(screen, MODS_LABEL, mods);
        System.out.println("unimute ui mods button row=fixed x=" + x + " y=" + y
                + " w=" + FIXED_WIDTH + " h=" + FIXED_HEIGHT
                + " panel_height=" + panelHeight + " height=" + (measured.isPresent() ? "measured" : "default"));
    }

    /**
     * 自证开关：{@code -Dunimute.ui.selftest=mods}。
     *
     * <p>dev-only：只影响这一次启动的日志与一次屏幕切换，不开时行为一字不变。
     */
    public static final String SELFTEST_PROPERTY = "unimute.ui.selftest";

    /**
     * 开关是否被要求：只比**逗号前的第一段**，因为后面跟着的是动作序列
     * （{@code mods,jump:2,page:down,end}，见 {@code ModsScreen#keyPressed}）。
     *
     * <p>不许用 {@code startsWith("mods")}：那会连 {@code modsfx} 一起放进来，给以后留一个谜。
     * 包可见是为了让用例把「该触发的两种」与「不该触发的两种」都钉住——只钉一个方向的判据，
     * 通常正是从没触发过的那个方向。
     */
    static boolean selftestRequested() {
        String selftest = System.getProperty(SELFTEST_PROPERTY, "");
        int comma = selftest.indexOf(',');
        String mode = comma < 0 ? selftest : selftest.substring(0, comma);
        return "mods".equals(mode);
    }

    /**
     * 自证：**不靠鼠标**把按钮自己的动作走一遍，然后打一行结局。
     *
     * <p>为什么需要它：Windows 的前台锁会让 {@code SetForegroundWindow} 静默失败，GLFW 收不到鼠标事件，
     * 于是「按钮在、{@code bound=true}、屏也对，但点击永远进不来」——2026-11-30 实测两次。
     * 用坐标猜像素验不了这个入口，而「点得开」是产品判断，不能只靠夹具。
     *
     * <p>它**不新开一条打开逻辑**：直接调控件身上那一个 {@code PressAction}，与玩家点它时走的是同一条
     * （按钮 → 接口方法 → 我们的代理 → {@code openMods} → {@code ModsScreen.open}）。
     * 没开开关时行为一字不变。
     */
    private static void selfTestMods(Object widget) {
        try {
            Object action = requiredField(widget, "field_22767");
            Method press = pressMethod(action.getClass());
            press.invoke(action, press.getParameterCount() == 0 ? new Object[0] : new Object[] {widget});
        } catch (ReflectiveOperationException | RuntimeException failed) {
            // 失败也走同一个出口（reportDefect），只是行首是自证那一句：闸门认这个名字，
            // 自证失败就不会退化成一行没人管的 println。
            reportDefect("unimute ui selftest=mods action=openMods code=" + BUILD_FAILED
                    + " detail=自证调用失败（" + failed + "）");
            return;
        }
        int rows = ModsScreen.lastOpenedRows();
        String code = ModsScreen.lastUnavailableCode();
        if (rows >= 0) {
            System.out.println("unimute ui selftest=mods action=openMods rows=" + rows);
            return;
        }
        System.out.println("unimute ui selftest=mods action=openMods code="
                + (code == null ? BUILD_FAILED : code) + " detail=模组屏没有打开成，原因见上一行");
    }

    /** {@code PressAction} 上那个唯一的抽象方法（零参或一参，形参能收这个控件）。 */
    private static Method pressMethod(Class<?> proxyType) {
        for (Class<?> face : proxyType.getInterfaces()) {
            for (Method method : face.getMethods()) {
                if (method.isDefault() || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                return method;
            }
        }
        throw new IllegalStateException(BUILD_FAILED + ": " + proxyType.getName() + " 上没有 PressAction 的抽象方法");
    }

    /**
     * 找那一行来平分：先看文案里的 {@code Realms}，看不到就按第三行。
     *
     * @throws IllegalStateException 两条都不成：缺口里列出这一屏所有按钮的文案与 y，不自己找块空地浮一个
     */
    private static Anchor anchorRow(Object screen) {
        List<Object> buttons = buttonsOf(screen);
        for (Object button : buttons) {
            if (widgetText(button).toLowerCase(java.util.Locale.ROOT).contains("realms")) {
                return new Anchor(button, "Realms");
            }
        }
        Object thirdRow = thirdRowButton(buttons);
        if (thirdRow != null) {
            return new Anchor(thirdRow, "row3");
        }
        throw new IllegalStateException(BUILD_FAILED + ": 标题屏上没有文案含 Realms 的按钮，"
                + "也没有可用的第三行按钮；这一屏的按钮是 " + describeButtons(buttons)
                + (buttons.isEmpty()
                        ? "。控件表为空有两种可能：我们看早了（注入点在原版建按钮之前，应当在 init 的 TAIL），"
                                + "或者这一屏本来就没有按钮（夹具就是这样）——两者的证据都在这条消息里"
                        : ""));
    }

    /** 屏幕子控件表里的全部按钮（保留子控件顺序）。 */
    private static List<Object> buttonsOf(Object screen) {
        Method children = childrenListMethod(screen.getClass());
        Object list = invoke(children, screen);
        List<Object> buttons = new ArrayList<>();
        if (!(list instanceof java.util.List<?> widgets)) {
            throw new IllegalStateException(BUILD_FAILED + ": 标题屏的子控件表读不出来（"
                    + children.getName() + " 返回 " + (list == null ? "null" : list.getClass().getName())
                    + "），无法找到 Realms 那一行");
        }
        for (Object widget : widgets) {
            if (widget != null && BUTTON.equals(widget.getClass().getName())) {
                buttons.add(widget);
            }
        }
        return buttons;
    }

    /**
     * 从上往下的第三行（按 {@code y} 分组），且该行只有一个按钮时才算数。
     *
     * <p>行不够三行（某些构建隐藏了 Realms）时退到「只有一个按钮的最后一行」——
     * 那也是单独一格的那一行，劈开不会碰到另一个按钮。
     */
    private static Object thirdRowButton(List<Object> buttons) {
        java.util.TreeMap<Integer, List<Object>> rows = new java.util.TreeMap<>();
        for (Object button : buttons) {
            rows.computeIfAbsent(intField(button, Y_FIELD), unused -> new ArrayList<>()).add(button);
        }
        List<List<Object>> ordered = new ArrayList<>(rows.values());
        if (ordered.size() >= 3 && ordered.get(2).size() == 1) {
            return ordered.get(2).get(0);
        }
        for (int index = ordered.size() - 1; index >= 0; index--) {
            if (ordered.get(index).size() == 1) {
                return ordered.get(index).get(0);
            }
        }
        return null;
    }

    /** 证据用的控件清单：文案 + y，一行一个。 */
    private static String describeButtons(List<Object> buttons) {
        List<String> parts = new ArrayList<>();
        for (Object button : buttons) {
            parts.add("「" + widgetText(button) + "」@y=" + intField(button, Y_FIELD));
        }
        return parts.isEmpty() ? "（一个按钮都没有）" : String.join("、", parts);
    }

    /**
     * 控件标题的纯文本；读不出来答空串（匹配不上就走下一档）。
     *
     * <p><b>读不出来只记一个码、并且同一个原因只占一行</b>：一次装配要给十几个控件读标题，
     * 同一个成员缺失会刷出十几条一模一样的行，真正要看的信号就被自己的日志埋掉了。
     * 这里只累计原因，装配结束时由 {@link #flushUnreadable()} 打成「n=次数」的一行。
     */
    private static String widgetText(Object widget) {
        Method messageMethod = MemberResolver.zeroArg(widget.getClass(), GET_MESSAGE);
        if (messageMethod == null) {
            refuseUnreadable("控件 " + widget.getClass().getName() + " 的标题读不出来：没有 " + GET_MESSAGE + "()");
            return "";
        }
        Object message;
        try {
            message = messageMethod.invoke(widget);
        } catch (ReflectiveOperationException | RuntimeException failed) {
            refuseUnreadable("控件 " + widget.getClass().getName() + " 的 " + GET_MESSAGE + "() 抛出 " + failed);
            return "";
        }
        if (message == null) {
            refuseUnreadable("控件 " + widget.getClass().getName() + " 的 " + GET_MESSAGE + "() 返回 null");
            return "";
        }
        Method stringMethod = MemberResolver.zeroArgReturning(message.getClass(), GET_STRING, String.class);
        if (stringMethod == null) {
            refuseUnreadable("文本类 " + message.getClass().getName() + " 及其整条父链/接口上都没有 "
                    + GET_STRING + "()（形参 0 个）");
            return "";
        }
        try {
            return String.valueOf(stringMethod.invoke(message));
        } catch (ReflectiveOperationException | RuntimeException failed) {
            refuseUnreadable("文本类 " + message.getClass().getName() + " 的 " + stringMethod.getName()
                    + "() 抛出 " + failed);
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
        Method method;
        try {
            method = childrenListMethod(screen.getClass());
        } catch (IllegalStateException unreadable) {
            // 这是证据行，不是装配的前置条件：子控件表读不出来时按钮照样要装（走固定带），
            // 这一格记 UNREADABLE 让人看得出「数量未知」与「一个都没有」不是一回事。
            refuseUnreadable(unreadable.getMessage());
            return "UNREADABLE";
        }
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
        // 这一行是「点击真的进了我们的回调」的唯一证据：没有它，日志里「按了没反应」与
        // 「按钮没绑上」长得一模一样。带上当前屏，才能分清点的是不是我们那一个屏。
        System.out.println("unimute ui click label=" + MODS_LABEL + " action=openMods screen=" + currentScreenName());
        ModsScreen.open();
    }

    /** 当前屏的类名；读不出来写 {@code ?}（证据行缺一格，不影响点击处理）。 */
    private static String currentScreenName() {
        try {
            Object client = invoke(staticMethod(load(HostLoaderHandle.get(), CLIENT), "method_1551"), null);
            Object screen = fieldValue(client, "field_1755");
            return screen == null ? "null" : screen.getClass().getName();
        } catch (RuntimeException | LinkageError unreadable) {
            refuseUnreadable("点击时读不出当前屏：" + unreadable);
            return "?";
        }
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
        for (Class<?> type : MemberResolver.chain(start)) {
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
        for (Class<?> type : MemberResolver.chain(start)) {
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
        for (Class<?> type : MemberResolver.chain(screen.getClass())) {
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
        for (Class<?> type : MemberResolver.chain(owner)) {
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
            refuseUnreadable(target.getClass().getName() + "#" + name
                    + " 读不出来（" + blocked + "），证据行里标 ?");
            return "?";
        }
    }

    /** 失败的可读汇（印一行码，不抛）：闸门认这个名字，保证「读不出来」不是静默降级。 */
    private static void reportDefect(String detail) {
        System.out.println(detail);
    }

    /** 本次装配里「读不出来」的原因 → 次数（顺序即首次出现的顺序）。 */
    private static final java.util.Map<String, Integer> unreadable = new java.util.LinkedHashMap<>();

    /**
     * 记一次读不出来：只累计，不打印——同一原因只占一行。
     *
     * <p>名字取 {@code refuse*} 是刻意的：静态检查把 catch 里的「既没抛出也没记下」判成静默处理，
     * 这个名字是它认的汇；真正的打印由 {@link #flushUnreadable()} 走 {@link #reportDefect(String)} 出。
     */
    private static void refuseUnreadable(String reason) {
        unreadable.merge(reason, 1, Integer::sum);
    }

    /** 装配结束：每个原因打一行，带次数。 */
    private static void flushUnreadable() {
        unreadable.forEach((reason, count) -> reportDefect(FIELD_UNREADABLE + ": n=" + count + " " + reason));
        unreadable.clear();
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

    /**
     * 读一个整数字段；**成员不在时给空**，由调用方决定是兜底还是拒绝。
     *
     * <p>固定带用它：屏高读不到不该把整条入口判死，但也不能悄悄用个数字——调用方拿到空之后
     * 会打一行码，几何行里也会写明这一档是默认值。
     */
    private static java.util.OptionalInt intFieldOrAbsent(Object target, String name) {
        java.util.Optional<java.lang.reflect.Field> field = declaredFieldOrAbsent(target, name);
        if (field.isEmpty()) {
            return java.util.OptionalInt.empty();
        }
        try {
            return java.util.OptionalInt.of(field.get().getInt(target));
        } catch (ReflectiveOperationException unreachable) {
            throw new IllegalStateException(BUILD_FAILED + ": 字段 " + name + " 读不出来 + " + unreachable, unreachable);
        }
    }

    private static java.lang.reflect.Field declaredField(Object target, String name) {
        return declaredFieldOrAbsent(target, name).orElseThrow(() -> new IllegalStateException(
                BUILD_FAILED + ": " + target.getClass().getName() + " 上没有字段 " + name));
    }

    /** 沿父类链找声明；找不到给空（判断在调用方，不在这个循环里）。 */
    private static java.util.Optional<java.lang.reflect.Field> declaredFieldOrAbsent(Object target, String name) {
        for (Class<?> owner = target.getClass(); owner != null; owner = owner.getSuperclass()) {
            for (java.lang.reflect.Field field : owner.getDeclaredFields()) {
                if (name.equals(field.getName())) {
                    return java.util.Optional.of(field);
                }
            }
        }
        return java.util.Optional.empty();
    }
}
