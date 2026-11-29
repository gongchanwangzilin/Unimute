package dev.unimute.host.builtin;

import dev.unimute.host.ClassDefiner;
import dev.unimute.host.HostLoaderHandle;
import dev.unimute.host.LoadReportHandle;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 游戏内「本次加载放弃了什么」的那一屏：**启动完成后自动弹一次**的通知页，逐条列出每件制品的结论、
 * 缺什么、为什么；点「确定」就关掉，本次启动不再出现。
 *
 * <p>为什么这一屏必须存在：缺口与拒绝的账我们早就在算（启动摘要、{@code unimute-report.json}），
 * 但那两处玩家都看不见。「我们能看见，不代表用户能看见。」所以这里把同一份 {@link LoadOutcomeModel}
 * ——也就是同一个 {@code LoadReport}——摆到玩家眼前。
 *
 * <p>为什么是<b>一次性通知</b>而不是标题屏上的常驻按钮：常驻按钮等于这一屏永远在等你去点，
 * 而玩家真正需要它的时刻只有一个——刚启动完、还没开始玩的时候。弹过就收起来；之后还想看，
 * 模组屏（{@link ModsScreen}）读的是同一份报告，那里能逐件翻。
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

    /** 生成的屏幕类名前缀：每页一个类名，页面号写在字节码里（三个方法都不需要分支）。 */
    private static final String GENERATED = "dev.unimute.host.builtin.generated.LoadReportPage";

    /** 本类的内部名：生成的方法用它做 {@code invokestatic} 的目标。 */
    private static final String HELPER = "dev/unimute/host/builtin/LoadReportScreen";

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
        Object title = text(host, model().buttonLabel());
        Class<?> type = pageType(host, page);
        Object screen = construct(constructor(type, load(host, TEXT)), title);
        Object client = invoke(method(load(host, CLIENT), "method_1551"), null);
        invoke(method(client.getClass(), "method_1507", load(host, SCREEN)), client, screen);
        System.out.println("unimute ui report screen page=" + page + " " + model().headline());
    }

    // ---- 生成类调用的四个入口（每一个都只是一行转发） ----

    /** 生成类的 {@code init}：摆「确定」（通知页唯一的主按钮）与翻页。 */
    static void initScreen(Object screen, int page) {
        int width = intField(screen, "field_22789");
        int height = intField(screen, "field_22790");
        int current = clampPage(screen, page);
        int pages = pages(screen);
        int y = Math.max(2, height - 26);
        addButton(screen, "确定", width / 2 - 60, y, 120, 20, LoadReportScreen::acknowledge);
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
                + " 行 · 点「确定」关闭本次通知，逐条明细见游戏目录 unimute-report.json";
        resolved.draw(graphics, font, footer, 8, height - FOOTER_HEIGHT + 8, FOOTER_COLOR);
    }

    /** 生成类的 {@code close}（ESC）：和「确定」同一个结局——关掉并记账，本次启动不再弹。 */
    static void close(Object screen) {
        acknowledge();
    }

    /**
     * 「确定」：通知页的唯一出口。
     *
     * <p>先记账再退回标题屏：{@link FrontNotice} 靠这一行知道玩家已经看过，本次启动不再弹第二次。
     * 顺序写死——先退屏再记账，中间那一小段里若又有标题屏初始化，就会再弹一次。
     */
    static void acknowledge() {
        FrontNotice.acknowledge(model());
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

    // ---- 屏幕类：生成 ----

    /**
     * 第 {@code page} 页的屏幕类；同类只定义一次（{@link ClassDefiner#define} 对已定义的名字返回已加载的那个）。
     */
    private static Class<?> pageType(ClassLoader host, int page) {
        if (!(host instanceof ClassDefiner definer)) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": 宿主加载器 " + host.getClass().getName()
                    + " 不支持定义我们生成的屏幕类，这一屏无法出现");
        }
        String binary = GENERATED + page;
        return definer.define(binary, bytes(page));
    }

    /**
     * 生成屏幕类的字节：四个方法都是直线代码（没有分支，因此不需要栈帧表）。
     *
     * <p>页面号作为常量写进 {@code initScreen}/{@code render} 的实参，页面内容本身在运行期从报告对象算，
     * 所以窗口尺寸变化不会让内容过期。
     */
    public static byte[] bytes(int page) {
        String self = GENERATED.replace('.', '/') + page;
        String screen = SCREEN.replace('.', '/');
        String text = TEXT.replace('.', '/');
        String graphics = GRAPHICS.replace('.', '/');
        // 四个方法都是直线代码（无跳转、无帧表）：写成不同的页号只换常量，不换指令序列。
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER, self, null,
                screen, null);

        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(L" + text + ";)V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitVarInsn(Opcodes.ALOAD, 1);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, screen, "<init>", "(L" + text + ";)V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor screenInit = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_25426", "()V", null, null);
        screenInit.visitCode();
        screenInit.visitVarInsn(Opcodes.ALOAD, 0);
        pushInt(screenInit, page);
        screenInit.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER, "initScreen", "(Ljava/lang/Object;I)V", false);
        screenInit.visitInsn(Opcodes.RETURN);
        screenInit.visitMaxs(0, 0);
        screenInit.visitEnd();

        MethodVisitor render = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_47413",
                "(L" + graphics + ";IIF)V", null, null);
        render.visitCode();
        render.visitVarInsn(Opcodes.ALOAD, 0);
        render.visitVarInsn(Opcodes.ALOAD, 1);
        render.visitVarInsn(Opcodes.ILOAD, 2);
        render.visitVarInsn(Opcodes.ILOAD, 3);
        render.visitVarInsn(Opcodes.FLOAD, 4);
        render.visitMethodInsn(Opcodes.INVOKESPECIAL, screen, "method_47413", "(L" + graphics + ";IIF)V", false);
        render.visitVarInsn(Opcodes.ALOAD, 0);
        render.visitVarInsn(Opcodes.ALOAD, 1);
        pushInt(render, page);
        render.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER, "render", "(Ljava/lang/Object;Ljava/lang/Object;I)V",
                false);
        render.visitInsn(Opcodes.RETURN);
        render.visitMaxs(0, 0);
        render.visitEnd();

        MethodVisitor close = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_25419", "()V", null, null);
        close.visitCode();
        close.visitVarInsn(Opcodes.ALOAD, 0);
        close.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER, "close", "(Ljava/lang/Object;)V", false);
        close.visitInsn(Opcodes.RETURN);
        close.visitMaxs(0, 0);
        close.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void pushInt(MethodVisitor method, int value) {
        if (value >= -1 && value <= 5) {
            method.visitInsn(Opcodes.ICONST_0 + value);
            return;
        }
        if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            method.visitIntInsn(Opcodes.BIPUSH, value);
            return;
        }
        if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
            method.visitIntInsn(Opcodes.SIPUSH, value);
            return;
        }
        method.visitLdcInsn(value);
    }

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
