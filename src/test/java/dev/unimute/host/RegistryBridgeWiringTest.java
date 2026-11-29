package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 注册桥接线的可运行判据：**桥被调用**。
 *
 * <p>这一类只证「桥被调用」——夹具里的 Forge 垫片真的走到了 {@code RegistryBridge}，账上留下了一条延迟项，
 * 落地那一步因为夹具父加载器里没有原版注册表而带码记缺口。它**不证明**任何注册项进了原版注册表：
 * 原版 {@code class_2378} 要先跑过 {@code Bootstrap.bootStrap()} 才有内容，那一栏只由真实启动给出。
 * 所以本文件里任何断言都不声称项已经进了注册表，也不断言 {@code registered} 非零。
 *
 * <p>为什么必须从 {@link HostRunner#run} 进：产品走的就只有这一条路（{@code LoaderMain} 调它），
 * 另开一个便捷入口让测试走另一条路，验的就不是运行起来的那条链。
 */
class RegistryBridgeWiringTest {

    private static final String PROBE = "com.example.probe.BridgeProbe";
    private static final String PROBE_ENTRY = "com/example/probe/BridgeProbe.class";
    private static final String SUPPLIER = "com/example/probe/ProbeSupplier";
    private static final String SUPPLIER_ENTRY = "com/example/probe/ProbeSupplier.class";

    /** 延迟项的名字，缺口记录里必须点到它：只报「有个注册没落地」等于没有台账。 */
    private static final String ITEM_PATH = "probe_item";

    /** 第二条延迟项：用来证明「每个延迟项要么落地要么被点名」，而不是一个常数。 */
    private static final String BLOCK_PATH = "probe_block";

    /**
     * 桥被调用：垫片走进注册桥，账上有一条延迟项，落地那一步带码记缺口。
     *
     * <p>断言的是「桥被调用并留了账」，不是「项进了注册表」——夹具父加载器里没有原版注册表，
     * 也不会有。
     */
    @Test
    void bridgeIsCalledAndTheDeferredItemIsLedgeredAsAGap(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, bridgeProbeClasses(ITEM_PATH));
        Captured captured = run(out -> HostRunner.run(
                List.of(mod("probemod", entrypoint(PROBE, "onInitialize"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared(),
                declarations(jar),
                0));

        HostRunner.Outcome.Ran ran = assertInstanceOf(HostRunner.Outcome.Ran.class, captured.outcome(), describe(captured));
        HostRunner.Report report = ran.report();

        // 摘要行：五项同一次取出、同一行打印。registered=0 在这里是实情（夹具里没有原版注册表可进），
        // 所以既不断言它非零，也不因为这行写着 0 就判失败。
        String line = report.registry().line();
        assertTrue(line.startsWith("registry scanned="), "摘要行必须以 registry scanned= 开头: " + line);
        for (String field : List.of("scanned=", "matched=", "unmatched=", "registered=", "ids=")) {
            assertTrue(line.contains(field), "摘要行缺了 " + field + " 这一项: " + line);
        }
        assertEquals(2, report.registry().matched(),
                "夹具里两处注册站点（DeferredRegister.create 与 DeferredRegister.register），扫描规则表两处都该命中: "
                        + report.registry().matched());
        assertTrue(report.registry().landed().isEmpty(),
                "夹具父加载器里没有原版注册表，不该有任何一条被记成落地: " + report.registry().ledger());

        // 桥留了账：缺口点名那条延迟项（probe_item），码是「这个注册插槽我们还没接上」。
        HostRunner.Gap ledgered = report.gaps().stream()
                .filter(gap -> gap.declaration().contains(ITEM_PATH))
                .findFirst()
                .orElseThrow(() -> new AssertionError("桥被调用后账上必须有这条延迟项的缺口记录: " + report.gaps()));
        assertEquals(RegistryBridge.LANDING_GAP_CODE, ledgered.code(),
                "夹具里解析不到原版注册表，缺口该是「注册插槽没接上」而不是别的码: " + ledgered.line());
        assertEquals("probemod", ledgered.modId(), "缺口必须归到真的调用它的那个模组: " + ledgered.line());
        // 反向半条：只登记了一个项，被点名的就必须只有一条，不是常数。
        assertEquals(1, naming(report, ITEM_PATH), "只登记 probe_item 一项时只该有一条缺口点名它: " + report.gaps());
        assertEquals(0, naming(report, BLOCK_PATH), "这次加载没有登记 probe_block，不该有它的缺口: " + report.gaps());
    }

    /**
     * 运行台账那条轴：{@code pendings == landed + 点名缺口}——每个延迟项要么真的落地，要么在缺口里被点名。
     *
     * <p>这条算式只在运行台账上成立：{@code matched} 数的是**静态调用站点**（一个站点可能落地 3 个项，
     * 也可能一个都不落地），和这里不是同一个群体，两边混起来会把「我们看见了声明」算成「模组的东西进了注册表」。
     *
     * <p>夹具父加载器里没有 {@code class_2378}，所以这里断言的是「两条都进了缺口并各自被点名」，
     * 不是「项进了注册表」——那一条只由真实启动给出。
     */
    @Test
    void everyDeferredEntryIsEitherLandedOrNamed(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, bridgeProbeClasses(ITEM_PATH, BLOCK_PATH));
        Captured captured = run(out -> HostRunner.run(
                List.of(mod("probemod", entrypoint(PROBE, "onInitialize"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared(),
                declarations(jar),
                0));

        HostRunner.Outcome.Ran ran = assertInstanceOf(HostRunner.Outcome.Ran.class, captured.outcome(), describe(captured));
        HostRunner.Report report = ran.report();
        assertTrue(report.registry().landed().isEmpty(),
                "夹具里没有原版注册表可进，不该有落地的条目: " + report.registry().ledger());
        assertEquals(1, naming(report, ITEM_PATH), "probe_item 必须被点名一条: " + report.gaps());
        assertEquals(1, naming(report, BLOCK_PATH), "probe_block 必须被点名一条: " + report.gaps());
        assertEquals(2, report.registry().landed().size() + naming(report, ITEM_PATH) + naming(report, BLOCK_PATH),
                "两个延迟项要么落地要么被点名，一条都不许消失: " + report.gaps());
    }

    /** 缺口里点名了这条延迟项的条数。 */
    private static int naming(HostRunner.Report report, String path) {
        int named = 0;
        for (HostRunner.Gap gap : report.gaps()) {
            if (gap.declaration().contains(path)) {
                named++;
            }
        }
        return named;
    }

    /**
     * 未落地的 {@code RegistryObject}：{@code get()} 按上游 1.20.1 语义抛 {@link NullPointerException}。
     *
     * <p>夹具自己 try/catch 后打印 {@code GET-THREW=NPE}：断言看的是「抛的是哪一种」，不是「有没有抛」。
     */
    @Test
    void absentRegistryObjectThrowsNullPointerExceptionOnGet(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, bridgeProbeClasses(ITEM_PATH));
        Captured captured = run(out -> HostRunner.run(
                List.of(mod("probemod", entrypoint(PROBE, "onInitialize"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared(),
                declarations(jar),
                0));

        assertTrue(captured.stdout().contains("GET-THREW=NPE"),
                "未落地的 RegistryObject.get() 必须抛 NPE（上游语义），不许返回 null: " + captured.stdout());
        assertFalse(captured.stdout().contains("GET-OK"),
                "未落地的 RegistryObject.get() 不许有返回值: " + captured.stdout());
    }

    /** 同一条延迟项的另一面：{@code isPresent()} 为 {@code false}。与上一条唯一变量是断言的方向。 */
    @Test
    void absentRegistryObjectIsNotPresent(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, bridgeProbeClasses(ITEM_PATH));
        Captured captured = run(out -> HostRunner.run(
                List.of(mod("probemod", entrypoint(PROBE, "onInitialize"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared(),
                declarations(jar),
                0));

        assertTrue(captured.stdout().contains("ISPRESENT=false"),
                "未落地的 RegistryObject.isPresent() 必须为 false: " + captured.stdout());
    }

    /**
     * 反向一条：不调桥的一次加载里，账上不许出现上面那条缺口。
     *
     * <p>没有这一条，上面三条的断言都可能恒真——「恒真的断言」和「从没生效过的判据」是一回事。
     */
    @Test
    void aLoadThatDoesNotTouchTheBridgeHasNoDeferredLedgerEntry(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, plainProbeClass(PROBE)));
        Captured captured = run(out -> HostRunner.run(
                List.of(mod("probemod", entrypoint(PROBE, "onInitialize"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared(),
                declarations(jar),
                0));

        HostRunner.Outcome.Ran ran = assertInstanceOf(HostRunner.Outcome.Ran.class, captured.outcome(), describe(captured));
        for (HostRunner.Gap gap : ran.report().gaps()) {
            assertFalse(gap.declaration().contains(ITEM_PATH),
                    "这次加载没有碰注册桥，账上不该有那条延迟项: " + gap.line());
        }
    }

    /**
     * 声明按制品的字节扫描构造——与产品 {@code LoaderMain} 同一条路：扫描面来自真实字节，
     * 不是空表。
     */
    private static Map<String, HostRunner.ModDeclarations> declarations(Path jar) throws IOException {
        RegistrySiteScanner.Scan scan = RegistrySiteScanner.scan(HostClassLoader.readClasses(jar));
        return Map.of("probemod", new HostRunner.ModDeclarations(List.of(), List.of(), List.of(), scan));
    }

    /** 失败时把判决与拒绝记录一起打出来：只看 stdout 分不清「没跑起来」与「跑起来被拒」。 */
    private static String describe(Captured captured) {
        StringBuilder text = new StringBuilder(captured.stdout());
        if (captured.outcome() instanceof HostRunner.Outcome.Refused refused) {
            for (dev.unimute.failure.LoadRefusal refusal : refused.failures()) {
                text.append(System.lineSeparator()).append("REFUSAL ").append(refusal);
            }
        }
        return text.toString();
    }

    private record Captured(HostRunner.Outcome outcome, String stdout) {}

    private interface Call {
        HostRunner.Outcome call(PrintStream out) throws IOException;
    }

    private static Captured run(Call call) throws IOException {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        HostRunner.Outcome outcome;
        try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            outcome = call.call(capture);
        } finally {
            System.setOut(original);
        }
        return new Captured(outcome, buffer.toString(StandardCharsets.UTF_8));
    }

    private static UmIr.Mod mod(String modId, UmIr.Entrypoint... entrypoints) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(modId + ".jar", "0".repeat(63) + "1", 512L),
                new UmIr.Identity(modId, "1.0.0", modId),
                List.of(entrypoints),
                List.of(),
                List.of(),
                List.of());
    }

    private static UmIr.Entrypoint entrypoint(String className, String method) {
        return new UmIr.Entrypoint(
                UmIr.Slot.INIT,
                className,
                method,
                "()V",
                "net.fabricmc.api.ModInitializer",
                className.replace('.', '/') + ".class",
                new UmIr.Origin("FABRIC", "fabric.mod.json", "/entrypoints/main/0"));
    }

    private static Path jar(Path directory, Map<String, byte[]> entries) throws IOException {
        Path jar = directory.resolve("probemod.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("{\"schemaVersion\":1,\"id\":\"probemod\",\"version\":\"1.0.0\"}"
                    .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            for (Map.Entry<String, byte[]> entry : new LinkedHashMap<>(entries).entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }

    private static Map<String, byte[]> bridgeProbeClasses(String... paths) {
        Map<String, byte[]> classes = new LinkedHashMap<>();
        classes.put(PROBE_ENTRY, bridgeProbeClass(PROBE, paths));
        classes.put(SUPPLIER_ENTRY, supplierClass(SUPPLIER));
        return classes;
    }

    /**
     * 入口点方法体：{@code DeferredRegister.create(null, "probemod").register("probe_item", Supplier)}
     * → 打印 {@code ISPRESENT=<bool>} → {@code try { get() } catch (NullPointerException) { 打印 GET-THREW=NPE }}。
     *
     * <p>{@code registry} 传 {@code null} 是有意的：上游这里是 {@code ForgeRegistries.ITEMS}，我们还没提供它，
     * 落地那一步识别不出目标注册表就按缺口记录并点名（不猜一张表）。
     */
    private static byte[] bridgeProbeClass(String internalName, String... paths) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                // 夹具只需要 Object 级的公共父类：垫片类的签名里带着原版类型，按默认实现去解析会把它们载进来。
                return "java/lang/Object";
            }
        };
        // this_class 必须是内部名（斜杠）：带点的二进制名写进类文件，JVM 会以 ClassFormatError 拒绝。
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName.replace('.', '/'), null,
                "java/lang/Object", null);
        noArgConstructor(writer);

        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        body.visitInsn(Opcodes.ACONST_NULL);
        body.visitLdcInsn("probemod");
        invokeStatic(body, "net/minecraftforge/registries/DeferredRegister", "create",
                "(Lnet/minecraftforge/registries/IForgeRegistry;Ljava/lang/String;)"
                        + "Lnet/minecraftforge/registries/DeferredRegister;");
        body.visitVarInsn(Opcodes.ASTORE, 1);
        for (String path : paths) {
            body.visitVarInsn(Opcodes.ALOAD, 1);
            body.visitLdcInsn(path);
            body.visitTypeInsn(Opcodes.NEW, SUPPLIER);
            body.visitInsn(Opcodes.DUP);
            invokeSpecial(body, SUPPLIER, "<init>", "()V");
            invokeVirtual(body, "net/minecraftforge/registries/DeferredRegister", "register",
                    "(Ljava/lang/String;Ljava/util/function/Supplier;)"
                            + "Lnet/minecraftforge/registries/RegistryObject;");
            body.visitVarInsn(Opcodes.ASTORE, 2);
        }

        print(body, "ISPRESENT=");
        systemOut(body);
        body.visitVarInsn(Opcodes.ALOAD, 2);
        invokeVirtual(body, "net/minecraftforge/registries/RegistryObject", "isPresent", "()Z");
        invokeVirtual(body, "java/io/PrintStream", "println", "(Z)V");

        Label guarded = new Label();
        Label guardedEnd = new Label();
        Label handler = new Label();
        Label after = new Label();
        body.visitTryCatchBlock(guarded, guardedEnd, handler, "java/lang/NullPointerException");
        body.visitLabel(guarded);
        body.visitVarInsn(Opcodes.ALOAD, 2);
        invokeVirtual(body, "net/minecraftforge/registries/RegistryObject", "get", "()Ljava/lang/Object;");
        body.visitInsn(Opcodes.POP);
        println(body, "GET-OK");
        body.visitLabel(guardedEnd);
        body.visitJumpInsn(Opcodes.GOTO, after);
        body.visitLabel(handler);
        body.visitVarInsn(Opcodes.ASTORE, 3);
        println(body, "GET-THREW=NPE");
        body.visitLabel(after);
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 只存在、什么都不注册的入口点：反向用例的夹具，用来证明缺口断言不是恒真。 */
    private static byte[] plainProbeClass(String internalName) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        // this_class 必须是内部名（斜杠）：带点的二进制名写进类文件，JVM 会以 ClassFormatError 拒绝。
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName.replace('.', '/'), null,
                "java/lang/Object", null);
        noArgConstructor(writer);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        println(body, "INIT-ENTERED");
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 延迟项的工厂：落地时才被调用，这里给一个无害的 {@code new Object()}。 */
    private static byte[] supplierClass(String internalName) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object",
                new String[] {"java/util/function/Supplier"});
        noArgConstructor(writer);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "get", "()Ljava/lang/Object;", null, null);
        body.visitCode();
        body.visitTypeInsn(Opcodes.NEW, "java/lang/Object");
        body.visitInsn(Opcodes.DUP);
        invokeSpecial(body, "java/lang/Object", "<init>", "()V");
        body.visitInsn(Opcodes.ARETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void noArgConstructor(ClassWriter writer) {
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        invokeSpecial(constructor, "java/lang/Object", "<init>", "()V");
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
    }

    private static void systemOut(MethodVisitor body) {
        body.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
    }

    private static void print(MethodVisitor body, String text) {
        systemOut(body);
        body.visitLdcInsn(text);
        invokeVirtual(body, "java/io/PrintStream", "print", "(Ljava/lang/String;)V");
    }

    private static void println(MethodVisitor body, String text) {
        systemOut(body);
        body.visitLdcInsn(text);
        invokeVirtual(body, "java/io/PrintStream", "println", "(Ljava/lang/String;)V");
    }

    private static void invokeStatic(MethodVisitor body, String owner, String name, String descriptor) {
        body.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, descriptor, false);
    }

    private static void invokeSpecial(MethodVisitor body, String owner, String name, String descriptor) {
        body.visitMethodInsn(Opcodes.INVOKESPECIAL, owner, name, descriptor, false);
    }

    private static void invokeVirtual(MethodVisitor body, String owner, String name, String descriptor) {
        body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, owner, name, descriptor, false);
    }
}
