package dev.unimute.host.builtin;

import dev.unimute.host.HostLoaderHandle;
import dev.unimute.host.LoadReportHandle;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

/**
 * 游戏内「本次加载放弃了什么」的那一屏：逐条列出每件制品的结论、缺什么、为什么。
 *
 * <p>为什么这一屏必须存在：缺口与拒绝的账我们早就在算（启动摘要、{@code unimute-report.json}），
 * 但那两处玩家都看不见。「我们能看见，不代表用户能看见。」所以这里把同一份 {@link LoadOutcomeModel}
 * ——也就是同一个 {@code LoadReport}——摆到标题屏能点开的一页上。
 *
 * <p><b>为什么屏幕类是运行时生成的。</b>编译类路径上没有 Minecraft，{@code extends Screen} 写不出来。
 * 生成的那个类只有四个直线方法（构造、{@code init}、{@code renderWithTooltip}、{@code close}），
 * 每个都只是一句 {@code invokestatic} 转发到本类；折行、分页、按钮、文字全部在普通 Java 里，
 * 所以这一屏的行为测得了，而不是藏在字节码里。
 *
 * <p>失败一律带码抛出，不静默返回：{@link #SCREEN_UNRESOLVED}（宿主加载器给不了我们需要的原版成员）、
 * {@link #WRITE_FAILED}（生成或定义我们自己写的字节失败）。按钮上的数字来自 {@link LoadReportHandle}，
 * 那个对象没发布时显示 {@code UNKNOWN}（{@link LoadOutcomeModel#REPORT_UNAVAILABLE}），不显示「0 项」。
 */
public final class LoadReportScreen {

    /** 原版成员解析不到：写出是哪个类/成员，绝不静默少画一行。 */
    public static final String SCREEN_UNRESOLVED = "UI_LOAD_REPORT_SCREEN_UNRESOLVED";

    /** 我们生成的屏幕字节写不出来 / 定义不进去：归加载器缺陷，带码抛出。 */
    public static final String WRITE_FAILED = "UI_LOAD_REPORT_SCREEN_WRITE_FAILED";

    /** 窗口变小之后页码越界：夹到最后一页，并在日志里留一行，不静默掉页。 */
    public static final String PAGE_CLAMPED = "UI_LOAD_REPORT_PAGE_CLAMPED";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String SCREEN = "net.minecraft.class_437";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String GRAPHICS = "net.minecraft.class_332";
    private static final String FONT = "net.minecraft.class_327";
    private static final String BUTTON = "net.minecraft.class_4185";
    private static final String DRAWABLE = "net.minecraft.class_364";
    private static final String PRESS_ACTION = "net.minecraft.class_4185$class_4241";
    private static final String TITLE_SCREEN = "net.minecraft.class_442";

    private static final int LINE_HEIGHT = 10;
    /** 顶部留给总标题的高度。 */
    private static final int HEADER_HEIGHT = 24;
    /** 底部留给页码行与三个按钮的高度（这一段不铺面板，按钮才不会被盖住）。 */
    private static final int FOOTER_HEIGHT = 46;
    private static final int PANEL_COLOR = 0xE0101010;
    private static final int TEXT_COLOR = 0xFFFFFF;
    private static final int HEADLINE_COLOR = 0xFFFF80;
    private static final int FOOTER_COLOR = 0xA0A0A0;

    private static Api api;

    /** 当前页号：屏幕类只读这个值，翻页只换它再重开（原来每页生成一个类，只为把页号写成常量）。 */
    private static int currentPage;

    private LoadReportScreen() {}

    /** 打开第一页（入口按钮按下的动作）。 */
    public static void open() {
        open(0);
    }

    /**
     * 打开第 {@code page} 页；页码越界时夹到最后一页，并在日志里留码
     * （{@link #PAGE_CLAMPED}）——窗口被拉小之后页码会变，静默掉页就是丢账。
     */
    public static void open(int page) {
        ClassLoader host = HostLoaderHandle.get();
        currentPage = page;
        Object screen = instantiate(host, VIEW, "本次加载放弃了什么");
        Object client = invoke(method(load(host, CLIENT), "method_1551"), null);
        invoke(method(client.getClass(), "method_1507", load(host, SCREEN)), client, screen);
        System.out.println("unimute ui report screen page=" + page + " " + model().headline());
    }

    /** 当前页：屏幕类读这个值，翻页只换它再重开。 */
    static int page() {
        return currentPage;
    }

    /** 造一个预编译屏幕实例：{@code findClass + 构造}，没有构造器就带码失败，不猜。 */
    static Object instantiate(ClassLoader host, String viewName, String title) {
        try {
            Class<?> view = Class.forName(viewName, true, host);
            return view.getConstructor(loadType(host, TEXT)).newInstance(textOf(host, title));
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": 宿主加载器里没有 " + viewName
                    + "（预编译屏幕类缺失）", absent);
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException failed) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + viewName + " 建不起来: " + failed, failed);
        } catch (InvocationTargetException threw) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + viewName + " 构造函数抛出: "
                    + threw.getCause(), threw.getCause());
        }
    }

    // ---- 生成类调用的四个入口（每一个都只是一行转发） ----

    /** 生成类的 {@code init}：摆按钮（返回标题、上一页、下一页）。 */
    static void initScreen(Object screen, int page) {
        int width = intField(screen, "field_22789");
        int height = intField(screen, "field_22790");
        int current = clampPage(screen, page);
        int pages = pages(screen);
        int y = Math.max(2, height - 26);
        addButton(screen, "返回标题", width / 2 - 100, y, 200, 20, LoadReportScreen::returnToTitle);
        if (current > 0) {
            addButton(screen, "上一页", 8, y, 60, 20, () -> open(current - 1));
        }
        if (current < pages - 1) {
            addButton(screen, "下一页", width - 68, y, 60, 20, () -> open(current + 1));
        }
    }

    /** 生成类的 {@code renderWithTooltip}：先让原版画背景与按钮，再在按钮上方铺我们的清单。 */
    static void render(Object screen, Object graphics, int page) {
        int width = intField(screen, "field_22789");
        int height = intField(screen, "field_22790");
        Object font = field(screen, "field_22793");
        Api resolved = api();
        int current = clampPage(screen, page);
        LoadOutcomeModel model = model();
        List<String> display = displayLines(model, resolved, font, width);
        int rows = rowsPerPage(height);
        int pages = LoadOutcomeModel.pageCount(display.size(), rows);
        int pageNow = Math.min(current, pages - 1);
        resolved.fill(graphics, 0, 0, width, height - FOOTER_HEIGHT + 10, PANEL_COLOR);
        resolved.draw(graphics, font, model.headline(), 8, 8, HEADLINE_COLOR);
        int y = HEADER_HEIGHT;
        for (String line : LoadOutcomeModel.page(display, pageNow, rows)) {
            resolved.draw(graphics, font, line, 10, y, TEXT_COLOR);
            y += LINE_HEIGHT;
        }
        String footer = "第 " + (pageNow + 1) + "/" + pages + " 页 · 共 " + display.size()
                + " 行 · 逐条明细见游戏目录 unimute-report.json";
        resolved.draw(graphics, font, footer, 8, height - FOOTER_HEIGHT + 8, FOOTER_COLOR);
    }

    /** 生成类的 {@code close}：退回标题屏（原版默认会退到「没有任何屏幕」，玩家只看到黑屏）。 */
    static void close(Object screen) {
        returnToTitle();
    }

    // ---- 这一屏读的数据 ----

    /** 这一屏的唯一数据来源：本次加载的报告对象；没发布时给出带码的 UNKNOWN 模型。 */
    private static LoadOutcomeModel model() {
        return LoadOutcomeModel.from(LoadReportHandle.current());
    }

    private static List<String> displayLines(LoadOutcomeModel model, Api resolved, Object font, int width) {
        return model.displayLines(text -> resolved.fontWidth(font, text), Math.max(40, width - 16));
    }

    private static int rowsPerPage(int screenHeight) {
        return LoadOutcomeModel.rowsPerPage(
                Math.max(1, screenHeight - HEADER_HEIGHT - FOOTER_HEIGHT), LINE_HEIGHT);
    }

    private static int pages(Object screen) {
        int width = intField(screen, "field_22789");
        int height = intField(screen, "field_22790");
        List<String> display = displayLines(model(), api(), field(screen, "field_22793"), width);
        return LoadOutcomeModel.pageCount(display.size(), rowsPerPage(height));
    }

    /**
     * 页面号落在合法范围内：窗口变小后页数会变少，夹到最后一页并留码——不掉页，也不假装那一页还在。
     */
    private static int clampPage(Object screen, int page) {
        int pages = pages(screen);
        if (page >= 0 && page < pages) {
            return page;
        }
        System.out.println(PAGE_CLAMPED + ": from=" + page + " to=" + (pages - 1)
                + " reason=窗口尺寸变化后总页数变了，夹到最后一页而不是显示空白");
        return pages - 1;
    }

    static void returnToTitle() {
        ClassLoader host = HostLoaderHandle.get();
        Object client = invoke(method(load(host, CLIENT), "method_1551"), null);
        Object title = construct(constructor(load(host, TITLE_SCREEN)));
        invoke(method(client.getClass(), "method_1507", load(host, SCREEN)), client, title);
    }

    /** 预编译屏幕类的全名：在宿主 jar 里，打开时只 findClass + new。 */
    private static final String VIEW = "dev.unimute.host.builtin.ReportScreenView";

    // ---- 原版成员：一律反射，常量池里不出现原版类型的引用 ----

    /** 一次解析好的绘制手段：每帧都要用，所以不在每一行、每一帧里重新找方法。 */
    static final class Api {

        private final Class<?> fontType;
        private final Method fill;
        private final Method drawText;
        private final Method textOf;
        private final Method width;

        private Api(Class<?> fontType, Method fill, Method drawText, Method textOf, Method width) {
            this.fontType = fontType;
            this.fill = fill;
            this.drawText = drawText;
            this.textOf = textOf;
            this.width = width;
        }

        static Api of(ClassLoader host) {
            Class<?> graphics = load(host, GRAPHICS);
            Class<?> font = load(host, FONT);
            Class<?> text = load(host, TEXT);
            return new Api(
                    font,
                    method(graphics, "method_25294", int.class, int.class, int.class, int.class, int.class),
                    method(graphics, "method_27535", font, text, int.class, int.class, int.class),
                    method(text, "method_43470", String.class),
                    method(font, "method_1727", String.class));
        }

        void fill(Object graphics, int x1, int y1, int x2, int y2, int color) {
            invoke(fill, graphics, x1, y1, x2, y2, color);
        }

        void draw(Object graphics, Object font, String line, int x, int y, int color) {
            if (line.isEmpty()) {
                return;
            }
            Object component = invoke(textOf, null, line);
            invoke(drawText, graphics, font, component, x, y, color);
        }

        int fontWidth(Object font, String text) {
            if (!fontType.isInstance(font)) {
                throw new IllegalStateException(SCREEN_UNRESOLVED + ": 屏幕的字体字段 field_22793 是 "
                        + (font == null ? "null" : font.getClass().getName()) + "，不是 " + fontType.getName());
            }
            return (Integer) invoke(width, font, text);
        }
    }

    // ---- 同族的另一屏（ModsScreen）复用这一组入口：反射只写一份，命名对齐调用方 ----

    static Class<?> loadType(ClassLoader host, String binaryName) {
        return load(host, binaryName);
    }

    static Method methodOf(Class<?> owner, String name, Class<?>... parameters) {
        return method(owner, name, parameters);
    }

    static Object fieldOf(Object target, String name) {
        return field(target, name);
    }

    static int intFieldOf(Object target, String name) {
        return intField(target, name);
    }

    static Object textOf(ClassLoader host, String value) {
        return text(host, value);
    }

    static void addScreenButton(
            Object screen, String label, int x, int y, int width, int height, Runnable action) {
        addButton(screen, label, x, y, width, height, action);
    }

    static Api api() {
        Api resolved = api;
        if (resolved == null) {
            resolved = Api.of(HostLoaderHandle.get());
            api = resolved;
        }
        return resolved;
    }

    static void addButton(Object screen, String label, int x, int y, int width, int height, Runnable action) {
        ClassLoader host = HostLoaderHandle.get();
        Class<?> pressActionType = load(host, PRESS_ACTION);
        Object press = pressAction(pressActionType, action);
        Object builder = invoke(
                method(load(host, BUTTON), "method_46430", load(host, TEXT), pressActionType), null,
                text(host, label), press);
        Object sized = invoke(
                method(builder.getClass(), "method_46434", int.class, int.class, int.class, int.class),
                builder, x, y, width, height);
        Object button = invoke(method(sized.getClass(), "method_46431"), sized);
        invoke(method(screen.getClass(), "method_37063", load(host, DRAWABLE)), screen, button);
    }

    /**
     * 按钮动作：调 {@code action}；失败时打一行码再抛出去——按下按钮什么都没发生是最坏的形态。
     */
    static Object pressAction(Class<?> pressActionType, Runnable action) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            if (method.getDeclaringClass() != Object.class) {
                try {
                    action.run();
                } catch (RuntimeException failed) {
                    System.out.println(SCREEN_UNRESOLVED + ": 按钮动作失败 " + failed);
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
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": PressAction 出现未预期的成员 " + method.getName()
                    + " 返回类型 " + method.getReturnType().getName());
        };
        return Proxy.newProxyInstance(HostLoaderHandle.get(), new Class<?>[] {pressActionType}, handler);
    }

    static Object text(ClassLoader host, String value) {
        return invoke(method(load(host, TEXT), "method_43470", String.class), null, value);
    }

    static int intField(Object target, String name) {
        Object value = field(target, name);
        if (value instanceof Integer number) {
            return number;
        }
        throw new IllegalStateException(SCREEN_UNRESOLVED + ": 字段 " + name + " 不是 int，实际 "
                + (value == null ? "null" : value.getClass().getName()));
    }

    static Object field(Object target, String name) {
        for (Class<?> owner = target.getClass(); owner != null; owner = owner.getSuperclass()) {
            for (java.lang.reflect.Field candidate : owner.getDeclaredFields()) {
                if (!name.equals(candidate.getName())) {
                    continue;
                }
                try {
                    return candidate.get(target);
                } catch (IllegalAccessException blocked) {
                    throw new IllegalStateException(SCREEN_UNRESOLVED + ": 字段 " + name + " 不可访问", blocked);
                }
            }
        }
        throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + target.getClass().getName() + " 上没有字段 " + name);
    }

    static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(
                    SCREEN_UNRESOLVED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）", absent);
        }
    }

    static Method method(Class<?> owner, String name, Class<?>... parameters) {
        try {
            return owner.getMethod(name, parameters);
        } catch (NoSuchMethodException missing) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + owner.getName() + "." + name
                    + " 不存在（形参 " + parameters.length + " 个）", missing);
        }
    }

    static Constructor<?> constructor(Class<?> owner, Class<?>... parameters) {
        try {
            return owner.getConstructor(parameters);
        } catch (NoSuchMethodException missing) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + owner.getName() + " 上找不到这个构造器", missing);
        }
    }

    static Object construct(Constructor<?> constructor, Object... arguments) {
        try {
            return constructor.newInstance(arguments);
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException broken) {
            throw new IllegalStateException(WRITE_FAILED + ": 构造 " + constructor.getDeclaringClass().getName()
                    + " 失败: " + broken, broken);
        }
    }

    static Object invoke(Method method, Object target, Object... arguments) {
        try {
            return method.invoke(target, arguments);
        } catch (IllegalAccessException blocked) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + method.getName() + " 不可访问", blocked);
        } catch (InvocationTargetException thrown) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + method.getName() + " 抛出 " + thrown.getCause(),
                    thrown.getCause());
        }
    }
}
