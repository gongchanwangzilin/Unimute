package dev.unimute.host.builtin;

import dev.unimute.failure.HostCodes;
import dev.unimute.failure.LoadReport;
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
 * {@link HostCodes#UI_MODS_FIELD_UNKNOWN}。这些字段要进屏幕，先得进 {@code LoadReport} 的模型，那是 L1 的路径。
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

    /** 屏打不开时台账行的前缀（验收按这一整行数，别改措辞）。 */


    static final String UNAVAILABLE_LEDGER = "unimute ui mods-screen unavailable";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String SCREEN = "net.minecraft.class_437";
    private static final String TEXT = "net.minecraft.class_2561";

    /**
     * 左列一行的高度：两行文字（名字 + 版本/加载器）。
     *
     * <p>Forge 的 {@code ModListWidget$ModEntry} 就是两行（displayName 一行、版本/描述一行），
     * 单行 22 会把两行糊在一起；这里 30 = 字体行高(9) * 2 + 上下各 6。
     */
    private static final int ROW_HEIGHT = 30;

    /** 滚动一步几行（滚轮一格）。 */
    private static final int SCROLL_LINES = 3;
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
    private static final String FOOTER_TEXT =
            "Source: this launch's load report (same object as unimute-report.json) · "
                    + "Config unavailable: this loader has no per-mod config model yet";

    /**
     * 详情的分节规则：按码前缀归桶。一件 create 的详情能排到上千行，整块给玩家等于没给——
     * 玩家要的是「先看入口点那一段」。
     */
    private static final String[][] SECTION_RULES = {
        {"入口点", "ENTRYPOINT_", "ENTRYPOINTS_"},
        {"注入", "MIXIN_", "INJECT_", "SLICE_"},
        {"注册与事件", "REGISTRY_", "REGISTER_", "EVENT_"},
        {"能力缺口", "GAP_", "UNSUPPORTED_", "UNMAPPED_", "CAPABILITY_"},
    };

    /** 兜底那一节：码不在上面的族里（含「无码」）。 */
    private static final String OTHER_SECTION = "其它";

    /** 当前选中的条目（屏幕关闭后保留，重新打开还在原来那一行）。 */
    /** 当前选中项：{@code -1} = 报告摘要（左列第一项），{@code >=0} = 第几件制品。 */
    private static int selected = -1;

    /** 详情的第一行可见行（分页用）与该屏能显示几行。 */
    private static int scroll;

    /**
     * 左列滚到第几件（0 = 第一件在最上面）。
     *
     * <p>Forge 的列表是 {@code ObjectSelectionList}，装不下时自己滚；我们左列是真按钮（点击由原版派发），
     * 所以滚一步就把那一屏的行重建一遍。{@code ROW_HEIGHT} 是 30，一屏十几行，45 件制品必然要滚。
     */
    private static int listOffset;

    /** 左列一屏放得下几件（{@code initScreen} 算，滚轮与绘制都要它）。 */
    private static int listWindow;

    /** 当前这一屏的实例：滚轮要重建控件，而 {@code mouseScrolled} 手里只有坐标。 */
    private static Object openScreen;
    private static int visibleRows = 1;

    /** 当前选中项的分节起点、节名与节行数（分节跳转与证据行读它们）。 */
    private static int[] sectionStarts = new int[0];
    private static String[] sectionNames = new String[0];
    private static int[] sectionLines = new int[0];

    private static boolean searchReported;

    private ModsScreen() {}

    /** 上一次打开的行数：{@code -1} 表示没打开成（自证开关与点击日志读它，不另算一遍）。 */
    private static int lastOpenedRows = -1;

    /** 上一次打不开时的码：没失败时为 null。 */
    private static String lastUnavailableCode;

    /** 行内省略前的全文与「这一行被省略了没有」：悬停提示读它们。 */
    private static String[] rowLabels = new String[0];
    private static boolean[] rowLabelsElided = new boolean[0];

    /** 每行的第二行文字（加载器 + 版本）：Forge 的 ModEntry 是两行，第二行就是这个位置。 */
    private static String[] rowSubtitles = new String[0];

    /** Config 不可用只报一次（每次打开屏都可能调 open，但同一句话不需要刷）。 */
    private static final java.util.concurrent.atomic.AtomicBoolean configReported =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * 搜索框里的文字（自绘，不用原版 {@code class_350}）。
     *
     * <p><b>为什么不用 {@code EditBox}</b>：这份编译期 jar 里 {@code class_350} 的取值成员被泛型擦成
     * {@code class_350$class_351}（{@code javap -s method_25334 → ()Lnet/minecraft/class_350$class_351;}），
     * 拿不到一个能坐实的「返回 String」的名字。猜名字的后果是运行期 {@code NoSuchMethodError}，
     * 而它发生在我们看不到的玩家机器上。所以这里自己收字符：{@code Element#method_25400}（{@code charTyped}）
     * → 本字段；过滤在 {@link #rows()} 一处生效。
     */
    private static String filter = "";

    /** 上一次真正重排时用的过滤串（变了才重建，与 Forge 的 {@code lastFilterText} 同一语义）。 */
    private static String lastFilterText = "";

    /** 左列排序方向：false = A-Z（报告原序），true = Z-A。 */
    private static boolean descending;

    /** 详情区总行数：滚轮要它和 {@link #visibleRows} 才知道边界（render 里写，mouseScrolled 里读）。 */
    private static int detailLineCount;

    /**
     * 详情行的排版缓存：选中项、可用宽度或**内容**变了才重算。
     *
     * <p>缓存键不许带「报告对象身份」——{@code LoadReportHandle.current()} 每帧可能给出不同的包装对象，
     * 那样缓存永远失效，于是每帧重折一次、每帧打一条日志（实测 90 秒 103 条同因）。键取内容。
     */
    private static int layoutRow = Integer.MIN_VALUE;
    private static int layoutWidth = -1;
    private static int layoutRows = -1;
    private static String layoutContent = "-";
    private static List<String> layoutLines = List.of();

    /** 同因日志的聚合状态：同一份排版整局只打一条，行尾 {@code repeat=N} 自证被压掉了多少条。 */
    private static String detailLoggedKey = "-";
    private static int detailRepeats;

    /** 版面几何那一行同样去重：几何没变就不再打。 */
    private static String geometryLoggedKey = "-";
    private static int geometryRepeats;

    /** 去重是否真在跑的自证计数：被压掉的条数只在关闭时汇总一行，不逐条刷。 */
    private static int detailSuppressed;
    private static int geometrySuppressed;
    private static int geometryPrinted;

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
        if (configReported.compareAndSet(false, true)) {
            System.out.println(HostCodes.UI_MODS_CONFIG_UNAVAILABLE + ": 本版没有「每个模组的配置模型」，"
                    + "所以底栏不提供 Config… 按钮（不装死按钮），说明写在底栏那行");
        }
        try {
            ClassLoader host = HostLoaderHandle.get();
            Object screen = ScreenSupport.instantiate(host, VIEW, "模组");
            Object client = ScreenSupport.invoke(
                    ScreenSupport.method(ScreenSupport.load(host, CLIENT), "method_1551"), null);
            ScreenSupport.invoke(ScreenSupport.method(client.getClass(), "method_1507",
                    ScreenSupport.load(host, SCREEN)), client, screen);
            lastOpenedRows = rows().size();
            lastUnavailableCode = null;
            System.out.println("unimute ui mods screen opened rows=" + lastOpenedRows);
            // 一行可核的「屏幕真的开了、里面有几件」：件数与缺口件数取屏幕自己那一行的同一份摘要
            // （LoadReport#summary 是唯一合成点），并把那一行原文带上，读日志的人不必再猜屏上写了什么。
            // 缺口语义按屏幕的量词：这里是「有缺口的件数」（mods），不是「放弃的能力条数」（items）。
            String gaps = LoadReportHandle.current()
                    .map(report -> Integer.toString(report.summary().gaps()))
                    .orElse("UNKNOWN");
            System.out.println("mods-screen open=true screen=" + screen.getClass().getName()
                    + " mods=" + lastOpenedRows + " gaps=" + gaps
                    + " line=\"" + summaryLabel() + "\"");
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
        dev.unimute.host.HostBridge.recordGap(code, "Mods 屏", detail, dev.unimute.host.HostBridge.ATTRIBUTION_OURS);
        System.out.println(UNAVAILABLE_LEDGER + " code=" + code + " detail=" + detail);
        System.out.println("mods-screen open=false mods=0 gaps=UNKNOWN code=" + code);
    }

    /** 从我们自己的异常消息里取码（消息形如 {@code 码: 人话}）；没有码形就答 {@link HostCodes#UI_MODS_SCREEN_UNRESOLVED}。 */
    private static String codeOf(String detail) {
        int colon = detail.indexOf(':');
        String head = colon > 0 ? detail.substring(0, colon) : "";
        boolean shaped = !head.isBlank() && head.length() <= 48
                && head.chars().allMatch(value -> value == '_' || (value >= 'A' && value <= 'Z'));
        return shaped ? head : HostCodes.UI_MODS_SCREEN_UNRESOLVED;
    }

    // ---- 生成类调用的三个入口（每个都只是一行转发） ----

    /** 生成类的 {@code init}：左列每件制品一个按钮，底部「完成」。标签按按钮宽度省略，全文留给悬停与详情。 */
    static void initScreen(Object screen) {
        openScreen = screen;
        buildWidgets(screen, true);
    }

    /**
     * 建这一屏的控件：摘要一行 + 制品一屏（从 {@link #listOffset} 起）+ 底栏三枚。
     *
     * <p>滚动时整批重建（先 {@code Screen#clearChildren}，中介名 {@code method_37067}），因为左列是真按钮：
     * 位置写在按钮自己的边界里，不重建就只能显示第一屏、而那几枚按钮还在原地——点了会打开错的制品，
     * 这比滚不动更坏。
     *
     * @param trace 是否打自证行；滚动重建不打，否则每滚一格刷一屏日志
     */
    private static void buildWidgets(Object screen, boolean trace) {
        List<LoadOutcomeModel.Row> rows = rows();
        ScreenSupport.Api api = ScreenSupport.api();
        Object font = ScreenSupport.field(screen, "field_22793");
        int height = ScreenSupport.intField(screen, "field_22790");
        int top = rowsTop(api, font);
        int room = visibleRows(top, height);
        listWindow = room;
        int count = Math.min(rows.size(), room);
        listOffset = Math.max(0, Math.min(listOffset, rows.size() - count));
        ScreenSupport.invoke(ScreenSupport.declaredMethod(screen.getClass(), "method_37067"), screen);
        // 第一行是报告摘要（进入这一屏先看到「进了多少 / 共多少 / 带缺口多少」），制品从第二行起。
        String summaryLabel = summaryLabel();
        ScreenSupport.addButton(screen, api.fit(font, summaryLabel, rowLabelWidth()), rowsLeft(), top,
                rowLabelWidth(), ROW_HEIGHT - 4, ModsScreen::selectSummary);
        rowLabels = new String[rows.size()];
        rowLabelsElided = new boolean[rows.size()];
        rowSubtitles = new String[rows.size()];
        for (int index = 0; index < rows.size(); index++) {
            LoadOutcomeModel.Row entry = rows.get(index);
            rowLabels[index] = entry.artifact();
            rowSubtitles[index] = subtitle(entry);
        }
        int widest = 0;
        for (int index = listOffset; index < listOffset + count; index++) {
            final int row = index;
            String fitted = api.fit(font, rowLabels[index], rowLabelWidth());
            rowLabelsElided[index] = !fitted.equals(rowLabels[index]);
            widest = Math.max(widest, api.fontWidth(font, rowLabels[index]));
            ScreenSupport.addButton(screen, fitted, rowsLeft(), rowTop(top, listOffset, index),
                    rowLabelWidth(), ROW_HEIGHT - 4, () -> select(row));
        }
        // 底部按钮按 Forge ModListScreen.init() 的排法：Done 在最左那一块（Forge: dimensions(listWidth+6,
        // height-26, 200, 20)），其余动作排在它右边。文案用英文（门面默认英文）。
        // 排序按钮贴左列表头右上角：文案就是**当前**方向（点一下换向），与 Forge 的排序控件同一语义。
        ScreenSupport.addButton(screen, descending ? "Z-A" : "A-Z",
                listPanelRight() - 46, PADDING - 4, 44, 16, ModsScreen::toggleSort);
        ScreenSupport.addButton(screen, "Done", listPanelLeft() + 6, height - 26, 120, 20,
                ModsScreen::closeScreen);
        ScreenSupport.addButton(screen, "Open Folder", listPanelLeft() + 132, height - 26, 120, 20,
                ModsScreen::openModsFolder);
        listOverflow = rows.size() - count;
        if (!trace) {
            return;
        }
        if (listOverflow > 0) {
            System.out.println(HostCodes.UI_MODS_LIST_OVERFLOW + ": shown=" + count + " total=" + rows.size()
                    + " not_listed=" + listOverflow + " window=" + room
                    + " reason=左列一屏只放得下 " + room + " 行；滚轮可继续往下看");
        }
        System.out.println("unimute ui mods screen init rows=" + rows.size() + " shown=" + count
                + " selected=" + selected + " elided=" + countElided()
                + " rowWidth=" + rowLabelWidth() + " maxRowLabelWidth=" + widest
                + " counts=[" + summaryLabel + "]");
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
        api.draw(graphics, font, filter.isEmpty() ? "Search… (type to filter)" : "Search: " + filter + "_",
                listPanelLeft() + PADDING, PADDING,
                HEADLINE_COLOR);
        api.draw(graphics, font, detailHeadline(rows, detailLayout(api, font, rows, detailTextWidth).size()),
                detailTextLeft, PADDING, HEADLINE_COLOR);
        if (rows.isEmpty()) {
            api.draw(graphics, font, "Nothing was loaded (see report)", listPanelLeft() + PADDING,
                    rowsTop(api, font), TEXT_COLOR);
        }
        drawSubtitles(api, font, graphics, rows, height, bottom);
        drawListScrollbar(api, graphics, rows.size(), rowsTop(api, font), bottom);
        int below = Math.max(0, rows.size() - listOffset - listWindow);
        if (below > 0 || listOffset > 0) {
            // 看得见才算不静默：玩家必须知道左列不是全部，也要知道上面还有。
            StringBuilder notice = new StringBuilder();
            if (listOffset > 0) {
                notice.append('^').append(listOffset).append(" above");
            }
            if (below > 0) {
                if (notice.length() > 0) {
                    notice.append("  ");
                }
                notice.append('v').append(below).append(" below");
            }
            // 提示画在「最后一条看得见的行」的下一格：同一个 rowTop 算，别在这里再写一遍乘法。
            int noticeY = Math.min(bottom - PADDING - api.fontHeight(font),
                    rowTop(rowsTop(api, font), listOffset, listOffset + listWindow));
            api.draw(graphics, font, notice.toString(), listPanelLeft() + PADDING, noticeY, FOOTER_COLOR);
        }

        // 详情区：有下界。底栏那行「自己叠字」的真因就是这里没有下界——缺口多了以后，
        // 详情行一路画到窗口底部，正好落在底栏那句上。
        List<String> detail = detailLayout(api, font, rows, detailTextWidth);
        int detailTop = rowsTop(api, font);
        int detailBottom = bottom - PADDING;
        visibleRows = Math.max(1, (detailBottom - detailTop) / pitch);
        clampScroll(detail.size());
        detailLineCount = detail.size();
        reportDetailOverflow(rows, detail.size(), pitch);
        // 自测动作在这里跑：跳节要 sectionStarts，翻页要 visibleRows 与总行数，三者此刻都已是本帧的值。
        runSelfTestActions();
        api.scissorOn(graphics, detailTextLeft, detailTop, detailRight - PADDING, detailBottom);
        int y = detailTop;
        for (int index = scroll; index < detail.size() && index < scroll + visibleRows; index++) {
            api.draw(graphics, font, detail.get(index), detailTextLeft, y, TEXT_COLOR);
            y += pitch;
        }
        api.scissorOff(graphics);
        // 滚动条（Forge 的 ObjectSelectionList / ScrollPanel 都自带一条）：让「还有下文」在界面上有形状。
        drawScrollbar(api, graphics, detail.size(), detailTop, detailBottom, detailRight);
        reportGeometry(api, font, width, height, rows.size(), pitch, detailTextLeft, detailTextWidth, detail);

        int footerTop = height - FOOTER_HEIGHT;
        api.fill(graphics, listPanelLeft(), footerTop, detailRight, height - PADDING, PANEL_COLOR);
        api.scissorOn(graphics, listPanelLeft() + PADDING, footerTop + 2, detailRight - PADDING, height - PADDING);
        int footerY = footerTop + 6;
        for (String line : LoadOutcomeModel.wrap(FOOTER_TEXT, api.measurer(font), detailRight - listPanelLeft() - PADDING * 2)) {
            api.draw(graphics, font, line, listPanelLeft() + PADDING, footerY, FOOTER_COLOR);
            footerY += pitch;
        }
        api.scissorOff(graphics);

        tooltip(api, font, graphics, width, height, mouseX, mouseY, pitch);
    }

    /**
     * 详情区右侧的滚动条：轨道 + 滑块，比例按 {@code visibleRows / 总行数}，位置按 {@code scroll}。
     *
     * <p>没有它，「一屏看不全」在界面上就没有任何形状，玩家会以为列表就这么点。这不是装饰：
     * 它与 {@link HostCodes#UI_MODS_DETAIL_OVERFLOW} 那条码是同一件事的两个出口（看得见 / 数得清）。
     */
    private static void drawScrollbar(ScreenSupport.Api api, Object graphics, int lines,
                                      int top, int bottom, int right) {
        if (lines <= visibleRows || bottom <= top) {
            return;
        }
        int trackX = right - 4;
        int span = bottom - top;
        api.fill(graphics, trackX, top, trackX + 4, bottom, 0x40FFFFFF);
        int thumb = Math.max(8, span * visibleRows / lines);
        int maxScroll = Math.max(1, lines - visibleRows);
        int offset = (span - thumb) * Math.min(scroll, maxScroll) / maxScroll;
        api.fill(graphics, trackX, top + offset, trackX + 4, top + offset + thumb, 0xC0FFFFFF);
    }

    /**
     * 左列自己的滚动条：一屏放不下时，「还有几件」在界面上要有形状（Forge 的列表也带一条）。
     *
     * <p>与详情那条分开写，是因为两者的位置与比例来源不同：详情按行数与 {@link #visibleRows}，
     * 左列按制品件数与 {@link #listWindow}。
     */
    private static void drawListScrollbar(ScreenSupport.Api api, Object graphics, int total,
                                          int top, int bottom) {
        if (total <= listWindow || bottom <= top) {
            return;
        }
        int trackX = listPanelRight() - 4;
        int span = bottom - top;
        api.fill(graphics, trackX, top, trackX + 4, bottom, 0x40FFFFFF);
        int thumb = Math.max(8, span * listWindow / total);
        int maxOffset = Math.max(1, total - listWindow);
        int offset = (span - thumb) * Math.min(listOffset, maxOffset) / maxOffset;
        api.fill(graphics, trackX, top + offset, trackX + 4, top + offset + thumb, 0xC0FFFFFF);
    }

    /**
     * 详情一屏放不下时的一行码：**看得见 + 数得清**。
     *
     * <p>详情区是带裁剪盒的可滚动区，代码里没有「截断」这个动作，所以此前这一栏一个痕迹都没有：
     * 玩家一次只能看到一段，日志里和「全部显示完了」长得一样。这里在「放不下」时产出
     * {@link HostCodes#UI_MODS_DETAIL_OVERFLOW}，`LoadOutcomeModel.Row` 的标题里也写着当前是哪一段
     * （{@code lines a-b of N}），按 PageUp/PageDown 可继续读——缺口是「一屏看不全」，不是「丢了」。
     *
     * <p>每个 (制品, 行数, 一屏行数) 只打一次：每帧重排时重复打等于没有信息。
     */
    private static void reportDetailOverflow(List<LoadOutcomeModel.Row> rows, int lines, int pitch) {
        if (lines <= visibleRows || rows.isEmpty()) {
            return;
        }
        LoadOutcomeModel.Row row = rows.get(Math.min(selected, rows.size() - 1));
        String key = row.artifact() + "|" + lines + "|" + visibleRows;
        if (!reportedOverflow.add(key)) {
            return;
        }
        int first = scroll + 1;
        int last = Math.min(lines, scroll + visibleRows);
        System.out.println(HostCodes.UI_MODS_DETAIL_OVERFLOW + ": artifact=" + row.artifact()
                + " lines=" + lines + " visible=" + visibleRows + " pitch=" + pitch
                + " showing=" + first + "-" + last + " scroll=" + scroll
                + " keys=PageUp/PageDown；界面上标题写着这一段的行号区间");
    }

    /** 每个 (制品, 行数, 一屏行数) 只报一次。 */
    private static final java.util.Set<String> reportedOverflow = new java.util.HashSet<>();

    /** 左列一屏装不下、未被列出的件数（initScreen 写，render 画）。 */
    private static int listOverflow;

    /**
     * 版面几何的机器可读一行：**把「只能看图」的那部分换成能算的数**。
     *
     * <p>为什么要有它：验收人和实现者所在的模型路由都读不了图片，而版面缺陷恰恰只能看出来。
     * 这一行给出每块矩形、行距、以及详情每行的像素宽，于是三条判据都能算：
     * ①列表行宽上限（{@code rowWidth} 与 {@code maxRowLabelWidth}）；②详情每行宽都 ≤ {@code detailTextWidth}；
     * ③两个裁剪盒存在且不重叠（{@code scissorDetail} 在 {@code scissorFooter} 之上）。
     *
     * <p>几何没变就不再打；行尾 {@code repeat=N} 是「同一份几何被排过 N 次、只打了这一条」的自证。
     */
    private static void reportGeometry(ScreenSupport.Api api, Object font, int width, int height, int rows,
                                       int pitch, int detailTextLeft, int detailTextWidth, List<String> detail) {
        // 先去重再量宽度：量宽度是逐行反射调用，没变化时一帧都不该做。
        String key = width + "x" + height + "|rows=" + rows + "|pitch=" + pitch + "|detail=" + detail.size()
                + "|" + layoutContent;
        if (key.equals(geometryLoggedKey)) {
            geometryRepeats++;
            geometrySuppressed++;
            return;
        }
        int detailMax = 0;
        for (String line : detail) {
            detailMax = Math.max(detailMax, api.fontWidth(font, line));
        }
        int bottom = contentBottom(height);
        int footerTop = height - FOOTER_HEIGHT;
        int rowMax = 0;
        for (String label : rowLabels) {
            if (label != null) {
                rowMax = Math.max(rowMax, api.fontWidth(font, label));
            }
        }
        geometryPrinted++;
        System.out.println("unimute ui mods layout"
                + " list=[" + listPanelLeft() + "," + PADDING + "," + listPanelRight() + "," + bottom + "]"
                + " detail=[" + detailPanelLeft() + "," + PADDING + "," + (width - PADDING) + "," + bottom + "]"
                + " detailText=[" + detailTextLeft + "," + rowsTop(api, font) + "," + detailTextWidth + "]"
                + " rowsTop=" + rowsTop(api, font)
                + " rowWidth=" + rowLabelWidth()
                + " maxRowLabelWidth=" + rowMax
                + " lineHeight=" + pitch
                + " footer=[" + listPanelLeft() + "," + footerTop + "," + (width - PADDING) + ","
                + (height - PADDING) + "]"
                + " scissor=detail[" + detailTextLeft + "," + rowsTop(api, font) + ","
                + (width - PADDING * 2) + "," + (bottom - PADDING) + "]"
                + ",footer[" + (listPanelLeft() + PADDING) + "," + (footerTop + 2) + ","
                + (width - PADDING * 2) + "," + (height - PADDING) + "]"
                + " detailLines=" + detail.size()
                + " detailMaxLineWidth=" + detailMax
                + " visibleRows=" + visibleRows
                + " sectionLines=[" + sectionEvidence() + "]"
                + " repeat=" + (geometryRepeats + 1));
        geometryLoggedKey = key;
        geometryRepeats = 0;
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

    /**
     * 一屏能放几行：建按钮、画副标题、悬停命中**共用这一份**。
     *
     * <p>此前这三处各自写了一遍 {@code (contentBottom(height) - top) / ROW_HEIGHT - 1}：
     * 三份同源的算式只要有一处跟另一处不同步，就出现「按钮画在这里、悬停命中在那里」。
     * 去掉摘要行那一格（{@code - 1}），因为摘要占的是第一行。
     */
    static int visibleRows(int listTop, int height) {
        return Math.max(0, (contentBottom(height) - listTop) / ROW_HEIGHT - 1);
    }

    /**
     * 第 {@code index} 行的上边界：**唯一一处**算「某一行画在哪儿」。
     *
     * <p>行号是全局的（{@code 0..rows.size()-1}），画出来的是第 {@code index - listOffset + 1} 格：
     * {@code + 1} 是摘要那一行，{@code - listOffset} 是滚动偏移。绘制、命中、悬停提示全部调它，
     * 谁再自己乘一遍 {@code ROW_HEIGHT}，就与这里分叉——真实事故是悬停显示**别的模组**的名字。
     */
    static int rowTop(int listTop, int listOffset, int index) {
        return listTop + (index - listOffset + 1) * ROW_HEIGHT;
    }

    /**
     * 鼠标纵坐标落在哪一行（全局行号）；不在任何一行上时返回 {@code -1}。
     *
     * <p>判据与 {@link #rowTop} 严格互逆：对任意可见行 {@code i}，
     * {@code rowIndexAt(top, offset, visible, rowTop(top, offset, i) + ROW_HEIGHT / 2) == i}。
     * 摘要行与窗口外的行一律返回 {@code -1}——「没有悬停在行上」是一个明确的值，不是第 0 行。
     *
     * @param visibleRows 这一屏画了几行（{@link #visibleRows}）；窗口外的行不许被命中
     */
    static int rowIndexAt(int listTop, int listOffset, int visibleRows, int mouseY) {
        int slot = (mouseY - listTop) / ROW_HEIGHT - 1;
        if (slot < 0 || slot >= visibleRows) {
            return -1;
        }
        return listOffset + slot;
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
        // 命中与绘制共用同一份几何：这里曾经自己按 (mouseY - top) / ROW_HEIGHT 直接索引，
        // 于是不滚动就错一行、滚动后偏差累加——悬停显示的是**别的模组**的名字。
        int index = rowIndexAt(top, listOffset, visibleRows(top, height), mouseY);
        if (index < 0 || index >= rowLabels.length || index >= rowLabelsElided.length
                || !rowLabelsElided[index]) {
            return;
        }
        List<String> lines = LoadOutcomeModel.wrap(rowLabels[index], api.measurer(font), Math.max(40, width - PADDING * 4));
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

    /** 左列第一项：报告摘要。 */
    private static void selectSummary() {
        selected = -1;
        System.out.println("unimute ui mods select summary " + LoadOutcomeModel.from(LoadReportHandle.current()).headline());
    }

    /**
     * 左列第一行的文案：{@code Mods: <loaded>/<total> (gaps: N)}，与详情、启动摘要、报告文件同源。
     *
     * <p>数字从 {@link LoadReport#summary()} 转发（那一处是唯一合成点），本类不二次计算；
     * 报告对象还没发布时整行写 {@code UNKNOWN}，不写 {@code 0/0}——那是「什么都没少」的假话。
     *
     * <p>这一行**不随搜索过滤变化**：它写的是这次加载的全体。真实形态是玩家筛完只剩一件，
     * 屏幕若写成「1/15」会让人以为只加载了一件。
     */
    private static String summaryLabel() {
        return LoadReportHandle.current()
                .map(report -> LoadOutcomeModel.countsLine(report.summary()))
                .orElseGet(LoadOutcomeModel::countsLineUnavailable);
    }

    private static void select(int row) {
        selected = row;
        scroll = 0;
        System.out.println("unimute ui mods select row=" + row + " artifact=" + rows().get(row).artifact());
    }

    private static void closeScreen() {
        // 同因聚合的自证：整局被打过几条、被压掉几条。没有这一行，「去重在跑」就只是自述。
        System.out.println("unimute ui mods log aggregate detailRepeats=" + detailSuppressed
                + " geometryRepeats=" + geometrySuppressed + " geometryPrinted=" + geometryPrinted);
        ScreenSupport.returnToTitle();
    }

    /**
     * 左列的条目：报告里的顺序（按制品名升序），再按本屏当前的排序方向倒过来。
     *
     * <p>Forge 的 {@code ModListScreen} 有 {@code SortType}（A-Z / Z-A）与 {@code resortMods}；
     * 我们只做这两档，因为玩家对「按名字排」的肌肉记忆就是这两档。排序键与报告同源（制品名），
     * 不另造一份索引。
     */
    private static List<LoadOutcomeModel.Row> rows() {
        List<LoadOutcomeModel.Row> rows = new java.util.ArrayList<>();
        String needle = filter.toLowerCase(java.util.Locale.ROOT);
        for (LoadOutcomeModel.Row row : LoadOutcomeModel.from(LoadReportHandle.current()).rows()) {
            if (needle.isEmpty() || row.artifact().toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                rows.add(row);
            }
        }
        if (!descending) {
            return List.copyOf(rows);
        }
        List<LoadOutcomeModel.Row> reversed = new java.util.ArrayList<>(rows);
        java.util.Collections.reverse(reversed);
        return List.copyOf(reversed);
    }

    /** 左列一行的标签：制品名 + 状态。状态列就是「我们只多出来的一栏」。 */
    private static String label(LoadOutcomeModel.Row row) {
        return row.artifact() + "  [" + row.status() + "]";
    }

    /** 详情标题：制品 + 状态，必要时带上「第几行 / 共几行」，玩家至少知道自己在哪一段。 */
    private static String detailHeadline(List<LoadOutcomeModel.Row> rows, int totalLines) {
        if (rows.isEmpty()) {
            return "Load report";
        }
        if (selected < 0 || rows.isEmpty()) {
            return "Load report — summary";
        }
        LoadOutcomeModel.Row row = rows.get(Math.min(selected, rows.size() - 1));
        String headline = row.artifact() + " — " + row.status();
        if (totalLines <= visibleRows) {
            return headline;
        }
        int first = scroll + 1;
        int last = Math.min(totalLines, scroll + visibleRows);
        return headline + "  (lines " + first + "-" + last + " of " + totalLines + ", PageUp/PageDown)";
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
        String content = contentKey(rows, row, maxWidth);
        if (row == layoutRow && maxWidth == layoutWidth && rows.size() == layoutRows
                && content.equals(layoutContent)) {
            detailRepeats++;
            detailSuppressed++;
            return layoutLines;
        }
        resetSections();
        List<String> lines = detailLines(rows, api, font, maxWidth);
        clampScroll(lines.size());
        layoutRow = row;
        layoutWidth = maxWidth;
        layoutRows = rows.size();
        layoutContent = content;
        layoutLines = lines;
        if (!content.equals(detailLoggedKey)) {
            LoadOutcomeModel.Row entry = row < 0 ? null : rows.get(row);
            System.out.println("unimute ui mods detail artifact=" + (entry == null ? "-" : entry.artifact())
                    + " status=" + (entry == null ? "-" : entry.status())
                    + " missing=" + (entry == null ? "-" : entry.missing())
                    + " lines=" + lines.size() + " repeat=" + (detailRepeats + 1));
            detailLoggedKey = content;
            detailRepeats = 0;
        }
        return lines;
    }

    /** 排版内容键：内容一样就不再重算、不再重打日志。 */
    private static String contentKey(List<LoadOutcomeModel.Row> rows, int row, int maxWidth) {
        if (row < 0) {
            return "empty|" + maxWidth + "|" + rows.size();
        }
        LoadOutcomeModel.Row entry = rows.get(row);
        return entry.artifact() + "|" + entry.loader() + "|" + entry.status() + "|" + entry.missing()
                + "|" + maxWidth + "|" + rows.size();
    }

    /**
     * 右侧详情：名、加载器、状态、身份三栏、缺口逐条。
     *
     * <p><b>身份三栏（Mod id / Version / Authors）逐栏判断，不写死。</b>`LoadReport.Identity` 里三样各带
     * 自己的状态：有值就显示原值；没有（空串、{@code UNKNOWN}、或作者列表为空）就写「报告未携带」，
     * 并且**逐 (制品, 字段) 打一次** {@link HostCodes#UI_MODS_FIELD_UNKNOWN}——一个字段一行，
     * 日志里能直接数出「哪件制品的哪一栏没拿到」。
     *
     * <p>此前这一行是常量字符串：报告明明带了 id/版本/作者，屏幕也照写「未携带」，码还是无条件打的。
     * 既漏报（该显示的没显示）也误报（该打码的字段没分辨）。
     */
    private static List<String> detailLines(
            List<LoadOutcomeModel.Row> rows, ScreenSupport.Api api, Object font, int maxWidth) {
        if (selected < 0) {
            return summaryLines(api, font, maxWidth);
        }
        if (rows.isEmpty()) {
            return LoadOutcomeModel.wrap("Nothing was loaded for this launch.", api.measurer(font), maxWidth);
        }
        LoadOutcomeModel.Row row = rows.get(Math.min(selected, rows.size() - 1));
        List<String> lines = new java.util.ArrayList<>();
        lines.addAll(LoadOutcomeModel.wrap("Artifact: " + row.artifact(), api.measurer(font), maxWidth));
        lines.addAll(LoadOutcomeModel.wrap("Loader: " + row.loader(), api.measurer(font), maxWidth));
        lines.addAll(LoadOutcomeModel.wrap("Status: " + row.status(), api.measurer(font), maxWidth));
        lines.addAll(identityLines(row, api, font, maxWidth));
        if (row.losses().isEmpty()) {
            return lines;
        }
        // 分节：一件 create 的详情能有上千行，整块摊开等于没有详情。按码前缀归桶，每节带条数与小标题；
        // 玩家可以用数字键跳到第 N 节（见 keyPressed），PageUp/PageDown 翻页。
        List<String> names = new java.util.ArrayList<>();
        List<Integer> starts = new java.util.ArrayList<>();
        List<Integer> counts = new java.util.ArrayList<>();
        List<String> loss = new java.util.ArrayList<>();
        for (String name : sectionOrder(row.losses())) {
            List<String> ofSection = new java.util.ArrayList<>();
            for (String entry : row.losses()) {
                if (sectionOf(entry).equals(name)) {
                    ofSection.add(entry);
                }
            }
            names.add(name);
            counts.add(ofSection.size());
            starts.add(lines.size());
            lines.addAll(LoadOutcomeModel.wrap("== " + name + "（" + ofSection.size() + " 条）==",
                    api.measurer(font), maxWidth));
            for (String entry : ofSection) {
                loss.clear();
                loss.addAll(LoadOutcomeModel.wrap("  " + entry, api.measurer(font), maxWidth));
                lines.addAll(loss);
            }
        }
        sectionNames = names.toArray(new String[0]);
        sectionStarts = starts.stream().mapToInt(Integer::intValue).toArray();
        sectionLines = counts.stream().mapToInt(Integer::intValue).toArray();
        return lines;
    }

    /**
     * 报告摘要（左列第一项）：进了多少件、带缺口多少、拒了多少，以及**逐条拒的理由码**。
     *
     * <p>与制品详情读的是同一个对象（{@link LoadOutcomeModel} ← {@code LoadReportHandle} ← 落盘那份），
     * 所以「屏幕说 3 件、文件里 5 件」这类分叉在这里不可能发生。被拒的每件都带码——只有名字等于让人
     * 自己去翻 json。
     */
    /**
     * 禁用清单那几行：件数 + 清单路径 + 读不出来时的码。
     *
     * <p>读失败必须说话（带 {@link HostCodes#UI_LOAD_REPORT_UNREADABLE}），不许显示成「没有禁用」——
     * 「清单不在」与「清单坏了」对玩家的动作完全不同：前者什么都不用做，后者要去交报告。
     */
    private static List<String> disabledLines(
            java.nio.file.Path manifest, ScreenSupport.Api api, Object font, int maxWidth) {
        try {
            List<dev.unimute.report.ModListPage.Disabled> disabled =
                    dev.unimute.report.ModListPage.readManifest(manifest);
            if (disabled.isEmpty()) {
                return LoadOutcomeModel.wrap("Disabled for this launch: 0 artifact(s)", api.measurer(font), maxWidth);
            }
            return LoadOutcomeModel.wrap(
                    "Disabled for this launch: " + disabled.size() + " artifact(s) · recover: " + manifest,
                    api.measurer(font),
                    maxWidth);
        } catch (java.io.IOException unreadable) {
            return reportDefect(HostCodes.UI_LOAD_REPORT_UNREADABLE,
                    "禁用清单 " + manifest + " 读不出来 —— " + unreadable.getMessage()
                            + "（屏幕这一格只能写不可用，不写「没有禁用」）", api, font, maxWidth);
        }
    }

    /**
     * 失败汇（SC002 认可的名字，见 {@code RuleScanner.SINK_NAMES}）：一行带码的日志 + 屏幕上那一格。
     *
     * <p>为什么必须有这个名字而不是「catch 里 return 一行文本」：扫描器判的是「这个 catch 有没有
     * 走审计过的失败出路」，只写屏幕不算——屏幕那一格玩家看得到，日志和人看不到。
     */
    private static List<String> reportDefect(
            String code, String detail, ScreenSupport.Api api, Object font, int maxWidth) {
        System.out.println(code + ": " + detail);
        return LoadOutcomeModel.wrap("Disabled list unreadable (" + code + "): " + detail,
                api.measurer(font), maxWidth);
    }

    private static List<String> summaryLines(ScreenSupport.Api api, Object font, int maxWidth) {
        LoadOutcomeModel model = LoadOutcomeModel.from(LoadReportHandle.current());
        List<String> lines = new java.util.ArrayList<>();
        // 与左列第一行读同一份数字（LoadReport.Summary 是唯一合成点）：这里只排版，不二次计算。
        java.util.Optional<LoadReport.Summary> counts = LoadReportHandle.current().map(LoadReport::summary);
        String loaded = counts.map(item -> item.loaded() + "/" + item.total()).orElse("UNKNOWN/UNKNOWN");
        lines.addAll(LoadOutcomeModel.wrap("Loaded: " + loaded + " artifact(s)",
                api.measurer(font), maxWidth));
        // 「有缺口的件数」与下面那条「放弃的能力条数」是两个量，各自写清标签，不共用一个名字。
        counts.ifPresent(item -> lines.addAll(LoadOutcomeModel.wrap(
                "Artifacts with gaps: " + item.gaps(), api.measurer(font), maxWidth)));
        lines.addAll(LoadOutcomeModel.wrap("Capabilities the loader could not apply: " + model.gaps(),
                api.measurer(font), maxWidth));
        lines.addAll(LoadOutcomeModel.wrap("Refused artifacts: " + model.refused(),
                api.measurer(font), maxWidth));
        if (model.unknown() > 0) {
            lines.addAll(LoadOutcomeModel.wrap("Could not be judged: " + model.unknown(),
                    api.measurer(font), maxWidth));
        }
        // 禁用清单：启动侧登记路径、这里只读。「禁用了但它还在跑」由 ModListPage 反证，
        // 屏幕上的数字与那份清单一同源——两处各数一遍就会出现「屏幕说 1 件、文件里 2 件」。
        if (LoadReportHandle.disabledManifest().isPresent()) {
            lines.addAll(disabledLines(LoadReportHandle.disabledManifest().get(), api, font, maxWidth));
        }
        for (LoadOutcomeModel.Row row : model.rows()) {
            if (row.losses().isEmpty()) {
                continue;
            }
            String head = row.status().startsWith("REFUSED") ? "Refused: " : "Gaps: ";
            lines.addAll(LoadOutcomeModel.wrap(head + row.artifact() + " — " + row.losses().size() + " item(s)",
                    api.measurer(font), maxWidth));
            for (String loss : row.losses()) {
                lines.addAll(LoadOutcomeModel.wrap("    " + loss, api.measurer(font), maxWidth));
            }
        }
        return lines;
    }

    /**
     * 身份三栏逐栏展开：有值显示原值，没有写「报告未携带」，并给每个缺失字段打一次码。
     *
     * <p>三栏的值只有一个来源：报告里的 {@code LoadReport.Identity}（由转换层给出）。
     * 本屏**不**去制品里解析——两处解析必然漂移，而且玩家看到的是屏幕，不是日志。
     */
    private static List<String> identityLines(
            LoadOutcomeModel.Row row, ScreenSupport.Api api, Object font, int maxWidth) {
        List<String> lines = new java.util.ArrayList<>();
        LoadReport.Identity identity = row.identity();
        lines.addAll(LoadOutcomeModel.wrap(
                "Mod id: " + orUncarried(identity.modId()), api.measurer(font), maxWidth));
        lines.addAll(LoadOutcomeModel.wrap(
                "Version: " + orUncarried(identity.modVersion()), api.measurer(font), maxWidth));
        lines.addAll(LoadOutcomeModel.wrap(
                "Authors: " + (identity.authors().isEmpty()
                        ? LoadOutcomeModel.UNCARRIED
                        : String.join(", ", identity.authors())), api.measurer(font), maxWidth));
        for (String field : row.unknownIdentityFields()) {
            String key = row.artifact() + "|" + field;
            if (reportedUnknownFields.add(key)) {
                System.out.println(HostCodes.UI_MODS_FIELD_UNKNOWN + ": artifact=" + row.artifact()
                        + " field=" + field + " identity=" + identity.describe()
                        + " code=" + identity.code() + "；屏幕上该栏写「" + LoadOutcomeModel.UNCARRIED + "」");
            }
        }
        return lines;
    }

    /** 身份字段没有值时的显示：一个明确的词，不是空白。 */
    private static String orUncarried(String value) {
        return value == null || value.isBlank() || LoadReport.Identity.UNKNOWN.equals(value)
                ? LoadOutcomeModel.UNCARRIED
                : value;
    }

    /** 每个 (制品, 字段) 只打一次：详情每帧重排，逐帧打等于没有信息。 */
    private static final java.util.Set<String> reportedUnknownFields = new java.util.HashSet<>();

    /**
     * 「Open Folder」：打开模组目录（Forge 那一枚是 {@code fml.menu.mods.openmodsfolder}）。
     *
     * <p>目录来自 {@code class_310#field_1697}（{@code Minecraft#runDirectory}，编译期 jar 里就是
     * {@code public final java.io.File}），有 {@code mods/} 就开 mods，没有就开游戏目录本身。
     *
     * <p>打开方式**优先外部进程、参数列表显式给出、不经过 shell**：Windows 用 {@code explorer.exe}、
     * macOS 用 {@code /usr/bin/open}、其余用 {@code xdg-open}。之所以不用 {@code java.awt.Desktop}：
     * ① Linux 上 AWT 往往根本没有桌面实现，而 {@code xdg-open} 在同一条机器上能成；
     * ② macOS 上从已经跑着 GLFW 的主线程碰 AWT/AppKit 正是 {@code -XStartOnFirstThread} 崩溃的常见来路。
     * 这条按钮只在客户端主线程上被点，两个后果都赔不起。
     *
     * <p>一个启动器都没有时**带码降级**：一行 {@link #HostCodes.UI_MODS_OPEN_FOLDER_UNAVAILABLE} 写清
     * 找的是哪个启动器、什么错，按钮留着但点了只打日志——静默无反应是最坏的形态。
     */
    private static void openModsFolder() {
        try {
            ClassLoader host = HostLoaderHandle.get();
            Object client = ScreenSupport.invoke(
                    ScreenSupport.method(ScreenSupport.load(host, CLIENT), "method_1551"), null);
            Object directory = ScreenSupport.field(client, "field_1697");
            if (!(directory instanceof java.io.File gameDir)) {
                refuseFolder("class_310#field_1697 不是 java.io.File，实际 "
                        + (directory == null ? "null" : directory.getClass().getName()));
                return;
            }
            java.io.File mods = new java.io.File(gameDir, "mods");
            java.io.File target = mods.isDirectory() ? mods : gameDir;
            openWithPlatformLauncher(target.toPath());
        } catch (RuntimeException failed) {
            // 这里只接运行期异常：`openWithPlatformLauncher` 自己把 IOException 收成了带码降级，
            // 再在 catch 里写 IOException 就是「try 体里永远不会抛」的编译错（Java 直接拒绝）。
            refuseFolder(String.valueOf(failed));
        }
    }

    /**
     * 按平台选一个目录启动器并启动它：命令与参数分开给，不拼字符串、不经过 shell。
     *
     * <p>路径原样作为一个参数传：含空格、中文、&amp; 的目录在这里不会被解释成别的东西。
     */
    private static void openWithPlatformLauncher(java.nio.file.Path directory) {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        List<String> command;
        // explorer.exe 成功时也常返回 1：它把请求交给正在跑的 shell 就退出了。拿它的退出码判「目录没打开」，
        // 等于给每一次成功的点击记一条失败。只有 /usr/bin/open 与 xdg-open 的退出码承载「打开成功与否」。
        boolean exitCodeMeaningful;
        if (os.startsWith("windows")) {
            command = List.of("explorer.exe", directory.toString());
            exitCodeMeaningful = false;
        } else if (os.startsWith("mac")) {
            command = List.of("/usr/bin/open", directory.toString());
            exitCodeMeaningful = true;
        } else {
            command = List.of("xdg-open", directory.toString());
            exitCodeMeaningful = true;
        }
        try {
            // 输出与错误都丢掉、只保留退出状态：不丢会被管道缓冲区卡住子进程，而阻塞的不是我们想要的信息。
            // 退出码非零意味着「启动器在，但没打开」（xdg-open 有装但没有文件管理器就是这么失败的），
            // 这条以前被整条丢掉——按钮什么都没发生，日志里却写着正常打开。异步观察，不在客户端主线程上等。
            Process started = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            System.out.println("unimute ui mods open-folder requested path=" + directory
                    + " launcher=" + command.get(0) + " os=" + os);
            started.onExit().thenAccept(finished -> {
                if (exitCodeMeaningful && finished.exitValue() != 0) {
                    refuseFolder("目录启动器 " + command.get(0) + " 以退出码 " + finished.exitValue()
                            + " 结束（os=" + os + "，目录没打开）");
                }
            });
        } catch (java.io.IOException absent) {
            refuseFolder("本机找不到目录启动器 " + command.get(0) + "（os=" + os + "，" + absent.getMessage() + "）");
        }
    }

    /** 打不开目录时的唯一出口：一行码 + 原因，不静默。 */
    private static void refuseFolder(String why) {
        System.out.println(HostCodes.UI_MODS_OPEN_FOLDER_UNAVAILABLE + ": " + why + "；按钮仍在，但这次没能打开目录");
    }

    /**
     * 排序方向切换：A-Z ⇄ Z-A，换向后重开这一屏（按钮与行是按顺序建的，必须重建）。
     *
     * <p>换向要留痕：玩家看到顺序变了、日志里也能查到是哪一次点击改的。
     */
    private static void toggleSort() {
        descending = !descending;
        System.out.println("unimute ui mods sort=" + (descending ? "Z-A" : "A-Z")
                + " reason=玩家点了左列表头的排序按钮，本次启动沿用这个方向");
        open();
    }

    /**
     * 字符输入：{@code Element#method_25400}（{@code charTyped}）转发进来。
     *
     * <p>可打印字符追加、退格删除；过滤串真的变了才重建这一屏（按钮是按过滤后的行建的），
     * 并打一行 {@code unimute ui mods filter=… matches=N}——「打了字却没反应」与「过滤后没有一行」
     * 在界面上长得一样，只有这一行能分开。
     *
     * @return 这一次输入是否被本屏消费
     */
    static boolean charTyped(char typed) {
        if (typed < ' ' || typed == 127) {
            return false;
        }
        if (typed > 127 && !searchReported) {
            // 这一版唯一真的收不到的形态：非 ASCII 字符。字库/语言资源未就绪，屏幕上它会成方框，
            // 匹配也只能按「字节包含」去比制品名——两种结果对玩家都是「打了字但没反应」，
            // 所以在这里说一次，而不是在打开屏时说「本版没有搜索框」（那是旧事实，会误导读日志的人）。
            searchReported = true;
            System.out.println(HostCodes.UI_MODS_SEARCH_UNSUPPORTED + ": 过滤串含非 ASCII 字符（U+"
                    + Integer.toHexString(typed).toUpperCase(java.util.Locale.ROOT)
                    + "），本版字库未就绪，屏幕上是方框、匹配只按字节包含");
        }
        String next = filter + typed;
        if (next.equalsIgnoreCase(filter)) {
            return false;
        }
        filter = next;
        applyFilter("typed");
        return true;
    }

    /** 退格：过滤串非空时删掉最后一个字符并重排。 */
    static boolean backspace() {
        if (filter.isEmpty()) {
            return false;
        }
        filter = filter.substring(0, filter.length() - 1);
        applyFilter("backspace");
        return true;
    }

    /** 过滤串变了：重建这一屏（行与按钮按新过滤建）并留一行可见的自证。 */
    private static void applyFilter(String how) {
        if (filter.equals(lastFilterText)) {
            return;
        }
        lastFilterText = filter;
        int matches = rows().size();
        System.out.println("unimute ui mods filter=" + (filter.isEmpty() ? "<empty>" : filter)
                + " matches=" + matches + " how=" + how
                + (matches == 0 ? " reason=没有任何制品的名字包含这个串" : ""));
        open();
    }

    /** 左列第二行：加载器 + 版本（报告没带版本就写「报告未携带」，不拿文件名冒充）。 */
    private static String subtitle(LoadOutcomeModel.Row row) {
        String version = row.identity().modVersion();
        String shown = version == null || version.isBlank() || LoadReport.Identity.UNKNOWN.equals(version)
                ? LoadOutcomeModel.UNCARRIED
                : version;
        return row.loader() + " · " + shown;
    }

    /**
     * 画左列每行的第二行文字（Forge 的 ModEntry 两行）。
     *
     * <p>为什么不把它塞进按钮文案：原版按钮只画一行、居中、不折行。第二行由我们画在同一个矩形里
     * （按钮 26 高、字 9 高），位置固定在第 16 像素，与按钮自己的居中标签错开。
     */
    private static void drawSubtitles(ScreenSupport.Api api, Object font, Object graphics,
                                      List<LoadOutcomeModel.Row> rows, int height, int bottom) {
        if (rowSubtitles.length == 0) {
            return;
        }
        int top = rowsTop(api, font);
        int room = visibleRows(top, height);
        int count = Math.max(0, Math.min(rowSubtitles.length - listOffset, room));
        api.scissorOn(graphics, listPanelLeft() + PADDING, top, listPanelRight() - PADDING, bottom);
        for (int index = listOffset; index < listOffset + count; index++) {
            api.draw(graphics, font, api.fit(font, rowSubtitles[index], rowLabelWidth()),
                    rowsLeft(), rowTop(top, listOffset, index) + 16, FOOTER_COLOR);
        }
        api.scissorOff(graphics);
    }

    /**
     * 滚轮：一格滚 {@link #SCROLL_LINES} 行。
     *
     * <p>Forge 的列表是 {@code ObjectSelectionList}，滚轮由原版处理；我们的详情与列表都在这一屏里自己画，
     * 所以必须自己接 {@code Element#method_25401}（{@code mouseScrolled}）——不接的话玩家滚不动，
     * 界面看起来就是「卡住了」，而日志里什么都没有。
     *
     * @return 这一次滚动是否被本屏消费
     */
    static boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (amount == 0.0) {
            return false;
        }
        if (inList(mouseX)) {
            return scrollList(amount);
        }
        int max = Math.max(0, detailLineCount - visibleRows);
        int step = amount > 0 ? -SCROLL_LINES : SCROLL_LINES;
        int before = scroll;
        scroll = Math.max(0, Math.min(max, scroll + step));
        if (scroll != before) {
            System.out.println("unimute ui mods scroll amount=" + amount + " from=" + before + " to=" + scroll
                    + " max=" + max + " visible=" + visibleRows + " lines=" + detailLineCount);
        }
        return scroll != before;
    }

    /** 光标是否落在左列：滚轮据此决定滚列表还是滚详情。 */
    private static boolean inList(double mouseX) {
        return mouseX >= listPanelLeft() && mouseX <= listPanelRight();
    }

    /**
     * 左列滚动：滚一格换 {@link #SCROLL_LINES} 件，然后整批重建控件。
     *
     * <p>重建而不是「只换文案」：左列的行是真按钮，位置写在按钮自己的边界里，
     * 不重建就只能显示第一屏的那几件——除此之外点的都是错的东西。
     */
    private static boolean scrollList(double amount) {
        int total = rows().size();
        int max = Math.max(0, total - listWindow);
        int step = amount > 0 ? -SCROLL_LINES : SCROLL_LINES;
        int before = listOffset;
        listOffset = Math.max(0, Math.min(max, listOffset + step));
        if (listOffset == before) {
            return false;
        }
        System.out.println("unimute ui mods list-scroll amount=" + amount + " from=" + before
                + " to=" + listOffset + " max=" + max + " total=" + total);
        if (openScreen != null) {
            buildWidgets(openScreen, false);
        }
        return true;
    }

    /** 一节的归属：码前缀命中哪一族就是哪一族，命中不了进「其它」（含「无码」）。 */
    static String sectionOf(String entry) {
        for (String[] rule : SECTION_RULES) {
            for (int index = 1; index < rule.length; index++) {
                if (entry.startsWith(rule[index])) {
                    return rule[0];
                }
            }
        }
        return OTHER_SECTION;
    }

    /**
     * 分节的显示顺序：按规则表，末尾接「其它」——**顺序固定**，两次打开同一件制品看到同一个顺序。
     *
     * <p>包可见是为了让用例能直接钉住段序与确定性；空输入给空列表（「没有缺口就不出节」也是判据）。
     */
    static List<String> sectionOrder(List<String> losses) {
        List<String> names = new java.util.ArrayList<>();
        for (String[] rule : SECTION_RULES) {
            for (String entry : losses) {
                if (rule[0].equals(sectionOf(entry)) && !names.contains(rule[0])) {
                    names.add(rule[0]);
                }
            }
        }
        for (String entry : losses) {
            if (OTHER_SECTION.equals(sectionOf(entry)) && !names.contains(OTHER_SECTION)) {
                names.add(OTHER_SECTION);
            }
        }
        return names;
    }

    /** 分节证据：{@code 入口点:312,注入:900}，验收按它核「分节真的切开了」。 */
    private static String sectionEvidence() {
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < sectionNames.length; index++) {
            if (index > 0) {
                text.append(',');
            }
            text.append(sectionNames[index]).append(':').append(sectionLines[index])
                    .append('@').append(sectionStarts[index]);
        }
        return text.toString();
    }

    private static void resetSections() {
        sectionStarts = new int[0];
        sectionNames = new String[0];
        sectionLines = new int[0];
    }

    /** 滚动位置必须夹在 [0, 总行数-1]：内容变短（换选中项、换宽度）时不许停在半空。 */
    private static void clampScroll(int total) {
        scroll = Math.max(0, Math.min(scroll, lastPage(total, visibleRows)));
    }

    /** 自测动作队列：`-Dunimute.ui.selftest=mods,jump:2,page:down,end` 里 `mods` 之后的部分。 */
    private static String[] pendingActions;
    private static boolean actionsParsed;
    private static int actionsApplied;

    /**
     * 自测动作：把开关里 `mods,` 后面的动作逐个交给 {@link #keyPressed} ——**与玩家按同一个入口**。
     *
     * <p>为什么需要它：Windows 的前台锁让 `SetForegroundWindow` 静默失败，GLFW 收不到键盘事件，
     * 于是「分节能跳、翻页能翻」在启动里永远验不到。这里不伪造事件、不另写一份跳转逻辑，只调同一个函数。
     *
     * <p>在布局算好之后才跑（跳节要用到 `sectionStarts`），且整局只跑一次。
     */
    private static void runSelfTestActions() {
        if (actionsParsed) {
            return;
        }
        actionsParsed = true;
        String spec = System.getProperty(ModsButton.SELFTEST_PROPERTY, "");
        if (!spec.startsWith("mods")) {
            return;
        }
        String[] tokens = spec.split(",");
        java.util.List<String> actions = new java.util.ArrayList<>();
        for (int index = 1; index < tokens.length; index++) {
            String token = tokens[index].strip();
            if (!token.isEmpty()) {
                actions.add(token);
            }
        }
        if (actions.isEmpty()) {
            return;
        }
        pendingActions = actions.toArray(new String[0]);
        for (String action : pendingActions) {
            int keyCode = actionKeyCode(action);
            if (keyCode < 0) {
                // 认不出的动作必须点名，不许静默跳过——否则「自测跑过了」是一句没有内容的话。
                System.out.println("unimute ui mods selftest unknown-action=" + action);
                continue;
            }
            if (keyPressed(keyCode)) {
                actionsApplied++;
            }
        }
        System.out.println("unimute ui mods selftest actions=" + pendingActions.length
                + " applied=" + actionsApplied);
    }

    /** 动作名 → 键码（GLFW 数值）。认不出给 -1，由调用方点名。 */
    private static int actionKeyCode(String action) {
        if (action.startsWith("jump:")) {
            int section = singleDigit(action.substring("jump:".length()).strip());
            return section > 0 ? 48 + section : -1;
        }
        return switch (action) {
            case "page:down" -> 267;
            case "page:up" -> 266;
            case "home" -> 268;
            case "end" -> 269;
            default -> -1;
        };
    }

    /** 一位数字（1..9）→ 数值；别的形态给 -1。不抛异常，所以不需要一个沉默的 catch。 */
    private static int singleDigit(String text) {
        if (text.length() != 1) {
            return -1;
        }
        char digit = text.charAt(0);
        return digit >= '1' && digit <= '9' ? digit - '0' : -1;
    }

    /**
     * 详情区的按键：数字键跳节、PageUp/PageDown/Home/End 翻页。返回 {@code true} 表示这次按键我们吃掉了。
     *
     * <p>键码用 GLFW 的数值（{@code '1'..'9' = 49..57}、{@code PAGE_UP = 266}、{@code PAGE_DOWN = 267}、
     * {@code HOME = 268}、{@code END = 269}）——不引入任何原版常量类，屏幕类在被加载时不许再拉依赖。
     */
    static boolean keyPressed(int keyCode) {
        if (keyCode == 259) {
            return backspace();
        }
        if (keyCode >= 49 && keyCode <= 57) {
            int index = keyCode - 49;
            if (index < sectionStarts.length) {
                scroll = Math.max(0, Math.min(sectionStarts[index], lastPage(layoutLines.size(), visibleRows)));
                System.out.println("unimute ui mods jump section=" + sectionNames[index]
                        + " line=" + scroll + " total=" + layoutLines.size());
                return true;
            }
            return false;
        }
        int total = layoutLines.size();
        int next = scrollFor(keyCode, scroll, visibleRows, total);
        if (next < 0) {
            return false;
        }
        scroll = next;
        System.out.println("unimute ui mods scroll first=" + scroll + " total=" + total
                + " visible=" + visibleRows + " lastPage=" + lastPage(total, visibleRows)
                + " key=" + keyCode);
        return true;
    }

    /** 最后一页的首行：{@code total - visible}（不足一屏就是 0）。 */
    static int lastPage(int total, int visible) {
        return Math.max(0, total - Math.max(1, visible));
    }

    /**
     * 翻页算术（纯函数，用例直接钉）：返回新的**首行下标**，认不出的键返回 {@code -1}。
     *
     * <p>首行永远夹在 {@code [0, lastPage]} 里——翻到「最后一页」而不是「最后一行」，
     * 否则末页只剩一行字，屏幕看着像坏了。
     *
     * @param keyCode 266=PageUp、267=PageDown、268=Home、269=End
     * @param current 当前首行
     * @param visible 一屏能放几行
     * @param total   总行数
     */
    static int scrollFor(int keyCode, int current, int visible, int total) {
        int last = lastPage(total, visible);
        int page = Math.max(1, visible - 1);
        // 「不认识的键」与「算出来是负的首行」是两件事：前者交回原版，后者夹到 0。
        // 共用一个负数当哨兵，PageUp 到头那次就会被当成「这个键我们不处理」。
        int next = switch (keyCode) {
            case 266 -> current - page;
            case 267 -> current + page;
            case 268 -> 0;
            case 269 -> last;
            default -> Integer.MIN_VALUE;
        };
        return next == Integer.MIN_VALUE ? -1 : Math.max(0, Math.min(next, last));
    }

    /** 预编译屏幕类的全名：在宿主 jar 里，点击时只 findClass + new。 */
    private static final String VIEW = "dev.unimute.host.builtin.ModsScreenView";
}
