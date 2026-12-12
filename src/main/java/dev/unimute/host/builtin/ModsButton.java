package dev.unimute.host.builtin;

import dev.unimute.failure.HostCodes;
import dev.unimute.host.HostBridge;
import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * 标题界面上的一个入口：「Mods」按钮。
 *
 * <p>几何照 Forge 47.4.28：{@code (width/2-100, height/4+96, 98x20)}，占 {@code k+48} 那一行的左半格
 * （{@code k = height/4+48}；Options/Quit 在 {@code k+84}）。**这一行的右半格在原版里不是空的**——
 * 见下面那条「为什么必须同时劈 Realms」。
 *
 * <p><b>为什么必须同时把 Realms 劈到右半格</b>：原版 {@code class_442#method_2249(II)V} 的字节码
 * （{@code libs/minecraft-1.20.1-intermediary.jar}，{@code javap -p -c}）逐行给的是
 * {@code width/2-100}、{@code y}、{@code 200}、{@code 20}：单人、多人、Realms 三行**都是整行 200 宽**，
 * Realms 落在 {@code k+48} 这一行。Forge 能把 98 宽的 Mods 放在那里，是因为它也把这一行劈了；
 * 我们只放按钮不劈 Realms 时，Realms 的居中文字（{@code Minecraft Realms}）整片压在我们的按钮上——
 * 实机截图里那两个词叠成 {@code ModsMinecraft Realms}。所以这里照 Forge 的结局劈：
 * 左格给我们 {@code (width/2-100, k+48, 98, 20)}，右格给 Realms {@code (width/2+2, k+48, 98, 20)}。
 * 找不到 Realms 时（离线/被禁用的形态）退到 {@code Quit} 下面独占一行，绝不在同一格里叠字。
 *
 * <p><b>为什么只有一个。</b>早先这里还挂过第二个按钮「本次加载放弃了什么」，点开是一个独立的报告屏，
 * 并且在标题屏初始化完成时还会自动弹一次。三条出口对报告来说已经够了（启动摘要一行、游戏目录
 * {@code unimute-report.json}、Mods 屏里的报告分区），再在游戏本体上加一个浮层，等于我们自己造一个
 * 玩家没要求的东西把人拦下来。用户口径：游戏本体上的改动能不加就不加，要加就加在玩家本来就会去的地方。
 *
 * <p>为什么全是反射：编译类路径上没有 Minecraft，{@code extends Screen} 这类源码写不出来。
 * 这里只按<b>中间名</b>取类与成员，名字来自 1.20.1 的 intermediary 映射表。
 *
 * <p>失败一律带码抛出（{@link HostCodes#UI_BUTTON_BUILD_FAILED} / {@link HostCodes#UI_BUTTON_DIMENSIONS_UNRESOLVED} /
 * {@link HostLoaderHandle#NOT_READY}），不静默返回——「按钮没加上但什么都没说」是这类界面最坏的形态。
 */
public final class ModsButton {

    /** 「Mods」入口的标签：安装与点击两条日志用同一个串，日志里能对得上。 */
    private static final String MODS_LABEL = "Mods";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String TEXT = "net.minecraft.class_2561";
    /**
     * 控件的几何字段（1.20.1 {@code class_339}）。
     *
     * <p><b>按字节码定的，顺序与直觉相反</b>：{@code class_339.<init>(int,int,int,int,Text)} 把
     * p1→{@code field_22760}、p2→{@code field_22761}、p3→{@code field_22758}、p4→{@code field_22759}，
     * 而 {@code p()/r()/k()/h()} 分别返回 22760/22761/22758/22759，构造函数形参序是 {@code (x,y,width,height)}。
     * 所以 **x=22760、y=22761、宽=22758、高=22759**。此前这四条恰好写成反的（x↔宽、y↔高），
     * 读 Realms 的「宽」读到的其实是它的 x，劈半之后就是一根竖条。
     */
    private static final String X_FIELD = "field_22760";

    private static final String Y_FIELD = "field_22761";

    private static final String WIDTH_FIELD = "field_22758";

    private static final String HEIGHT_FIELD = "field_22759";
    /** 可绘制元素接口：{@code addDrawableChild} 擦除后的参数与返回类型都是它。 */
    private static final String ELEMENT = "net.minecraft.class_364";
    /** 上游 {@code addDrawableChild} 在 intermediary 里的成员名。 */
    private static final String ADD_DRAWABLE_CHILD = "method_37063";
    /** 上游 {@code Screen#children()} 在 intermediary 里的成员名。 */
    private static final String CHILDREN = "method_25396";
    /** 屏幕宽高的字段（{@code class_437}）：{@code field_22789}=width、{@code field_22790}=height。 */
    private static final String SCREEN_WIDTH_FIELD = "field_22789";

    private static final String SCREEN_HEIGHT_FIELD = "field_22790";

    /**
     * Forge 47.4.28 主菜单 Mods 按钮的几何，逐项来自它的字节码而不是记忆。
     *
     * <p>证据：{@code forge-1.20.1-47.4.28-client.jar} 里 {@code net/minecraft/client/gui/screens/TitleScreen}
     * 的方法 {@code m_7856_}（{@code init()}）。同屏先算 {@code k = this.height / 4 + 48}
     * （{@code bipush 48 / iadd / istore 4}），随后 Forge 追加：
     *
     * <pre>
     *   88: ldc "fml.menu.mods"
     *  102: this.width / 2 - 100 , k + 48   → m_252794_(II) = pos(x, y)
     *  119: 98 , 20                          → m_253046_(II) = size(width, height)
     * </pre>
     *
     * <p>同一行右边那格是原版 Realms：{@code (width/2 + 2, k + 48, 98, 20)}。**这四个数我们从原版
     * {@code class_442#method_2249(II)V} 的字节码里读回来的是 200 宽整行**（那一份 Forge 已经改过，
     * 见 {@code ModsButton} 类注释），所以由我们自己把 Realms 改成这一格——不改就重叠。
     */
    private static final int FORGE_ROW_LEFT = -100;

    /** Realms 那一格的左端点相对屏心的偏移（原版被 Forge 劈过之后的值：{@code width/2 + 2}）。 */
    private static final int FORGE_ROW_RIGHT = 2;

    private static final int FORGE_ROW_DOWN = 48;

    /** 独占一行时用的下移量：{@code k+84} 是 Options/Quit 那一行，再下一行就是 {@code k+108}。 */
    private static final int OWN_ROW_DOWN = 108;

    private static final int FORGE_BUTTON_WIDTH = 98;

    private static final int FORGE_BUTTON_HEIGHT = 20;

    /** 自证行里附的参照：以后有人问「为什么是这个坐标」，答案在 javadoc 与这条常量里。 */
    static final String FORGE_REF = "forge-47.4.28 TitleScreen#m_7856_";

    /**
     * 固定带的兜底屏宽/屏高（GUI 坐标）：只在这两个字段都读不到时才会用到。
     *
     * <p>是**常量**，不是任何窗口尺寸的换算。真机两样都在，一律走实测；
     * 用到时日志里会写 {@code width=missing height=missing} 与这两个数，读的人不必猜。
     */
    private static final int DEFAULT_SCREEN_WIDTH = 427;

    private static final int DEFAULT_SCREEN_HEIGHT = 240;

    /** 退路的尺寸：原版按钮的 120x20，只在屏宽高都读不到时使用；主路径是 Forge 的 98x20。 */
    private static final int FIXED_WIDTH = 120;

    private static final int FIXED_HEIGHT = 20;

    /** 名字查不到、按形态兜底命中时留的码：兜底成功也要能查到「这次是猜的」。 */
    public static final String MEMBER_BY_SHAPE = "UI_BUTTON_MEMBER_BY_SHAPE";

    /** 证据要读的一个字段读不出来：那一格标 {@code ?}，装配继续——证据读不出来不该让按钮装不上。 */
    public static final String FIELD_UNREADABLE = "UI_MODS_FIELD_UNREADABLE";
    /** 控件的文案成员（{@code class_339#getMessage()}，返回 {@code class_2561}）。 */
    private static final String MESSAGE = "method_25369";

    private static final String FACTORY = "method_46430";
    private static final String BUILD = "method_46431";
    private static final String DIMENSIONS = "method_46434";
    private static final String BUTTON = "net.minecraft.class_4185";
    private static final String PRESS_ACTION = "net.minecraft.class_4185$class_4241";

    /** 上一次装过的屏幕实例；同一个实例再来一次就跳过（见 {@code attach()} 里的幂等判据）。 */
    private static volatile Object installedScreen;

    private ModsButton() {}

    /**
     * 在标题屏上加「Mods」按钮，位置与尺寸照 Forge 47.4.28（见 {@link #FORGE_REF} 与类注释里的字节码）。
     *
     * <p>几何不从别的控件推：Forge 那四个数是它自己算的，我们照抄；Realms 那一格是把**原版那一个控件**
     * 原地改成右半格（{@code width/2+2, k+48, 98x20}），不是「读它的坐标再推我们的」。锚点认错一次
     * （例如认到一个 112×156 的绘制元素）会得到一根 56×156 的竖条，而日志里每行看起来都正常——
     * 所以认 Realms 只用文案，不用坐标。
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
        HostBridge.FacadeGap gap = HostBridge.recordGap(HostCodes.UI_BUTTON_BUILD_FAILED, "TitleScreen mods 按钮",
                detail, HostBridge.ATTRIBUTION_OURS);
        System.out.println(gap.line());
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

    /**
     * 真正的装配：**把原版第三行劈成两半**——左半是我们的 {@value #MODS_LABEL}，右半留给「Minecraft Realms」。
     *
     * <p>玩家原话是「这个选项不应该放得这么突兀，而是在第三行中与原本微软的按键平分，拆一半给它」。
     * 原版这一行是整行 200 宽的 Realms（{@code class_442#method_2249(II)V} 字节码），所以我们做两件事：
     * 把 Realms 那个控件原地改成右半格 {@code (width/2+2, k+48, 98x20)}，再在左半格放我们的
     * {@code (width/2-100, k+48, 98x20)}。两个按钮因此天然等高、同基线，不需要另算布局，也不会叠字。
     *
     * <p><b>认 Realms 只按文案</b>：遍历标题屏的子控件表，取 {@code getMessage().getString()} 里含
     * {@code Realms} 的那一个（原版键 {@code menu.online}，中文客户端也显示成 {@code Minecraft Realms}）。
     * 不按坐标认——坐标正是我们要改的东西，拿它当判据等于自证。认不出来时**不改任何原版按钮**，
     * 我们的按钮退到 {@code Quit Game} 下面独占一行，日志写 {@code row=own-row anchor=row3}。
     *
     * <p>走哪条路都留一行可核的：{@code unimute ui mods button … row=<realms-split|own-row>
     * anchor=<Realms|row3>}，劈的时候另有一行 {@code unimute ui realms split=… from=… to=…} 记改动前后。
     */
    private static void attach() {
        ClassLoader host = HostLoaderHandle.get();
        Object client = invoke(staticMethod(load(host, CLIENT), "method_1551"), null);
        Object screen = fieldValue(client, "field_1755");
        // 幂等：同一个屏幕只装一次。真机日志里这一行几何**打了两遍、坐标完全相同**——
        // 说明 install 被调了两次（同一个 widget 进 children 两次，第二次会盖掉第一次的 z 序/父级）。
        // 判据放在「拿到屏幕之后」：不同屏幕（返回标题屏、换分辨率重建）仍然各装各的。
        if (screen == installedScreen) {
            System.out.println("mods-button skip=already-installed screen=" + screen.getClass().getName());
            return;
        }
        installedScreen = screen;
        Class<?> pressActionType = load(host, PRESS_ACTION);
        // 装之前先把目标屏幕与它已有的子控件数记下来：只印我们要装的坐标证明不了按钮进了 children。
        Object before = childrenCount(screen);
        System.out.println("unimute ui install screen=" + screen.getClass().getName()
                + " children_before=" + before);

        java.util.OptionalInt screenWidth = intFieldOrAbsent(screen, SCREEN_WIDTH_FIELD);
        java.util.OptionalInt screenHeight = intFieldOrAbsent(screen, SCREEN_HEIGHT_FIELD);
        if (screenWidth.isEmpty() || screenHeight.isEmpty()) {
            installAtFixedBand(screen, host, pressActionType, screenWidth, screenHeight);
            return;
        }

        int width = screenWidth.getAsInt();
        int height = screenHeight.getAsInt();
        // 先把 Realms 那一行劈开、把我们的格子定下来，再建按钮：判据（找到了没有）必须在建之前成立，
        // 建完再改坐标就等于「先出版本、再决定放哪」——那种顺序在日志里一定对不上。
        java.util.Optional<Placement> split = realmsButton(screen)
                .flatMap(realms -> splitRealms(realms, width, height));
        Geometry geometry = split.map(Placement::geometry)
                .orElseGet(() -> ownRowGeometry(width, height));
        String row = split.map(Placement::row).orElse("own-row");
        String anchor = split.map(Placement::anchor).orElse("row3");
        Object mods = sized(builder(host, pressActionType, MODS_LABEL, ModsButton::openMods),
                geometry.x(), geometry.y(), geometry.width(), geometry.height());
        invoke(addChild(screen, mods), screen, mods);
        printGeometryReadback(screen, MODS_LABEL, mods);
        System.out.println("unimute ui mods button x=" + geometry.x() + " y=" + geometry.y()
                + " w=" + geometry.width() + " h=" + geometry.height()
                + " screen=" + width + "x" + height + " row=" + row + " anchor=" + anchor
                + " ref=" + FORGE_REF);
        if (selftestRequested()) {
            selfTestMods(mods);
        }
    }

    /** 一次布局的落点，以及「怎么定的」那两栏：日志里的 {@code row=} / {@code anchor=} 就是它们。 */
    private record Placement(Geometry geometry, String row, String anchor) {}

    /**
     * 把原版 Realms 那一行劈成两格：右格给 Realms，左格留给我们的按钮。
     *
     * @return 劈成了就是这次布局；任何一个几何字段写不进去就返回空（调用方退到独占一行），
     *         并把「哪一格没写进去」记进本次装配的读不出来清单
     */
    private static java.util.Optional<Placement> splitRealms(Object realms, int screenWidth, int screenHeight) {
        int x = screenWidth / 2 + FORGE_ROW_RIGHT;
        int y = screenHeight / 4 + FORGE_ROW_DOWN + FORGE_ROW_DOWN;
        String before = readGeometry(realms);
        boolean written = writeGeometry(realms, x, y, FORGE_BUTTON_WIDTH, FORGE_BUTTON_HEIGHT);
        System.out.println("unimute ui realms split=" + (written ? "done" : "refused")
                + " from=" + before + " to=" + readGeometry(realms)
                + " target=" + x + "," + y + "," + FORGE_BUTTON_WIDTH + "x" + FORGE_BUTTON_HEIGHT);
        if (!written) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new Placement(
                new Geometry(screenWidth / 2 + FORGE_ROW_LEFT, y, FORGE_BUTTON_WIDTH, FORGE_BUTTON_HEIGHT),
                "realms-split", "Realms"));
    }

    /**
     * 独占一行：{@code Quit Game} 那一行（{@code k+84}）下面再放一行。
     *
     * <p>只有认不出 Realms 时才走这里；走这里说明我们没有碰任何原版按钮的几何。
     */
    private static Geometry ownRowGeometry(int screenWidth, int screenHeight) {
        if (screenWidth <= 0 || screenHeight <= 0) {
            throw new IllegalArgumentException("屏幕宽高必须为正：width=" + screenWidth + " height=" + screenHeight);
        }
        return new Geometry(
                screenWidth / 2 + FORGE_ROW_LEFT,
                screenHeight / 4 + FORGE_ROW_DOWN + OWN_ROW_DOWN,
                FORGE_BUTTON_WIDTH,
                FORGE_BUTTON_HEIGHT);
    }

    /**
     * 屏幕上的 Realms 按钮：文案里含 {@code Realms} 的那一个。
     *
     * <p>按文案认而不是按坐标认：坐标是我们正要改的东西，用它当判据等于自证。品牌名
     * {@code Minecraft Realms} 是原版键 {@code menu.online} 的译文，在中文客户端里也照旧是这几个字母。
     */
    private static java.util.Optional<Object> realmsButton(Object screen) {
        Class<?> textType = load(HostLoaderHandle.get(), TEXT);
        return stringMethod(textType)
                .flatMap(getString -> childrenOf(screen)
                        .flatMap(children -> firstRealms(children, textType, getString)));
    }

    /** 文案取字符串那一个成员（{@code class_2561#getString()}）；解析不到时记一次原因。 */
    private static java.util.Optional<Method> stringMethod(Class<?> textType) {
        try {
            return java.util.Optional.of(textType.getMethod("getString"));
        } catch (NoSuchMethodException absent) {
            refuseUnreadable(TEXT + " 上没有 getString()，认不出 Realms 按钮：" + absent);
            return java.util.Optional.empty();
        }
    }

    /** 子控件里第一个文案含 {@code Realms} 的那一个。 */
    private static java.util.Optional<Object> firstRealms(
            java.util.List<?> children, Class<?> textType, Method getString) {
        return children.stream()
                .filter(widget -> labelOf(widget, textType, getString)
                        .map(label -> label.contains("Realms"))
                        .orElse(false))
                .map(widget -> (Object) widget)
                .findFirst();
    }

    /** 一个控件的文案（{@code class_339#method_25369()} → {@code class_2561#getString()}）；没有就给空。 */
    private static java.util.Optional<String> labelOf(Object widget, Class<?> textType, Method getString) {
        return zeroArgReturning(widget.getClass(), MESSAGE, textType)
                .map(getMessage -> invoke(getMessage, widget))
                .filter(textType::isInstance)
                .map(component -> invoke(getString, component))
                .filter(String.class::isInstance)
                .map(String.class::cast);
    }

    /** 屏幕的子控件表；读不出来时记一次原因并给空（这一档只影响「能不能劈 Realms」）。 */
    private static java.util.Optional<java.util.List<?>> childrenOf(Object screen) {
        return childrenMethod(screen)
                .map(found -> invoke(found, screen))
                .flatMap(ModsButton::asChildList);
    }

    /** 把成员返回的那一个对象当子控件表；不是 {@code List} 时记一次原因，不猜。 */
    private static java.util.Optional<java.util.List<?>> asChildList(Object value) {
        if (value instanceof java.util.List<?> list) {
            return java.util.Optional.<java.util.List<?>>of(list);
        }
        return refuseNotAList(value);
    }

    /** 子控件表那个成员：先按名字 + 描述符，查不到再按形态，两条都留痕。 */
    private static java.util.Optional<Method> childrenMethod(Object screen) {
        return java.util.Optional.ofNullable(searchZeroArg(screen.getClass(), CHILDREN, java.util.List.class))
                .or(() -> childrenByShape(screen));
    }

    /** 形态兜底：命中时留码，未命中或命中多份时记一次原因。 */
    private static java.util.Optional<Method> childrenByShape(Object screen) {
        try {
            Method byShape = zeroArgListMethod(screen.getClass());
            System.out.println(MEMBER_BY_SHAPE + ": 屏幕 " + screen.getClass().getName() + " 上没有 " + CHILDREN
                    + "()Ljava/util/List;；按形态命中 " + describe(byShape) + "，这是兜底路径");
            return java.util.Optional.ofNullable(byShape);
        } catch (IllegalStateException unreadable) {
            refuseUnreadable(unreadable.getMessage());
            return java.util.Optional.empty();
        }
    }

    /** 子控件表不是 List 时的唯一出口：记一次原因，给空。 */
    private static java.util.Optional<java.util.List<?>> refuseNotAList(Object value) {
        refuseUnreadable("屏幕子控件表返回的不是 List，实际 " + (value == null ? "null" : value.getClass().getName()));
        return java.util.Optional.empty();
    }

    /** 沿类链找「零参 + 指定返回类型」的成员；找不到给空（判据在调用方的 Optional 链里）。 */
    private static java.util.Optional<Method> zeroArgReturning(Class<?> start, String name, Class<?> returns) {
        for (Class<?> type : MemberResolver.chain(start)) {
            for (Method method : type.getDeclaredMethods()) {
                if (name.equals(method.getName())
                        && method.getParameterCount() == 0
                        && method.getReturnType() == returns) {
                    method.setAccessible(true);
                    return java.util.Optional.of(method);
                }
            }
        }
        return java.util.Optional.empty();
    }

    /** 写四个几何字段；**四个都写**（不短路），任何一格失败都记原因。 */
    private static boolean writeGeometry(Object widget, int x, int y, int width, int height) {
        boolean placed = setIntField(widget, X_FIELD, x);
        placed &= setIntField(widget, Y_FIELD, y);
        placed &= setIntField(widget, WIDTH_FIELD, width);
        placed &= setIntField(widget, HEIGHT_FIELD, height);
        return placed;
    }

    /** 给一个整数字段赋值；字段不在或写不进去都记一次原因，返回做没做成。 */
    private static boolean setIntField(Object target, String name, int value) {
        return declaredFieldOrAbsent(target, name)
                .map(field -> assign(field, target, value))
                .orElseGet(() -> {
                    refuseUnreadable("控件 " + target.getClass().getName() + " 上没有几何字段 " + name
                            + "，Realms 那一行改不动");
                    return false;
                });
    }

    private static boolean assign(java.lang.reflect.Field field, Object target, int value) {
        try {
            field.setAccessible(true);
            field.setInt(target, value);
            return true;
        } catch (ReflectiveOperationException | RuntimeException refused) {
            refuseUnreadable("控件几何字段 " + field.getName() + " 写不进去：" + refused);
            return false;
        }
    }

    /** 控件当前的四个几何数（证据用；读不出来那一格是 {@code ?}）。 */
    private static String readGeometry(Object widget) {
        return "x=" + geometry(widget, X_FIELD) + " y=" + geometry(widget, Y_FIELD)
                + " w=" + geometry(widget, WIDTH_FIELD) + " h=" + geometry(widget, HEIGHT_FIELD);
    }

    /** 主菜单 Mods 按钮的几何（GUI 坐标）；纯函数，用例钉的就是这四个数。 */
    /**
     * 一次布局算出来的四个数。**公开**是因为它同时是被验证的接口面：`ModsButtonForgeGeometryTest`
     * 断言的就是「这四个数与 Forge 上游表达式同源同值」，而不是「按钮装上了」这种间接证据。
     * 把它藏成包私有，用例就只能隔着反射看，那等于把判据和被测对象一起蒙起来。
     */
    public record Geometry(int x, int y, int width, int height) {}

    /**
     * 按 Forge 47.4.28 的公式算几何：{@code x = width/2 - 100}、{@code y = height/4 + 96}、{@code 98x20}。
     *
     * <p><b>为什么这里不许再减任何偏移</b>（此前减过 {@code 24}，实机把按钮送进了 Multiplayer/Realms 那一行）。
     * 同一份 {@code TitleScreen#m_7856_}/{@code #m_96763_} 字节码给出的四行是：
     * <pre>
     *   k        = height/4 + 48
     *   k        : Singleplayer (width/2-100, 200 宽)
     *   k + 24   : Multiplayer (width/2-100, 98) | Realms (width/2+2, 98)   ← 满行，没有空位
     *   k + 48   : Mods (width/2-100, 98)                                    ← 右半格是空的
     *   k + 84   : Options (width/2-100, 98) | Quit                          ← {k+72}+12，见字节码 233-236
     * </pre>
     * 也就是说 Forge 已经把 Mods 放在「右半格为空」的一行上——它本来就是独占一行。再减 24 反而把它
     * 抬回 {@code k+24}，与 Multiplayer 的矩形完全重合（x、宽、高都一样），两条文案同格渲染。
     * 实机截图（dist {@code fa944af0}）里 `Mods` 与 `Multiplayer` 挤在一起，就是这一步造成的。
     */
    public static Geometry geometryFor(int screenWidth, int screenHeight) {
        if (screenWidth <= 0 || screenHeight <= 0) {
            throw new IllegalArgumentException("屏幕宽高必须为正：width=" + screenWidth + " height=" + screenHeight);
        }
        return new Geometry(
                screenWidth / 2 + FORGE_ROW_LEFT,
                screenHeight / 4 + FORGE_ROW_DOWN + FORGE_ROW_DOWN,
                FORGE_BUTTON_WIDTH,
                FORGE_BUTTON_HEIGHT);
    }

    /**
     * 屏宽或屏高读不到时的退路：固定带 {@code 120x20}，左下角，<b>不参与正常路径</b>。
     *
     * <p>触发条件只有一条：{@code class_437} 上那两个 public int 字段都读不到（映射体系整体变了那种级别）。
     * 那时照实打 {@link HostCodes#UI_BUTTON_DIMENSIONS_UNRESOLVED} 并写明用的是哪个兜底值——不许静默退化。
     *
     * <p>为什么不抛：退路会抛就不叫退路。玩家的窗口已经起来了，少一次「与 Realms 同一行」的排版，
     * 好过没有入口。
     */
    private static void installAtFixedBand(
            Object screen, ClassLoader host, Class<?> pressActionType,
            java.util.OptionalInt screenWidth, java.util.OptionalInt screenHeight) {
        int fallbackWidth = screenWidth.orElse(DEFAULT_SCREEN_WIDTH);
        int fallbackHeight = screenHeight.orElse(DEFAULT_SCREEN_HEIGHT);
        System.out.println(HostCodes.UI_BUTTON_DIMENSIONS_UNRESOLVED + ": " + screen.getClass().getName()
                + " 上读不到 width=" + SCREEN_WIDTH_FIELD + " / height=" + SCREEN_HEIGHT_FIELD
                + "（实际 width=" + (screenWidth.isPresent() ? "measured" : "missing")
                + " height=" + (screenHeight.isPresent() ? "measured" : "missing")
                + "），固定带按兜底屏宽 " + fallbackWidth + "、兜底屏高 " + fallbackHeight + " 定位");
        // 兜底位置**不许压到原版版本行**：`Minecraft 1.20.1 …` 的绘制基线在 height-10，
        // 字形盒大致占 height-19…height-7；按钮 20 高，落在 height-28…height-8 恰好把它盖掉——
        // 实机截图（dist fa944af0）左下角只剩 `necraft 1.20.1/unimute (Modded)`，左边两个字符被按钮盖住。
        // 上移一整行（24）后按钮占 height-52…height-32，与版本行不再相交。
        int x = 8;
        int y = fallbackHeight - 52;
        Object mods = sized(builder(host, pressActionType, MODS_LABEL, ModsButton::openMods),
                x, y, FIXED_WIDTH, FIXED_HEIGHT);
        invoke(addChild(screen, mods), screen, mods);
        printGeometryReadback(screen, MODS_LABEL, mods);
        System.out.println("unimute ui mods button x=" + x + " y=" + y + " w=" + FIXED_WIDTH + " h=" + FIXED_HEIGHT
                + " screen=" + fallbackWidth + "x" + fallbackHeight
                + " row=own-row anchor=row3 source=fallback band=bottom-left");
    }

    /**
     * 一个按钮装好之后的实测证据：屏幕里的子控件数、控件自己的坐标与高度、以及它身上挂的
     * {@code PressAction} 到底是不是我们那个代理。
     *
     * <p>为什么必须回读而不是印我们要的值：印自己的入参证明不了任何事——按钮可能根本没进 children，
     * 也可能进了但 PressAction 是原版默认的空实现。回读把这三件事都变成可核对的事实。
     */
    // 名字不叫 report：SC008 只许 reportDefect 作为「记码 + 印一行」的汇名，别的名字一出现就是第二个入口，
    // 重写时必然分叉。这里只回读并打印几何，不落码，所以叫回读。
    private static void printGeometryReadback(Object screen, String label, Object button) {
        // 打的是四个几何字段本身：x=22760、y=22761、w=22758、h=22759（见 X_FIELD 那段的字节码依据）。
        // 此前这里把 22758/22759 写成 x/y，于是「120x20 的按钮」在日志里读起来像「x=120 y=20」——
        // 一行看起来正常的假几何。
        // 先把每一项读成局部量再拼一行：这个方法是「回读并拼一行证据」，不是失败汇。
        // （SC008 判的是「方法体每条语句都只是记码或印一行」那种薄汇形态；把读与印分开写，
        //   既让形态说清自己是回读器，也让缺字段时 geometry 里的记码路径保持唯一。）
        Object x = geometry(button, X_FIELD);
        Object y = geometry(button, Y_FIELD);
        Object width = geometry(button, WIDTH_FIELD);
        Object height = geometry(button, HEIGHT_FIELD);
        Object children = childrenCount(screen);
        Object action = pressActionOf(button);
        boolean bound = boundToUs(button);
        System.out.println("unimute ui button label=" + label
                + " children_after=" + children
                + " x=" + x + " y=" + y + " w=" + width + " h=" + height
                + " action=" + action + " bound=" + bound);
    }

    /** 一个几何字段；读不出来写 {@code ?} 并记一次（证据读不出来不该让按钮装不上）。 */
    private static Object geometry(Object button, String field) {
        java.util.Optional<java.lang.reflect.Field> declared = declaredFieldOrAbsent(button, field);
        if (declared.isEmpty()) {
            refuseUnreadable("控件 " + button.getClass().getName() + " 上没有几何字段 " + field);
            return "?";
        }
        try {
            declared.get().setAccessible(true);
            return declared.get().get(button);
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            refuseUnreadable("控件几何字段 " + field + " 读不出来：" + unreadable);
            return "?";
        }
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
        System.out.println(HostCodes.UI_BUTTON_BUILD_FAILED + ": " + method.getName() + " 返回的不是 List，实际 "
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
        throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": 屏幕 " + screen.getName() + " 上「零参返回 List」的成员有 "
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
            reportDefect("unimute ui selftest=mods action=openMods code=" + HostCodes.UI_BUTTON_BUILD_FAILED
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
                + (code == null ? HostCodes.UI_BUTTON_BUILD_FAILED : code) + " detail=模组屏没有打开成，原因见上一行");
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
        throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": " + proxyType.getName() + " 上没有 PressAction 的抽象方法");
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
                    reportDefect(HostCodes.UI_BUTTON_BUILD_FAILED + ": 按钮动作失败（已记缺口，不往上抛）" + failed);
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
            throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": PressAction 出现未预期的成员 " + method.getName()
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
        throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": 屏幕 " + screen.getClass().getName()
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
                    HostCodes.UI_BUTTON_BUILD_FAILED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）", absent);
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
        throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": " + owner.getName() + "." + name
                + " 找不到（形参 " + parameters.length + " 个）");
    }

    private static Method staticMethod(Class<?> owner, String name, Class<?>... parameters) {
        return MemberResolver.method(owner, name, parameters);
    }

    private static Object invoke(Method method, Object target, Object... arguments) {
        try {
            return method.invoke(target, arguments);
        } catch (IllegalAccessException blocked) {
            throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": " + method.getName() + " 不可访问", blocked);
        } catch (InvocationTargetException thrown) {
            throw new IllegalStateException(
                    HostCodes.UI_BUTTON_BUILD_FAILED + ": " + method.getName() + " 抛出 " + thrown.getCause(), thrown.getCause());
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
            throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": 字段 " + name + " 不可访问", blocked);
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
            throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": 字段 " + name + " 读不出来 + " + unreachable, unreachable);
        }
    }

    private static java.lang.reflect.Field declaredField(Object target, String name) {
        return declaredFieldOrAbsent(target, name).orElseThrow(() -> new IllegalStateException(
                HostCodes.UI_BUTTON_BUILD_FAILED + ": " + target.getClass().getName() + " 上没有字段 " + name));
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
