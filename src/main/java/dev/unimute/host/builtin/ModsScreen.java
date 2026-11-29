package dev.unimute.host.builtin;

import dev.unimute.host.ClassDefiner;
import dev.unimute.host.HostLoaderHandle;
import dev.unimute.host.LoadReportHandle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 游戏内的模组屏：左列是本次加载的制品，右列是选中那件的详情，底部是「完成」。
 *
 * <p>布局照上游（Fabric / Forge 的 Mods 屏）的字面形态走：左边一列可选条目、右边详情、底部一个完成按钮；
 * 我们**只多一栏**——状态与缺口。用户说过这一屏可以照抄布局，所以这里不发明新交互。
 *
 * <p>数据只有一个来源：{@link LoadReportHandle} 发布的 {@code LoadReport}，与启动摘要、一次性通知页、
 * {@code unimute-report.json} 读的是同一份对象。三处各算一遍就会出现「屏幕说 3 条、文件里 5 条」
 * 而谁都没错的情形。
 *
 * <p>报告里没有的字段（作者、模组 id、模组版本）**不编**：屏幕照实写「报告未携带」并打一行码
 * {@link #FIELD_UNKNOWN}。这些字段要进屏幕，先得进 {@code LoadReport.Identity}——那是 L1 的路径，
 * 本屏不自己去 jar 里解析（两处解析必然漂移，而且玩家看到的是屏幕，不是日志）。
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

    /** 详情比可视区高：明说还有几行没画，不静默截断（完整明细在同源报告里）。 */
    public static final String DETAIL_OVERFLOW = "UI_MODS_DETAIL_OVERFLOW";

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
    private static final int PAGER_HEIGHT = 24;
    private static final int PANEL_COLOR = 0xE0101010;
    private static final int TEXT_COLOR = 0xFFFFFF;
    private static final int HEADLINE_COLOR = 0xFFFF80;
    private static final int FOOTER_COLOR = 0xA0A0A0;
    private static final int LINE_HEIGHT = 10;
    private static final int DETAIL_X = LIST_WIDTH + 8;

    /** 当前选中的条目（屏幕关掉后保留，重新打开还在原来那一行）。 */
    private static int selected;

    /** 左列当前页（从 0 起）：制品比一屏多时翻页，不静默丢行。 */
    private static int page;

    /** 每个 (制品, 字段) 只打一次 {@link #FIELD_UNKNOWN}：详情每帧都画，逐帧打等于没有信息。 */
    private static final Set<String> reportedUnknownFields = new HashSet<>();

    /** 每件制品的「详情画不下」也只报一次，理由同上。 */
    private static final Set<String> reportedOverflow = new HashSet<>();

    private static boolean searchReported;

    /** 布局只打一次：它是给验收看的行级数据，不是每帧的日志。 */
    private static boolean layoutReported;

    private ModsScreen() {}

    /** 打开模组屏（「Mods」按钮按下的动作），保持在原来那一页。 */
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
        System.out.println("unimute ui mods screen opened rows=" + rows().size() + " page=" + page
                + " selected=" + selected);
    }

    // ---- 生成类调用的三个入口（每个都只是一行转发） ----

    /** 生成类的 {@code init}：左列每件制品一个按钮、翻页两条、底部「完成」。 */
    static void initScreen(Object screen) {
        List<LoadOutcomeModel.Row> rows = rows();
        int width = LoadReportScreen.intFieldOf(screen, "field_22789");
        int height = LoadReportScreen.intFieldOf(screen, "field_22790");
        int perPage = rowsPerPage(height);
        int pages = pageCount(rows.size(), perPage);
        if (page >= pages) {
            System.out.println("unimute ui mods page clamped from=" + page + " to=" + (pages - 1)
                    + " reason=报告里的件数比上次少，夹到最后一页而不是显示空白");
            page = pages - 1;
        }
        int from = page * perPage;
        int shown = Math.max(0, Math.min(rows.size(), from + perPage) - from);
        for (int index = 0; index < shown; index++) {
            final int row = from + index;
            LoadOutcomeModel.Row entry = rows.get(row);
            LoadReportScreen.addScreenButton(screen, label(entry), 4, HEADER_HEIGHT + index * ROW_HEIGHT,
                    LIST_WIDTH - 8, ROW_HEIGHT - 2, () -> select(row));
        }
        int pagerY = height - PAGER_HEIGHT - 4;
        if (pages > 1) {
            LoadReportScreen.addScreenButton(screen, "◀", 4, pagerY, 20, 18, () -> turnPage(-1, pages));
            LoadReportScreen.addScreenButton(screen, "▶", 28, pagerY, 20, 18, () -> turnPage(1, pages));
        }
        LoadReportScreen.addScreenButton(screen, "完成", width / 2 - 60, height - 26, 120, 20, ModsScreen::closeScreen);
        System.out.println("unimute ui mods screen init rows=" + rows.size() + " per_page=" + perPage
                + " pages=" + pages + " page=" + page + " shown=" + shown + " selected=" + selected);
    }

    /** 生成类的 {@code renderWithTooltip}：先让原版画背景与左列按钮，再铺右侧详情。 */
    static void render(Object screen, Object graphics) {
        int width = LoadReportScreen.intFieldOf(screen, "field_22789");
        int height = LoadReportScreen.intFieldOf(screen, "field_22790");
        Object font = LoadReportScreen.fieldOf(screen, "field_22793");
        LoadReportScreen.Api api = LoadReportScreen.api();

        List<LoadOutcomeModel.Row> rows = rows();
        int perPage = rowsPerPage(height);
        int pages = pageCount(rows.size(), perPage);
        int pageNow = Math.min(page, pages - 1);
        // 只铺右半边：左半边的行是原版按钮，盖在上面会把它们整片刷掉（上一版就是画了却看不见）。
        api.fill(graphics, LIST_WIDTH, 0, width, height - FOOTER_HEIGHT, PANEL_COLOR);
        api.draw(graphics, font, "本次加载 " + rows.size() + " 件制品（第 " + (pageNow + 1) + "/" + pages + " 页）",
                6, 10, HEADLINE_COLOR);
        if (rows.isEmpty()) {
            api.draw(graphics, font, "本次没有放行任何制品（见加载报告）", 6, HEADER_HEIGHT, TEXT_COLOR);
            api.draw(graphics, font, "详情: 报告里一件制品都没有", DETAIL_X, HEADER_HEIGHT, TEXT_COLOR);
            return;
        }
        LoadOutcomeModel.Row row = current(rows);
        api.draw(graphics, font, row.artifact() + " — " + row.status(), DETAIL_X, 10, HEADLINE_COLOR);
        int y = HEADER_HEIGHT;
        List<String> lines = detailLines(row, api, font, Math.max(40, width - DETAIL_X - 8), height);
        for (String line : lines) {
            api.draw(graphics, font, line, DETAIL_X, y, TEXT_COLOR);
            y += LINE_HEIGHT;
        }
        api.draw(graphics, font, "数据来源：本次加载报告（与 unimute-report.json 同一份）",
                4, height - FOOTER_HEIGHT + 8, FOOTER_COLOR);
        if (!layoutReported) {
            layoutReported = true;
            reportLayout(screen, row, lines, width, height);
        }
    }

    /** 生成类的 {@code close}：退回标题屏。 */
    static void close(Object screen) {
        closeScreen();
    }

    // ---- 状态与数据 ----

    private static void select(int row) {
        selected = row;
        System.out.println("unimute ui mods select row=" + row + " artifact=" + rows().get(row).artifact()
                + " identity=" + rows().get(row).identity().describe());
    }

    private static void turnPage(int delta, int pages) {
        page = Math.max(0, Math.min(pages - 1, page + delta));
        System.out.println("unimute ui mods page=" + page + " of " + pages);
        open();
    }

    private static void closeScreen() {
        LoadReportScreen.returnToTitle();
    }

    private static List<LoadOutcomeModel.Row> rows() {
        return LoadOutcomeModel.from(LoadReportHandle.current()).rows();
    }

    private static LoadOutcomeModel.Row current(List<LoadOutcomeModel.Row> rows) {
        return rows.get(Math.max(0, Math.min(selected, rows.size() - 1)));
    }

    private static int rowsPerPage(int screenHeight) {
        return Math.max(1, (screenHeight - HEADER_HEIGHT - FOOTER_HEIGHT - PAGER_HEIGHT) / ROW_HEIGHT);
    }

    private static int pageCount(int rows, int perPage) {
        return rows <= 0 ? 1 : (rows + perPage - 1) / perPage;
    }

    /** 左列一行的标签：制品名 + 状态。状态列就是「我们只多出来的一栏」。 */
    private static String label(LoadOutcomeModel.Row row) {
        return row.artifact() + "  [" + row.status() + "]";
    }

    /**
     * 右侧详情：名、加载器、状态、身份三样、缺口逐条；按宽度折行，长行不被截断。
     *
     * <p>报告没携带的身份字段，屏幕上写「报告未携带」并打一行 {@link #FIELD_UNKNOWN}（每个字段一次）。
     * 这是本条线程唯一允许的「缺」的表示法：不猜、不拿文件名冒充、也不留空让玩家以为「没有」。
     */
    private static List<String> detailLines(
            LoadOutcomeModel.Row row, LoadReportScreen.Api api, Object font, int maxWidth, int screenHeight) {
        int room = Math.max(1, (screenHeight - FOOTER_HEIGHT - HEADER_HEIGHT) / LINE_HEIGHT);
        List<String> wrapped = new ArrayList<>();
        for (String line : row.detailLines()) {
            wrapped.addAll(LoadOutcomeModel.wrap(line, text -> api.fontWidth(font, text), maxWidth));
        }
        for (String field : row.unknownIdentityFields()) {
            String key = row.artifact() + "|" + field;
            if (reportedUnknownFields.add(key)) {
                System.out.println(FIELD_UNKNOWN + ": artifact=" + row.artifact() + " field=" + field
                        + " identity=" + row.identity().describe() + " code=" + row.identity().code()
                        + "；屏幕照实写「" + LoadOutcomeModel.UNCARRIED + "」，本屏不去制品里解析");
            }
        }
        if (wrapped.size() <= room) {
            return wrapped;
        }
        List<String> shown = new ArrayList<>(wrapped.subList(0, room - 1));
        int hidden = wrapped.size() - (room - 1);
        shown.add("（还有 " + hidden + " 行未显示：" + DETAIL_OVERFLOW + "，完整明细见 unimute-report.json）");
        if (reportedOverflow.add(row.artifact())) {
            System.out.println(DETAIL_OVERFLOW + ": artifact=" + row.artifact() + " hidden_lines=" + hidden
                    + " room=" + room + " total=" + wrapped.size());
        }
        return shown;
    }

    /**
     * 布局的行级数据：每个元素落在哪一格、画的是什么。
     *
     * <p>验收要的是「屏屏截图或布局行级数据」——实机截图只有启动测试能拍，所以这里把每次摆放的
     * 坐标与文本原样打出来，读的人可以照着核。只打一次（首次渲染），不逐帧刷屏。
     */
    private static void reportLayout(
            Object screen, LoadOutcomeModel.Row row, List<String> detail, int width, int height) {
        System.out.println("unimute ui mods layout screen=" + width + "x" + height
                + " list_width=" + LIST_WIDTH + " row_height=" + ROW_HEIGHT
                + " header=" + HEADER_HEIGHT + " footer=" + FOOTER_HEIGHT);
        int from = page * rowsPerPage(height);
        List<LoadOutcomeModel.Row> rows = rows();
        int shown = Math.max(0, Math.min(rows.size(), from + rowsPerPage(height)) - from);
        for (int index = 0; index < shown; index++) {
            System.out.println("unimute ui mods layout row=" + (from + index) + " x=4 y="
                    + (HEADER_HEIGHT + index * ROW_HEIGHT) + " w=" + (LIST_WIDTH - 8) + " h=" + (ROW_HEIGHT - 2)
                    + " label=" + label(rows.get(from + index)));
        }
        for (int index = 0; index < detail.size(); index++) {
            System.out.println("unimute ui mods layout detail x=" + DETAIL_X + " y="
                    + (HEADER_HEIGHT + index * LINE_HEIGHT) + " text=" + detail.get(index));
        }
        System.out.println("unimute ui mods layout done artifact=" + row.artifact()
                + " detail_lines=" + detail.size());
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
