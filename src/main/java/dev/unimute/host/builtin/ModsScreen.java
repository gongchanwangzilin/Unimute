package dev.unimute.host.builtin;

import dev.unimute.host.HostLoaderHandle;
import dev.unimute.host.LoadReportHandle;
import java.util.List;

/**
 * 游戏内的模组屏：左列是本次加载的制品，右列是选中那件的详情，底部是「完成」。
 *
 * <p>布局照上游（Fabric / Forge 的 Mods 屏）的字面形态走：左边一列可选条目、右边详情、底部一个完成按钮；
 * 我们**只多一栏**——状态与缺口。用户说过这一屏可以照抄布局，所以这里不发明新交互。
 *
 * <p>数据只有一个来源：{@link LoadReportHandle} 发布的 {@code LoadReport}，与
 * {@link ScreenSupport}、启动摘要、{@code unimute-report.json} 读的是同一份对象。三处各算一遍就会
 * 出现「屏幕说 3 条、文件里 5 条」而谁都没错的情形。
 *
 * <p>报告里没有的字段（作者、模组 id、模组版本）**不编**：屏幕照实写「报告未携带」并打一行码
 * {@link #FIELD_UNKNOWN}。这些字段要进屏幕，先得进 {@code LoadReport} 的模型，那是 L1 的路径。
 *
 * <p>屏幕类运行时生成（编译期没有可继承的原版类型时这也是本仓既有做法，见 {@link ScreenSupport}）：
 * 生成的类只有四个直线方法，全部转发回本类，排版与文案都在普通 Java 里。
 *
 * <p><b>排版的三条判据</b>（用户截图那一轮定死，改这里之前先读）：
 * <ol>
 *   <li>列表行的任何字形不越出按钮宽度——原版按钮不裁剪文字，溢出的部分会跑到详情列下面，
 *       看着像「详情面板压住了列表」，其实是别人的字跑过来；行内省略 + 悬停全文，全文在详情面板；</li>
 *   <li>详情面板每一行都在内容宽度内换行，**不省略一个字**（用户要读到「哪件制品、缺什么、为什么」）；</li>
 *   <li>详情区与底栏各有一个裁剪盒，任何字形不落在盒外——底栏「自己叠字」的真因是详情行没有下界。</li>
 * </ol>
 */
public final class ModsScreen {

    /** 宿主加载器给不了我们要的原版成员：写出是哪个，绝不静默少画一行。 */
    public static final String SCREEN_UNRESOLVED = "UI_MODS_SCREEN_UNRESOLVED";

    /** 报告里没有的字段：屏幕写「报告未携带」，不猜。 */
    public static final String FIELD_UNKNOWN = "UI_MODS_FIELD_UNKNOWN";

    /** 搜索框还没做：一次启动打一行，别让用户以为「找不到就是没有」。 */
    public static final String SEARCH_UNSUPPORTED = "UI_MODS_SEARCH_UNSUPPORTED";

    /** 屏打不开时台账行的前缀（验收按这一整行数，别改措辞）。 */
    static final String UNAVAILABLE_LEDGER = "unimute ui mods-screen unavailable";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String SCREEN = "net.minecraft.class_437";
    private static final String TEXT = "net.minecraft.class_2561";

    private static final int ROW_HEIGHT = 22;
    private static final int LIST_WIDTH = 210;
    private static final int FOOTER_HEIGHT = 46;
    /** 面板内边距：底色不许顶到窗口边，字也不许贴着面板边起笔。 */
    private static final int PADDING = 8;
    /** 两块面板之间的缝：左侧列表与右侧详情各占一块，谁也不压谁。 */
    private static final int GAP = 8;
    /** 行距的额外留白；行距本身由字体行高算（{@code class_327#field_2000}），不写死。 */
    private static final int LINE_GAP = 3;
    private static final int PANEL_COLOR = 0xE0101010;
    private static final int TOOLTIP_COLOR = 0xF0100010;
    private static final int TEXT_COLOR = 0xFFFFFF;
    private static final int HEADLINE_COLOR = 0xFFFF80;
    private static final int FOOTER_COLOR = 0xA0A0A0;

    /** 底栏那句话：一个字都不省，靠折行与裁剪装进框里。 */
    private static final String FOOTER_TEXT = "数据来源：本次加载报告（与 unimute-report.json 同一份）";

    /** 当前选中的条目（屏幕关闭后保留，重新打开还在原来那一行）。 */
    private static int selected;

    private static boolean searchReported;

    private ModsScreen() {}

    /** 上一次打开的行数：{@code -1} 表示没打开成（自证开关与点击日志读它，不另算一遍）。 */
    private static int lastOpenedRows = -1;

    /** 上一次打不开时的码：没失败时为 null。 */
    private static String lastUnavailableCode;

    /** 行内省略前的全文与「这一行被省略了没有」：悬停提示读它们。 */
    private static String[] rowLabels = new String[0];
    private static boolean[] rowLabelsElided = new boolean[0];

    /** 详情行的排版缓存：选中项、可用宽度或报告换了才重算，不每帧重折一遍。 */
    private static int layoutRow = Integer.MIN_VALUE;
    private static int layoutWidth = -1;
    private static int layoutRows = -1;
    private static Object layoutReport;
    private static List<String> layoutLines = List.of();

    /** 上一次打开的行数；{@code -1} 表示这一次没打开成。 */
    static int lastOpenedRows() {
        return lastOpenedRows;
    }

    /** 上一次打不开的码；这一次打开成功时为 {@code null}。 */
    static String lastUnavailableCode() {
        return lastUnavailableCode;
    }

    /** 打开模组屏（「Mods」按钮按下的动作）。 */
    public static void open() {
        try {
            ClassLoader host = HostLoaderHandle.get();
            if (!searchReported) {
                searchReported = true;
                System.out.println(SEARCH_UNSUPPORTED + ": 模组屏这一版没有搜索框，条目按报告顺序全列出来");
            }
            Object screen = ScreenSupport.instantiate(host, VIEW, "模组");
            Object client = ScreenSupport.invoke(
                    ScreenSupport.method(ScreenSupport.load(host, CLIENT), "method_1551"), null);
            ScreenSupport.invoke(ScreenSupport.method(client.getClass(), "method_1507",
                    ScreenSupport.load(host, SCREEN)), client, screen);
            lastOpenedRows = rows().size();
            lastUnavailableCode = null;
            System.out.println("unimute ui mods screen opened rows=" + lastOpenedRows);
        } catch (RuntimeException | LinkageError failed) {
            // 玩家点一下按钮就把进程打死，是最坏的形态：他在做一件正常操作，而且崩在输入回调里
            // （原版崩溃前还会先「保存世界」，玩家会以为自己把存档搞坏了）。
            // 所以这条路径只许「报出来 + 保持当前屏不变」，绝不把异常放回 render/input 线程。
            refuseOpen(failed);
        }
    }

    /**
     * 打不开屏的唯一出口：一行码 + 一条缺口记录（进启动摘要的那一节），屏不变。
     *
     * @param failed 打不开的原因；消息里的码是我们自己打的（{@code UI_SCREEN_UNRESOLVED} 一类）
     */
    private static void refuseOpen(Throwable failed) {
        String detail = String.valueOf(failed.getMessage());
        String code = codeOf(detail);
        lastOpenedRows = -1;
        lastUnavailableCode = code;
        dev.unimute.host.HostBridge.recordGap(code, detail);
        System.out.println(UNAVAILABLE_LEDGER + " code=" + code + " detail=" + detail);
    }

    /** 从我们自己的异常消息里取码（消息形如 {@code 码: 人话}）；没有码形就答 {@link #SCREEN_UNRESOLVED}。 */
    private static String codeOf(String detail) {
        int colon = detail.indexOf(':');
        String head = colon > 0 ? detail.substring(0, colon) : "";
        boolean shaped = !head.isBlank() && head.length() <= 48
                && head.chars().allMatch(value -> value == '_' || (value >= 'A' && value <= 'Z'));
        return shaped ? head : SCREEN_UNRESOLVED;
    }

    // ---- 生成类调用的三个入口（每个都只是一行转发） ----

    /** 生成类的 {@code init}：左列每件制品一个按钮，底部「完成」。标签按按钮宽度省略，全文留给悬停与详情。 */
    static void initScreen(Object screen) {
        List<LoadOutcomeModel.Row> rows = rows();
        ScreenSupport.Api api = ScreenSupport.api();
        Object font = ScreenSupport.field(screen, "field_22793");
        int height = ScreenSupport.intField(screen, "field_22790");
        int top = rowsTop(api, font);
        int room = Math.max(0, (contentBottom(height) - top) / ROW_HEIGHT);
        int count = Math.min(rows.size(), room);
        rowLabels = new String[rows.size()];
        rowLabelsElided = new boolean[rows.size()];
        for (int index = 0; index < count; index++) {
            final int row = index;
            LoadOutcomeModel.Row entry = rows.get(index);
            rowLabels[index] = label(entry);
            String fitted = api.fit(font, rowLabels[index], rowLabelWidth());
            rowLabelsElided[index] = !fitted.equals(rowLabels[index]);
            ScreenSupport.addButton(screen, fitted, rowsLeft(), top + index * ROW_HEIGHT,
                    rowLabelWidth(), ROW_HEIGHT - 2, () -> select(row));
        }
        ScreenSupport.addButton(screen, "完成", listPanelLeft(), height - 30, 120, 20, ModsScreen::closeScreen);
        System.out.println("unimute ui mods screen init rows=" + rows.size() + " shown=" + count
                + " selected=" + selected + " elided=" + countElided());
    }

    /**
     * 生成类的 {@code renderWithTooltip}：先让原版画背景与按钮，再铺两块面板。
     *
     * <p>行距由字体行高算（只留 1px 的 10px 行距会把上下两行糊在一起）；详情区与底栏各有裁剪盒；
     * 面板各有内边距。
     */
    static void render(Object screen, Object graphics, int mouseX, int mouseY) {
        int width = ScreenSupport.intField(screen, "field_22789");
        int height = ScreenSupport.intField(screen, "field_22790");
        Object font = ScreenSupport.field(screen, "field_22793");
        ScreenSupport.Api api = ScreenSupport.api();
        int pitch = api.fontHeight(font) + LINE_GAP;

        List<LoadOutcomeModel.Row> rows = rows();
        int bottom = contentBottom(height);
        int detailLeft = detailPanelLeft();
        int detailRight = width - PADDING;
        int detailTextLeft = detailLeft + PADDING;
        int detailTextWidth = Math.max(40, detailRight - PADDING - detailTextLeft);

        api.fill(graphics, listPanelLeft(), PADDING, listPanelRight(), bottom, PANEL_COLOR);
        api.fill(graphics, detailLeft, PADDING, detailRight, bottom, PANEL_COLOR);
        api.draw(graphics, font, "已加载 " + rows.size() + " 件", listPanelLeft() + PADDING, PADDING,
                HEADLINE_COLOR);
        api.draw(graphics, font, detailHeadline(rows), detailTextLeft, PADDING, HEADLINE_COLOR);
        if (rows.isEmpty()) {
            api.draw(graphics, font, "本次没有放行任何制品（见加载报告）", listPanelLeft() + PADDING,
                    rowsTop(api, font), TEXT_COLOR);
        }

        // 详情区：有下界。底栏那行「自己叠字」的真因就是这里没有下界——缺口多了以后，
        // 详情行一路画到窗口底部，正好落在底栏那句上。
        api.scissorOn(graphics, detailTextLeft, rowsTop(api, font), detailRight - PADDING, bottom - PADDING);
        int y = rowsTop(api, font);
        for (String line : detailLayout(api, font, rows, detailTextWidth)) {
            api.draw(graphics, font, line, detailTextLeft, y, TEXT_COLOR);
            y += pitch;
        }
        api.scissorOff(graphics);

        int footerTop = height - FOOTER_HEIGHT;
        api.fill(graphics, listPanelLeft(), footerTop, detailRight, height - PADDING, PANEL_COLOR);
        api.scissorOn(graphics, listPanelLeft() + PADDING, footerTop + 2, detailRight - PADDING, height - PADDING);
        int footerY = footerTop + 6;
        for (String line : api.wrap(font, FOOTER_TEXT, detailRight - listPanelLeft() - PADDING * 2)) {
            api.draw(graphics, font, line, listPanelLeft() + PADDING, footerY, FOOTER_COLOR);
            footerY += pitch;
        }
        api.scissorOff(graphics);

        tooltip(api, font, graphics, width, height, mouseX, mouseY, pitch);
    }

    /** 列表面板的左边界（唯一来源：建按钮、画面板、悬停判定都用它）。 */
    private static int listPanelLeft() {
        return PADDING;
    }

    private static int listPanelRight() {
        return PADDING + LIST_WIDTH;
    }

    private static int detailPanelLeft() {
        return listPanelRight() + GAP;
    }

    /** 面板内容的下界：底栏之上、留出内边距。 */
    private static int contentBottom(int height) {
        return height - FOOTER_HEIGHT - PADDING;
    }

    /** 列表行的起点：标题那一行之下。 */
    private static int rowsTop(ScreenSupport.Api api, Object font) {
        return PADDING + api.fontHeight(font) + 6;
    }

    private static int rowsLeft() {
        return listPanelLeft() + 4;
    }

    /** 行按钮的宽度：标签最多占这么宽，再长就省略。 */
    private static int rowLabelWidth() {
        return LIST_WIDTH - 8;
    }

    private static int countElided() {
        int count = 0;
        for (boolean elided : rowLabelsElided) {
            if (elided) {
                count++;
            }
        }
        return count;
    }

    /**
     * 悬停提示：行内被省略的那一条，鼠标停上去时把全文摊开。
     *
     * <p>这是「行内可以省略」这条规矩的配套——省略不许等于藏信息，全文必须能读到；提示框自己也折行、
     * 也夹在窗口内，绝不越界。
     */
    private static void tooltip(ScreenSupport.Api api, Object font, Object graphics, int width, int height,
                                int mouseX, int mouseY, int pitch) {
        int top = rowsTop(api, font);
        if (mouseX < rowsLeft() || mouseX > rowsLeft() + rowLabelWidth() || mouseY < top) {
            return;
        }
        int index = (mouseY - top) / ROW_HEIGHT;
        if (index < 0 || index >= rowLabels.length || index >= rowLabelsElided.length
                || !rowLabelsElided[index]) {
            return;
        }
        List<String> lines = api.wrap(font, rowLabels[index], Math.max(40, width - PADDING * 4));
        int boxWidth = 0;
        for (String line : lines) {
            boxWidth = Math.max(boxWidth, api.fontWidth(font, line));
        }
        boxWidth = Math.min(width - PADDING * 2, boxWidth + PADDING * 2);
        int boxHeight = lines.size() * pitch + PADDING;
        int x = Math.max(PADDING, Math.min(mouseX + 10, width - PADDING - boxWidth));
        int y = Math.max(PADDING, Math.min(mouseY + 12, height - PADDING - boxHeight));
        api.fill(graphics, x, y, x + boxWidth, y + boxHeight, TOOLTIP_COLOR);
        int lineY = y + 4;
        for (String line : lines) {
            api.draw(graphics, font, line, x + PADDING, lineY, TEXT_COLOR);
            lineY += pitch;
        }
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
        ScreenSupport.returnToTitle();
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
     * 详情行的排版（按选中项与可用宽度缓存）。
     *
     * <p>这里**一个字都不许省**：用户要读到「哪件制品、缺什么、为什么」。宽度不够就折行，
     * 折行由 {@link ScreenSupport.Api#wrap} 一处实现（空格优先、切不开按字符硬断）。
     */
    private static List<String> detailLayout(
            ScreenSupport.Api api, Object font, List<LoadOutcomeModel.Row> rows, int maxWidth) {
        int row = rows.isEmpty() ? -1 : Math.min(selected, rows.size() - 1);
        Object report = LoadReportHandle.current();
        if (row == layoutRow && maxWidth == layoutWidth && rows.size() == layoutRows && report == layoutReport) {
            return layoutLines;
        }
        List<String> lines = detailLines(rows, api, font, maxWidth);
        layoutRow = row;
        layoutWidth = maxWidth;
        layoutRows = rows.size();
        layoutReport = report;
        layoutLines = lines;
        if (row >= 0) {
            LoadOutcomeModel.Row entry = rows.get(row);
            System.out.println("unimute ui mods detail artifact=" + entry.artifact()
                    + " status=" + entry.status() + " missing=" + entry.missing() + " lines=" + lines.size());
        }
        return lines;
    }

    /**
     * 右侧详情：名、加载器、状态、缺口逐条。
     *
     * <p>作者 / 模组 id / 模组版本这几样 {@code LoadReport} 现在不携带，这里照实写出来并打码，
     * 不拿制品文件名冒充模组名，也不留空让玩家以为「没有」。
     */
    private static List<String> detailLines(
            List<LoadOutcomeModel.Row> rows, ScreenSupport.Api api, Object font, int maxWidth) {
        if (rows.isEmpty()) {
            return api.wrap(font, "没有可显示的制品。详见界面下方的加载报告入口。", maxWidth);
        }
        LoadOutcomeModel.Row row = rows.get(Math.min(selected, rows.size() - 1));
        List<String> lines = new java.util.ArrayList<>();
        lines.addAll(api.wrap(font, "制品: " + row.artifact(), maxWidth));
        lines.addAll(api.wrap(font, "加载器: " + row.loader(), maxWidth));
        lines.addAll(api.wrap(font, "状态: " + row.status(), maxWidth));
        lines.addAll(api.wrap(font, "作者/模组id/版本: 报告未携带（" + FIELD_UNKNOWN + "）", maxWidth));
        if (!row.missing().isBlank()) {
            lines.addAll(api.wrap(font, "缺口:", maxWidth));
            lines.addAll(api.wrap(font, "  " + row.missing(), maxWidth));
        }
        return lines;
    }

    /** 预编译屏幕类的全名：在宿主 jar 里，点击时只 findClass + new。 */
    private static final String VIEW = "dev.unimute.host.builtin.ModsScreenView";
}
