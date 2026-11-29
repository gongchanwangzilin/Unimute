package dev.unimute.host.builtin;

import dev.unimute.host.ClassDefiner;
import dev.unimute.host.HostLoaderHandle;
import dev.unimute.host.LoadReportHandle;
import java.util.List;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 游戏内的模组屏：左列是本次加载的制品，右列是选中那件的详情，底部是「完成」。
 *
 * <p>布局照上游（Fabric / Forge 的 Mods 屏）的字面形态走：左边一列可选条目、右边详情、底部一个完成按钮；
 * 我们**只多一栏**——状态与缺口。用户说过这一屏可以照抄布局，所以这里不发明新交互。
 *
 * <p>数据只有一个来源：{@link LoadReportHandle} 发布的 {@code LoadReport}，与
 * {@link LoadReportScreen}、启动摘要、{@code unimute-report.json} 读的是同一份对象。三处各算一遍就会
 * 出现「屏幕说 3 条、文件里 5 条」而谁都没错的情形。
 *
 * <p>报告里没有的字段（作者、模组 id、模组版本）**不编**：屏幕照实写「报告未携带」并打一行码
 * {@link #FIELD_UNKNOWN}。这些字段要进屏幕，先得进 {@code LoadReport} 的模型，那是 L1 的路径。
 *
 * <p>屏幕类运行时生成（编译期没有可继承的原版类型时这也是本仓既有做法，见 {@link LoadReportScreen}）：
 * 生成的类只有四个直线方法，全部转发回本类，排版与文案都在普通 Java 里。
 */
public final class ModsScreen {

    /** 宿主加载器给不了我们要的原版成员：写出是哪个，绝不静默少画一行。 */
    public static final String SCREEN_UNRESOLVED = "UI_MODS_SCREEN_UNRESOLVED";

    /** 报告里没有的字段：屏幕写「报告未携带」，不猜。 */
    public static final String FIELD_UNKNOWN = "UI_MODS_FIELD_UNKNOWN";

    /** 搜索框还没做：一次启动打一行，别让用户以为「找不到就是没有」。 */
    public static final String SEARCH_UNSUPPORTED = "UI_MODS_SEARCH_UNSUPPORTED";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String SCREEN = "net.minecraft.class_437";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String GRAPHICS = "net.minecraft.class_332";

    private static final String GENERATED = "dev.unimute.host.builtin.generated.ModsScreen";

    private static final String HELPER = "dev/unimute/host/builtin/ModsScreen";

    private static final int ROW_HEIGHT = 22;
    private static final int LIST_WIDTH = 210;
    private static final int HEADER_HEIGHT = 28;
    private static final int FOOTER_HEIGHT = 32;
    private static final int PANEL_COLOR = 0xE0101010;
    private static final int TEXT_COLOR = 0xFFFFFF;
    private static final int HEADLINE_COLOR = 0xFFFF80;
    private static final int FOOTER_COLOR = 0xA0A0A0;
    private static final int LINE_HEIGHT = 10;

    /** 当前选中的条目（屏幕关闭后保留，重新打开还在原来那一行）。 */
    private static int selected;

    private static boolean searchReported;

    private ModsScreen() {}

    /** 打开模组屏（「Mods」按钮按下的动作）。 */
    public static void open() {
        ClassLoader host = HostLoaderHandle.get();
        if (!searchReported) {
            searchReported = true;
            System.out.println(SEARCH_UNSUPPORTED + ": 模组屏这一版没有搜索框，条目按报告顺序全列出来");
        }
        Class<?> type = screenType(host);
        Object screen = LoadReportScreen.construct(
                LoadReportScreen.constructor(type, LoadReportScreen.loadType(host, TEXT)),
                LoadReportScreen.textOf(host, "模组"));
        Object client = LoadReportScreen.invoke(
                LoadReportScreen.methodOf(LoadReportScreen.loadType(host, CLIENT), "method_1551"), null);
        LoadReportScreen.invoke(
                LoadReportScreen.methodOf(client.getClass(), "method_1507", LoadReportScreen.loadType(host, SCREEN)),
                client, screen);
        System.out.println("unimute ui mods screen opened rows=" + rows().size());
    }

    // ---- 生成类调用的三个入口（每个都只是一行转发） ----

    /** 生成类的 {@code init}：左列每件制品一个按钮，底部「完成」。 */
    static void initScreen(Object screen) {
        List<LoadOutcomeModel.Row> rows = rows();
        int height = LoadReportScreen.intFieldOf(screen, "field_22790");
        int room = Math.max(0, (height - HEADER_HEIGHT - FOOTER_HEIGHT) / ROW_HEIGHT);
        int count = Math.min(rows.size(), room);
        for (int index = 0; index < count; index++) {
            final int row = index;
            LoadOutcomeModel.Row entry = rows.get(index);
            LoadReportScreen.addScreenButton(screen, label(entry), 4, HEADER_HEIGHT + index * ROW_HEIGHT,
                    LIST_WIDTH, ROW_HEIGHT - 2, () -> select(row));
        }
        LoadReportScreen.addScreenButton(screen, "完成", 4, height - 26, 120, 20, ModsScreen::closeScreen);
        System.out.println("unimute ui mods screen init rows=" + rows.size() + " shown=" + count
                + " selected=" + selected);
    }

    /** 生成类的 {@code renderWithTooltip}：先让原版画背景与按钮，再铺左列标题与右侧详情。 */
    static void render(Object screen, Object graphics) {
        int width = LoadReportScreen.intFieldOf(screen, "field_22789");
        int height = LoadReportScreen.intFieldOf(screen, "field_22790");
        Object font = LoadReportScreen.fieldOf(screen, "field_22793");
        LoadReportScreen.Api api = LoadReportScreen.api();

        List<LoadOutcomeModel.Row> rows = rows();
        api.fill(graphics, 0, 0, LIST_WIDTH + 2, height - FOOTER_HEIGHT, PANEL_COLOR);
        api.draw(graphics, font, "已加载 " + rows.size() + " 件", 6, 10, HEADLINE_COLOR);
        if (rows.isEmpty()) {
            api.draw(graphics, font, "本次没有放行任何制品（见加载报告）", 6, HEADER_HEIGHT, TEXT_COLOR);
        }
        String headline = detailHeadline(rows);
        api.draw(graphics, font, headline, LIST_WIDTH + 8, 10, HEADLINE_COLOR);
        int y = HEADER_HEIGHT;
        for (String line : detailLines(rows, api, font, Math.max(40, width - LIST_WIDTH - 16))) {
            api.draw(graphics, font, line, LIST_WIDTH + 8, y, TEXT_COLOR);
            y += LINE_HEIGHT;
        }
        api.draw(graphics, font, "数据来源：本次加载报告（与 unimute-report.json 同一份）",
                4, height - FOOTER_HEIGHT + 8, FOOTER_COLOR);
    }

    /** 生成类的 {@code close}：退回标题屏。 */
    static void close(Object screen) {
        closeScreen();
    }

    // ---- 状态与数据 ----

    private static void select(int row) {
        selected = row;
        System.out.println("unimute ui mods select row=" + row + " artifact=" + rows().get(row).artifact());
    }

    private static void closeScreen() {
        LoadReportScreen.returnToTitle();
    }

    private static List<LoadOutcomeModel.Row> rows() {
        return LoadOutcomeModel.from(LoadReportHandle.current()).rows();
    }

    /** 左列一行的标签：制品名 + 状态。状态列就是「我们只多出来的一栏」。 */
    private static String label(LoadOutcomeModel.Row row) {
        return row.artifact() + "  [" + row.status() + "]";
    }

    private static String detailHeadline(List<LoadOutcomeModel.Row> rows) {
        if (rows.isEmpty()) {
            return "详情";
        }
        LoadOutcomeModel.Row row = rows.get(Math.min(selected, rows.size() - 1));
        return row.artifact() + " — " + row.status();
    }

    /**
     * 右侧详情：名、加载器、状态、缺口逐条。
     *
     * <p>作者 / 模组 id / 模组版本这几样 {@code LoadReport} 现在不携带，这里照实写出来并打码，
     * 不拿制品文件名冒充模组名，也不留空让玩家以为「没有」。
     */
    private static List<String> detailLines(
            List<LoadOutcomeModel.Row> rows, LoadReportScreen.Api api, Object font, int maxWidth) {
        if (rows.isEmpty()) {
            return List.of("没有可显示的制品。", "详见界面下方的加载报告入口。");
        }
        LoadOutcomeModel.Row row = rows.get(Math.min(selected, rows.size() - 1));
        List<String> lines = new java.util.ArrayList<>();
        lines.add("制品: " + row.artifact());
        lines.add("加载器: " + row.loader());
        lines.add("状态: " + row.status());
        lines.add("作者/模组id/版本: 报告未携带（" + FIELD_UNKNOWN + "）");
        if (!row.missing().isBlank()) {
            lines.add("缺口:");
            lines.addAll(wrap(row.missing(), api, font, maxWidth));
        }
        System.out.println("unimute ui mods detail artifact=" + row.artifact() + " status=" + row.status()
                + " missing=" + row.missing());
        return lines;
    }

    /** 按宽度折行：一行装不下就断在放得下的最后一个位置，绝不把字画出屏幕外。 */
    private static List<String> wrap(String text, LoadReportScreen.Api api, Object font, int maxWidth) {
        List<String> lines = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (api.fontWidth(font, candidate) <= maxWidth) {
                current.setLength(0);
                current.append(candidate);
                continue;
            }
            if (!current.isEmpty()) {
                lines.add("  " + current);
                current.setLength(0);
            }
            current.append(word);
        }
        if (!current.isEmpty()) {
            lines.add("  " + current);
        }
        return lines;
    }

    // ---- 屏幕类：生成 ----

    private static Class<?> screenType(ClassLoader host) {
        if (!(host instanceof ClassDefiner definer)) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": 宿主加载器 " + host.getClass().getName()
                    + " 不支持定义我们生成的屏幕类，这一屏无法出现");
        }
        return definer.define(GENERATED, bytes());
    }

    /** 生成屏幕类的字节：四个直线方法，无分支因此不需要栈帧表。 */
    public static byte[] bytes() {
        String self = GENERATED.replace('.', '/');
        String screen = SCREEN.replace('.', '/');
        String text = TEXT.replace('.', '/');
        String graphics = GRAPHICS.replace('.', '/');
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
        screenInit.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER, "initScreen", "(Ljava/lang/Object;)V", false);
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
        render.visitMethodInsn(Opcodes.INVOKESPECIAL, screen, "method_47413",
                "(L" + graphics + ";IIF)V", false);
        render.visitVarInsn(Opcodes.ALOAD, 0);
        render.visitVarInsn(Opcodes.ALOAD, 1);
        render.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER, "render",
                "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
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
}
