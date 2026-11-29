package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.builtin.ModsButton;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「把原版第三行劈成两半」的锚点判据：**认控件，不认空地**。
 *
 * <p>判据有三档，三档各有一次真实事故背书：
 *
 * <ol>
 *   <li><b>文案命中</b>：标题屏子控件里有 {@code getMessage().getString()} 含 {@code Realms} 的按钮时，
 *       就是它。品牌名在中文客户端也是 {@code Minecraft Realms}，所以这一档不依赖语言；</li>
 *   <li><b>第三行兜底</b>：文案不命中（换了构建、换了一屏）时按 {@code y} 分组取从上往下第三行，
 *       且该行只有一个按钮才算数——「单人格」这一行劈开不会碰到第二个按钮；</li>
 *   <li><b>都不成</b>：不许自己找块空地浮一个按钮（玩家原话是「平分」，浮上去就是突兀），
 *       要带码失败、并把这一屏所有按钮的文案与 {@code y} 列出来——下次有这些字面量就不用再猜。</li>
 * </ol>
 *
 * <p>夹具给出的是**真形态**：{@code class_442} 继承 {@code class_437}，子控件表由父类的
 * {@code method_25396()} 交出 {@code java.util.List}，列表里的 {@code class_4185} 有几何字段与文案。
 * 上一版夹具连 {@code children()} 都没声明，于是它「验过」的只是「屏幕没有子控件表时会失败」，
 * 而那条判据第二档永远走不到——**夹具缺一格，等于那一格从没被验过**。
 */
class ModsButtonSplitAnchorTest {

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String SCREEN = "net.minecraft.class_437";
    private static final String TITLE = "net.minecraft.class_442";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String BUTTON = "net.minecraft.class_4185";
    private static final String BUILDER = "net.minecraft.class_4185$class_4242";
    private static final String PRESS_ACTION = "net.minecraft.class_4185$class_4241";
    private static final String ELEMENT = "net.minecraft.class_364";
    /** 文本接口的实现类：**自己声明 getString** 的是基类，接口/实现类不声明——真实形态就是这样。 */
    private static final String TEXT_IMPL = "net.minecraft.class_5250";

    @AfterEach
    void clearState() {
        HostBridge.reset();
        HostLoaderHandle.reset();
    }

    /** 一个按钮的样子：文案 + 几何。几何是从控件身上读回来的，所以夹具里的值就是期望行里的数。 */
    private record Spec(String text, int x, int y, int width, int height) {}

    /**
     * 正向（文案档）：子控件里有一个 {@code Minecraft Realms}，锚点就是它，比值就是它的实测几何。
     *
     * <p>{@code split=100+100} 出自分半算法本身，{@code anchor=Realms} 是「走了哪一档」的证据——
     * 只印坐标的话，「按文案找到」与「按第三行猜中」在日志里长得一模一样。
     */
    @Test
    void realmsTextDecidesTheAnchor(@TempDir Path directory) throws Exception {
        String stdout = install(directory, List.of(
                new Spec("单人游戏", 100, 80, 200, 20),
                new Spec("Minecraft Realms", 100, 180, 200, 20)));

        assertTrue(stdout.contains("unimute ui install screen=" + TITLE + " children_before=2"),
                "装之前要印出这一屏本来有多少子控件，否则「装没装进这块屏」在日志里看不出来: " + stdout);
        assertTrue(stdout.contains("unimute ui mods button row=realms split=100+100 anchor=Realms"
                        + " x=100 y=180 h=20 anchor_x=200"),
                "锚点必须按文案命中，并印出实测几何与走了哪一档: " + stdout);
        assertTrue(stdout.contains("unimute ui button label=Mods children_after=3"),
                "装完之后子控件表必须真的多一个——这一格要是 2，按钮只是被建出来、没进屏幕: " + stdout);
        assertEquals(List.of(), HostBridge.gaps(), "锚点命中就不该有缺口: " + HostBridge.gaps());
    }

    /**
     * 正向（第三行档）：没有任何文案含 {@code Realms} 时按行取——第三行只有一个按钮，就是它。
     *
     * <p>两行的行故意各放两个按钮：只有第三行是「单独一格」，劈开才不会碰到旁边的按钮。
     */
    @Test
    void thirdRowIsTheAnchorWhenNoTextMatches(@TempDir Path directory) throws Exception {
        String stdout = install(directory, List.of(
                new Spec("单人游戏", 100, 80, 200, 20),
                new Spec("多人游戏", 400, 80, 200, 20),
                new Spec("模组", 100, 140, 200, 20),
                new Spec("选项", 400, 140, 200, 20),
                new Spec("退出游戏", 100, 200, 200, 20)));

        assertTrue(stdout.contains("unimute ui mods button row=realms split=100+100 anchor=row3"
                        + " x=100 y=200 h=20 anchor_x=200"),
                "文案不命中时锚点要落到第三行，并写清走的是 row3 而不是 Realms: " + stdout);
        assertEquals(List.of(), HostBridge.gaps(), "第三行命中也不该有缺口: " + HostBridge.gaps());
    }

    /**
     * 反向：子控件表里一个按钮都没有——分不平那一行，但**入口不许跟着没了**。
     *
     * <p>两条一起断言：① 退到固定带把按钮装上（玩家少的是「与 Realms 平分」，不是「点不开模组屏」）；
     * ② 这一行必须留痕，并且成因要写清两种可能：我们看早了（注入点在原版建按钮之前）、
     * 或这一屏本来就没有按钮。只写「没找到」等于让下一个读日志的人从头再猜一遍。
     *
     * <p>不进缺口台账是**有意的判断**：台账回答「这次的制品缺了什么功能」，而这里功能一个不少，
     * 少的是一次布局。把它记成缺口，整个制品就会被判成 `PARTIALLY_EFFECTIVE`——
     * 用一次排版的退让去污染通过率的分母，比不记更糟。痕迹留在这一行码上，够查。
     */
    @Test
    void emptyWidgetTableStillInstallsAtTheFixedBand(@TempDir Path directory) throws Exception {
        String stdout = install(directory, List.of());

        assertTrue(stdout.contains(ModsButton.ANCHOR_ABSENT), "分不平要有码: " + stdout);
        assertTrue(stdout.contains("控件表为空"), "空表要说出成因是空表，不能只说「没找到」: " + stdout);
        assertTrue(stdout.contains("unimute ui mods button row=fixed x=8 y=292 w=120 h=20"),
                "退路要真的把按钮装上，并把几何打出来: " + stdout);
        assertEquals(List.of(), HostBridge.gaps(), "少一次布局不是功能缺口: " + HostBridge.gaps());
    }

    /**
     * 读不出标题时**同一个原因只占一行**：一次装配要给每个控件读标题，同一成员缺失会刷出同因的多条，
     * 真正要看的信号就被自己的日志埋掉。这里三个控件都读不出，断言只有一行且带次数。
     */
    @Test
    void unreadableTextIsAggregatedIntoOneLine(@TempDir Path directory) throws Exception {
        String stdout = install(directory, List.of(
                new Spec("单人游戏", 100, 80, 200, 20),
                new Spec("多人游戏", 400, 80, 200, 20),
                new Spec("退出游戏", 100, 140, 200, 20)), false);

        assertTrue(stdout.contains("UI_MODS_FIELD_UNREADABLE: n=3"),
                "同因的读不出来必须聚成一行并写次数: " + stdout);
        assertEquals(1, stdout.split("UI_MODS_FIELD_UNREADABLE", -1).length - 1,
                "同一个原因只许打一行，否则真正的信号会被自己埋掉: " + stdout);
        assertTrue(stdout.contains("anchor=row3"),
                "文本读不出来时仍要按行找锚点，不许因此不装按钮: " + stdout);
    }

    /**
     * 自证开关：{@code -Dunimute.ui.selftest=mods} 打开时，装完按钮直接走一遍按钮自己的动作，
     * 打一行结局——不靠鼠标，也不新开一条打开逻辑。
     *
     * <p>夹具里没有模组屏那套类，所以这一档必然打 {@code code=…}；判据是「开关真的接上了、
     * 且失败也留在我们自己的码里」，而不是「它打开成功了」。
     */
    @Test
    void selftestSwitchWalksTheSameAction(@TempDir Path directory) throws Exception {
        String previous = System.getProperty(ModsButton.SELFTEST_PROPERTY);
        System.setProperty(ModsButton.SELFTEST_PROPERTY, "mods");
        String stdout;
        try {
            stdout = install(directory, List.of(
                    new Spec("单人游戏", 100, 80, 200, 20),
                    new Spec("Minecraft Realms", 100, 180, 200, 20)));
        } finally {
            if (previous == null) {
                System.clearProperty(ModsButton.SELFTEST_PROPERTY);
            } else {
                System.setProperty(ModsButton.SELFTEST_PROPERTY, previous);
            }
        }

        assertTrue(stdout.contains("unimute ui click label=Mods action=openMods screen="),
                "自证必须走玩家点击那一条（先有点击行，才有打开）: " + stdout);
        assertTrue(stdout.contains("unimute ui selftest=mods action=openMods"),
                "开了开关必须打一行自证结局: " + stdout);
        assertTrue(stdout.contains("code=") || stdout.contains("rows="),
                "自证行必须给出结局（行数或码），不许只说跑过: " + stdout);
    }

    /** 把夹具装进宿主加载器后调 {@link ModsButton#install()}，返回它打到 stdout 的内容。 */
    private static String install(Path directory, List<Spec> buttons) throws Exception {
        return install(directory, buttons, true);
    }

    private static String install(Path directory, List<Spec> buttons, boolean readableText) throws Exception {
        Path jar = fixture(directory, buttons, readableText);
        try (URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()},
                ModsButtonSplitAnchorTest.class.getClassLoader())) {
            HostLoaderHandle.set(loader);
            PrintStream original = System.out;
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
                System.setOut(capture);
                ModsButton.install();
            } finally {
                System.setOut(original);
            }
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }

    private static Path fixture(Path directory, List<Spec> buttons, boolean readableText) throws IOException {
        Path jar = directory.resolve("fake-client.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            write(out, ELEMENT, element());
            write(out, PRESS_ACTION, pressAction());
            write(out, TEXT, text(readableText));
            write(out, TEXT_IMPL, textImpl());
            write(out, BUTTON, button());
            write(out, BUILDER, builder());
            write(out, SCREEN, screen(buttons));
            write(out, TITLE, title());
            write(out, CLIENT, client());
        }
        return jar;
    }

    private static void write(ZipOutputStream out, String binaryName, byte[] bytes) throws IOException {
        out.putNextEntry(new ZipEntry(binaryName.replace('.', '/') + ".class"));
        out.write(bytes);
        out.closeEntry();
    }

    private static byte[] emptyCtor(ClassWriter writer, String internalName) {
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        return writer.toByteArray();
    }

    /** 可绘制元素接口：{@code addDrawableChild} 擦除后的参数与返回类型都是它。 */
    private static byte[] element() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                ELEMENT.replace('.', '/'), null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 按钮按下去的回调接口：一个抽象方法就够，代理只按它建。 */
    private static byte[] pressAction() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                PRESS_ACTION.replace('.', '/'), null, "java/lang/Object", null);
        writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "onPress", "(Ljava/lang/Object;)V", null, null)
                .visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 文本：{@code method_43470(String)} 造一个真的 {@code class_2561}，{@code getString()} 还原文案。 */
    private static byte[] text(boolean readable) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        String self = TEXT.replace('.', '/');
        String impl = TEXT_IMPL.replace('.', '/');
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, self, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "value", "Ljava/lang/String;", null, null).visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor literal = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_43470",
                "(Ljava/lang/String;)L" + self + ";", null, null);
        literal.visitCode();
        literal.visitTypeInsn(Opcodes.NEW, impl);
        literal.visitInsn(Opcodes.DUP);
        literal.visitMethodInsn(Opcodes.INVOKESPECIAL, impl, "<init>", "()V", false);
        literal.visitVarInsn(Opcodes.ASTORE, 1);
        literal.visitVarInsn(Opcodes.ALOAD, 1);
        literal.visitVarInsn(Opcodes.ALOAD, 0);
        literal.visitFieldInsn(Opcodes.PUTFIELD, self, "value", "Ljava/lang/String;");
        literal.visitVarInsn(Opcodes.ALOAD, 1);
        literal.visitInsn(Opcodes.ARETURN);
        literal.visitMaxs(0, 0);
        literal.visitEnd();

        if (!readable) {
            writer.visitEnd();
            return writer.toByteArray();
        }
        // getString 声明在**基类**上，实例是子类（实现类）：真实形态是 class_2561/class_5348 声明、
        // class_5250 不声明。只看声明类的查找在这里必然找不到——那一格就是 Create 那 11 条的真因。
        MethodVisitor string = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "getString", "()Ljava/lang/String;", null, null);
        string.visitCode();
        string.visitVarInsn(Opcodes.ALOAD, 0);
        string.visitFieldInsn(Opcodes.GETFIELD, self, "value", "Ljava/lang/String;");
        string.visitInsn(Opcodes.ARETURN);
        string.visitMaxs(0, 0);
        string.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 文本实现类：继承基类，**自己不声明 getString**（真实形态）。 */
    private static byte[] textImpl() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        String self = TEXT_IMPL.replace('.', '/');
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, self, null, TEXT.replace('.', '/'), null);
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, TEXT.replace('.', '/'), "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * 按钮：{@code class_364} 的实现，带几何字段、文案字段与 {@code PressAction} 字段。
     *
     * <p>三个字段一样都不能少：证据行要读几何（{@code field_22758..22761}），
     * {@code pressActionOf} 与 {@code boundToUs} 要读 {@code field_22767}——少一个，读它的那一格会抛，
     * 整条装配连坐掉，而缺口写的是「字段缺失」，与真正要验的锚点判据无关。
     */
    private static byte[] button() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        String self = BUTTON.replace('.', '/');
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, self, null, "java/lang/Object",
                new String[] {ELEMENT.replace('.', '/')});
        writer.visitField(Opcodes.ACC_PUBLIC, "field_22758", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "field_22759", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "field_22760", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "field_22761", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "field_22767", "Ljava/lang/Object;", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "message", "L" + TEXT.replace('.', '/') + ";", null, null).visitEnd();

        MethodVisitor factory = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "method_46430",
                "(L" + TEXT.replace('.', '/') + ";L" + PRESS_ACTION.replace('.', '/') + ";)L"
                        + BUILDER.replace('.', '/') + ";",
                null,
                null);
        factory.visitCode();
        factory.visitTypeInsn(Opcodes.NEW, BUILDER.replace('.', '/'));
        factory.visitInsn(Opcodes.DUP);
        factory.visitMethodInsn(Opcodes.INVOKESPECIAL, BUILDER.replace('.', '/'), "<init>", "()V", false);
        factory.visitInsn(Opcodes.DUP);
        factory.visitVarInsn(Opcodes.ALOAD, 0);
        factory.visitFieldInsn(Opcodes.PUTFIELD, BUILDER.replace('.', '/'), "text",
                "L" + TEXT.replace('.', '/') + ";");
        factory.visitInsn(Opcodes.DUP);
        factory.visitVarInsn(Opcodes.ALOAD, 1);
        factory.visitFieldInsn(Opcodes.PUTFIELD, BUILDER.replace('.', '/'), "action", "Ljava/lang/Object;");
        factory.visitInsn(Opcodes.ARETURN);
        factory.visitMaxs(0, 0);
        factory.visitEnd();

        MethodVisitor message = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "method_25369", "()L" + TEXT.replace('.', '/') + ";", null, null);
        message.visitCode();
        message.visitVarInsn(Opcodes.ALOAD, 0);
        message.visitFieldInsn(Opcodes.GETFIELD, self, "message", "L" + TEXT.replace('.', '/') + ";");
        message.visitInsn(Opcodes.ARETURN);
        message.visitMaxs(0, 0);
        message.visitEnd();

        writer.visitEnd();
        return emptyCtor(writer, BUTTON);
    }

    /** 构造器对象：{@code method_46434(IIII)} 记尺寸返回自身，{@code method_46431()} 造按钮并带上文案与回调。 */
    private static byte[] builder() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        String self = BUILDER.replace('.', '/');
        String button = BUTTON.replace('.', '/');
        String text = TEXT.replace('.', '/');
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, self, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "x", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "y", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "w", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "h", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "text", "L" + text + ";", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "action", "Ljava/lang/Object;", null, null).visitEnd();

        MethodVisitor sized = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_46434",
                "(IIII)L" + self + ";", null, null);
        sized.visitCode();
        sized.visitVarInsn(Opcodes.ALOAD, 0);
        sized.visitVarInsn(Opcodes.ILOAD, 1);
        sized.visitFieldInsn(Opcodes.PUTFIELD, self, "x", "I");
        sized.visitVarInsn(Opcodes.ALOAD, 0);
        sized.visitVarInsn(Opcodes.ILOAD, 2);
        sized.visitFieldInsn(Opcodes.PUTFIELD, self, "y", "I");
        sized.visitVarInsn(Opcodes.ALOAD, 0);
        sized.visitVarInsn(Opcodes.ILOAD, 3);
        sized.visitFieldInsn(Opcodes.PUTFIELD, self, "w", "I");
        sized.visitVarInsn(Opcodes.ALOAD, 0);
        sized.visitVarInsn(Opcodes.ILOAD, 4);
        sized.visitFieldInsn(Opcodes.PUTFIELD, self, "h", "I");
        sized.visitVarInsn(Opcodes.ALOAD, 0);
        sized.visitInsn(Opcodes.ARETURN);
        sized.visitMaxs(0, 0);
        sized.visitEnd();

        MethodVisitor build = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_46431", "()L" + button + ";", null, null);
        build.visitCode();
        build.visitTypeInsn(Opcodes.NEW, button);
        build.visitInsn(Opcodes.DUP);
        build.visitMethodInsn(Opcodes.INVOKESPECIAL, button, "<init>", "()V", false);
        build.visitVarInsn(Opcodes.ASTORE, 1);
        for (String[] pair : new String[][] {
                {"field_22758", "x"}, {"field_22759", "y"}, {"field_22760", "w"}, {"field_22761", "h"}}) {
            build.visitVarInsn(Opcodes.ALOAD, 1);
            build.visitVarInsn(Opcodes.ALOAD, 0);
            build.visitFieldInsn(Opcodes.GETFIELD, self, pair[1], "I");
            build.visitFieldInsn(Opcodes.PUTFIELD, button, pair[0], "I");
        }
        build.visitVarInsn(Opcodes.ALOAD, 1);
        build.visitVarInsn(Opcodes.ALOAD, 0);
        build.visitFieldInsn(Opcodes.GETFIELD, self, "text", "L" + text + ";");
        build.visitFieldInsn(Opcodes.PUTFIELD, button, "message", "L" + text + ";");
        build.visitVarInsn(Opcodes.ALOAD, 1);
        build.visitVarInsn(Opcodes.ALOAD, 0);
        build.visitFieldInsn(Opcodes.GETFIELD, self, "action", "Ljava/lang/Object;");
        build.visitFieldInsn(Opcodes.PUTFIELD, button, "field_22767", "Ljava/lang/Object;");
        build.visitVarInsn(Opcodes.ALOAD, 1);
        build.visitInsn(Opcodes.ARETURN);
        build.visitMaxs(0, 0);
        build.visitEnd();

        writer.visitEnd();
        return emptyCtor(writer, BUILDER);
    }

    /**
     * 屏幕基类：{@code method_25396()} 交出子控件表（真形态：{@code Screen#children()}），
     * {@code method_37063} 收控件返回控件。
     *
     * <p>子控件表每次调用现建一个 {@code ArrayList}：真实原版返回的是同一个列表对象，
     * 而我们要验的是「表里有什么」，不是「表是不是同一个」——现建让夹具不必引入静态状态。
     */
    private static byte[] screen(List<Spec> buttons) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        String self = SCREEN.replace('.', '/');
        String button = BUTTON.replace('.', '/');
        String text = TEXT.replace('.', '/');
        String list = "Ljava/util/List;";
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, self, null, "java/lang/Object", null);
        // 子控件表是**一个对象**，不是一个函数：真实原版返回同一个列表、addDrawableChild 往它里面塞。
        // 现建一个的话，`children_after` 与 `children_before` 永远相等，「按钮真的进屏幕了吗」这一格就没法验。
        writer.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "children", list, null, null).visitEnd();

        MethodVisitor table = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        table.visitCode();
        table.visitTypeInsn(Opcodes.NEW, "java/util/ArrayList");
        table.visitInsn(Opcodes.DUP);
        table.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "()V", false);
        table.visitVarInsn(Opcodes.ASTORE, 0);
        for (Spec spec : buttons) {
            table.visitTypeInsn(Opcodes.NEW, button);
            table.visitInsn(Opcodes.DUP);
            table.visitMethodInsn(Opcodes.INVOKESPECIAL, button, "<init>", "()V", false);
            table.visitVarInsn(Opcodes.ASTORE, 1);
            for (String[] pair : new String[][] {
                    {"field_22758", String.valueOf(spec.x())},
                    {"field_22759", String.valueOf(spec.y())},
                    {"field_22760", String.valueOf(spec.width())},
                    {"field_22761", String.valueOf(spec.height())}}) {
                table.visitVarInsn(Opcodes.ALOAD, 1);
                table.visitLdcInsn(Integer.valueOf(pair[1]));
                table.visitFieldInsn(Opcodes.PUTFIELD, button, pair[0], "I");
            }
            table.visitVarInsn(Opcodes.ALOAD, 1);
            table.visitLdcInsn(spec.text());
            table.visitMethodInsn(Opcodes.INVOKESTATIC, text, "method_43470", "(Ljava/lang/String;)L" + text + ";", false);
            table.visitFieldInsn(Opcodes.PUTFIELD, button, "message", "L" + text + ";");
            table.visitVarInsn(Opcodes.ALOAD, 0);
            table.visitVarInsn(Opcodes.ALOAD, 1);
            table.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/ArrayList", "add", "(Ljava/lang/Object;)Z", false);
            table.visitInsn(Opcodes.POP);
        }
        table.visitVarInsn(Opcodes.ALOAD, 0);
        table.visitFieldInsn(Opcodes.PUTSTATIC, self, "children", list);
        table.visitInsn(Opcodes.RETURN);
        table.visitMaxs(0, 0);
        table.visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        // 上游 addDrawableChild：把控件塞进子控件表，再把控件交回去。
        MethodVisitor add = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_37063",
                "(L" + ELEMENT.replace('.', '/') + ";)L" + ELEMENT.replace('.', '/') + ";", null, null);
        add.visitCode();
        add.visitFieldInsn(Opcodes.GETSTATIC, self, "children", list);
        add.visitVarInsn(Opcodes.ALOAD, 1);
        add.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "add", "(Ljava/lang/Object;)Z", true);
        add.visitInsn(Opcodes.POP);
        add.visitVarInsn(Opcodes.ALOAD, 1);
        add.visitInsn(Opcodes.ARETURN);
        add.visitMaxs(0, 0);
        add.visitEnd();

        MethodVisitor children = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_25396", "()" + list, null, null);
        children.visitCode();
        children.visitFieldInsn(Opcodes.GETSTATIC, self, "children", list);
        children.visitInsn(Opcodes.ARETURN);
        children.visitMaxs(0, 0);
        children.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 标题屏：继承屏幕基类，自己**不声明** {@code method_37063}／{@code method_25396}（与真实的 class_442 一致）。 */
    private static byte[] title() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        String self = TITLE.replace('.', '/');
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, self, null, SCREEN.replace('.', '/'), null);
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "field_1755", "L" + self + ";", null, null)
                .visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, SCREEN.replace('.', '/'), "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 客户端：{@code method_1551()} 返回一个把 {@code field_1755} 指向标题屏的实例。 */
    private static byte[] client() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        String self = CLIENT.replace('.', '/');
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, self, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "field_1755", "Ljava/lang/Object;", null, null).visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitTypeInsn(Opcodes.NEW, TITLE.replace('.', '/'));
        ctor.visitInsn(Opcodes.DUP);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, TITLE.replace('.', '/'), "<init>", "()V", false);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, self, "field_1755", "Ljava/lang/Object;");
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor instance = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_1551",
                "()L" + self + ";", null, null);
        instance.visitCode();
        instance.visitTypeInsn(Opcodes.NEW, self);
        instance.visitInsn(Opcodes.DUP);
        instance.visitMethodInsn(Opcodes.INVOKESPECIAL, self, "<init>", "()V", false);
        instance.visitInsn(Opcodes.ARETURN);
        instance.visitMaxs(0, 0);
        instance.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }
}
