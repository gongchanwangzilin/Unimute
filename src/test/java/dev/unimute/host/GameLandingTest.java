package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * 游戏内路径的**加载期绑定与落地**：此前它在游戏里只 defer 入口点，扫描与绑定一件都没做，
 * 于是 {@code registered} 恒 0、事件与客户端钩子从来没装上过——那不是口径问题，是执行路径不存在。
 *
 * <p>这一组用例盯三件在真启动里会要命、又在不起游戏时就能判的事：
 *
 * <ul>
 *   <li>摘要行带 {@code path=game landing=pending}，静态轴（{@code matched == executable + blocked}）照旧成立；</li>
 *   <li>落地之后只换台账（{@code landed} 与 {@code landing}），静态轴一个数都不许动——落不下的条目
 *       未必有对应的静态站点，混进 {@code blocked} 会让静态轴再也验不了；</li>
 *   <li>落不下的项逐条点名（制品 + 注册项），{@code ids=} 列的是真的落地条目，能拿去注册表里独立复核。</li>
 * </ul>
 *
 * <p>夹具父加载器里没有原版注册表（{@code class_2378}），所以这里断言的是「进不了注册表的东西被点名」，
 * 不是「项进了注册表」——那一条只由真实启动给出，不许在单元测试里假装拥有。
 */
class GameLandingTest {

    private static final String PROBE = "com/example/probe/LandingProbe";
    private static final String PROBE_ENTRY = PROBE + ".class";
    private static final String SUPPLIER = "com/example/probe/LandingSupplier";

    /** 延迟项的名字：缺口记录必须点到它，只报「有个注册没落地」等于没有台账。 */
    private static final String ITEM_PATH = "probe_item";
    /** 第二条延迟项：证明「每个延迟项各自被点名」不是常数。 */
    private static final String BLOCK_PATH = "probe_block";

    /**
     * 游戏内路径的加载期绑定：摘要行标着游戏内、落地还没发生，静态分栏与命令行路径同一份折算式。
     */
    @Test
    void inGameBindingReportsTheGameRouteWithLandingPending(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, bridgeProbeClasses(ITEM_PATH));
        List<UmIr.Mod> mods = List.of(mod());
        Map<String, Path> jars = Map.of("probemod.jar", jar);

        Map<String, ModClassLoader> loaders = loader(jar);
        try {
        HostRunner.GameBinding binding = bind(mods, jars, loaders);

        String line = binding.survey().line();
        assertTrue(line.contains("path=game"), "游戏内路径的摘要行必须标出 path=game: " + line);
        assertTrue(line.contains("landing=pending"),
                "加载期还没落地，标 landing=pending 才是实情: " + line);
        assertEquals(0, binding.survey().landed().size(),
                "初始化之前没有任何一条真的进了注册表: " + line);
        // 静态轴：命中的站点要么可执行、要么在缺口里被点名。构造器自己也验这条，这里明确写出来。
        assertEquals(binding.survey().matched(), binding.survey().executable() + binding.survey().blocked(),
                "静态分栏必须算得平: " + line);
        } finally {
            // Windows 上没关掉的 URLClassLoader 会按住 jar，@TempDir 删除失败会把「通过」变成「报错」。
            close(loaders);
        }
    }

    /**
     * 落地之后：静态轴一个数都不动，台账换成真的落地条目，落不下的一条一条点名。
     *
     * <p>夹具里解析不到原版注册表，所以两条延迟项都落不下——断言的是「各自被点名」，
     * 以及「{@code registered} 与 {@code ids} 跟着台账走」。
     */
    @Test
    void landingOnlyMovesTheLedgerAxisAndNamesEveryItemItCouldNotPlace(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, bridgeProbeClasses(ITEM_PATH, BLOCK_PATH));
        List<UmIr.Mod> mods = List.of(mod());
        Map<String, Path> jars = Map.of("probemod.jar", jar);
        Map<String, ModClassLoader> loaders = loader(jar);
        try {
        HostRunner.GameBinding binding = bind(mods, jars, loaders);

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        List<RegistryBridge.Summary> after = new ArrayList<>();
        try (PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            RegistryBridge.armAfterEntrypoints(() -> after.add(HostRunner.landNow(binding, GameLandingTest.class.getClassLoader(), out::println)));
            HostRunner.deferEntrypoints(
                    mods, loaders, new EntrypointInvoker(NeoForgeEntrypointArguments.declared()), out::println);
            assertTrue(PendingEntrypoints.triggerFromBootstrap(),
                    "夹具的入口点必须真的跑起来，否则「落地」这一步根本没有延迟项可落");
            PendingEntrypoints.reset();
        }

        assertEquals(1, after.size(), "入口点跑完只该落地一次（跑第二次等于让模组初始化两遍）");
        RegistryBridge.Summary landed = after.get(0);
        String printed = buffer.toString(StandardCharsets.UTF_8);

        // 静态轴不动：落地是运行台账的事，不改「我们看见了多少站点」。
        assertEquals(binding.survey().matched(), landed.matched(), "落地不许改动静态命中数: " + landed.line());
        assertEquals(binding.survey().executable(), landed.executable(), "落地不许改写可执行站点数: " + landed.line());
        assertEquals(binding.survey().blocked(), landed.blocked(), "落地不许把运行期缺口塞进静态 blocked: " + landed.line());
        assertEquals(RegistryBridge.Landing.DONE, landed.landing(), "落地跑过之后必须标 landing=done: " + landed.line());
        assertEquals(RegistryBridge.Route.GAME, landed.route(), "游戏内路径不许标成命令行: " + landed.line());

        // 两条都落不进原版注册表：逐条点名，一条都不许静默。
        for (String path : List.of(ITEM_PATH, BLOCK_PATH)) {
            assertTrue(printed.contains(path),
                    "落不下的 " + path + " 必须在输出里被点名，否则就是静默 registered=0: " + printed);
        }
        assertEquals(landed.landed().size(), countIds(landed), "registered 必须等于落地条目数: " + landed.line());
        assertTrue(printed.contains(landed.line()), "落地后的摘要行必须原样打出来（界面与落盘读同一行）: " + printed);
        } finally {
            close(loaders);
        }
    }

    /**
     * 没有任何可落地项时，落地那一行照样要打：{@code registered=0 landing=done} 是「跑过落地、没有条目」。
     *
     * <p>它与「没跑落地」（{@code landing=pending}）是两件不同的事，日志里必须能分开——否则第七次启动
     * 只看得见 {@code registered=0}，读的人分不清是我们没落地还是探针没注册。
     */
    @Test
    void landingPrintsItsOwnLineEvenWhenNothingWasRegistered(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, plainProbeClass()));
        List<UmIr.Mod> mods = List.of(mod());
        Map<String, Path> jars = Map.of("probemod.jar", jar);
        Map<String, ModClassLoader> loaders = loader(jar);
        try {
            HostRunner.GameBinding binding = bind(mods, jars, loaders);
            assertTrue(binding.survey().line().contains("landing=pending"),
                    "落地之前那一行必须是 landing=pending: " + binding.survey().line());

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            List<RegistryBridge.Summary> after = new ArrayList<>();
            try (PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
                RegistryBridge.armAfterEntrypoints(() -> after.add(HostRunner.landNow(
                        binding, GameLandingTest.class.getClassLoader(), out::println)));
                HostRunner.deferEntrypoints(
                        mods, loaders, new EntrypointInvoker(NeoForgeEntrypointArguments.declared()), out::println);
                assertTrue(PendingEntrypoints.triggerFromBootstrap(), "夹具的入口点必须真的跑起来");
                PendingEntrypoints.reset();
            }

            assertEquals(1, after.size(), "落地只该跑一次");
            String line = after.get(0).line();
            assertTrue(line.contains("landing=done"), "落地之后那一行必须是 landing=done: " + line);
            assertTrue(line.contains("registered=0"), "没有延迟项时条数就是 0，这一行照样要打: " + line);
            assertTrue(line.contains("path=game"), "游戏内路径的落地行不能标成命令行: " + line);
            assertTrue(buffer.toString(StandardCharsets.UTF_8).contains(line),
                    "这一行必须原样出现在输出里（界面与报告读同一行）");
        } finally {
            close(loaders);
        }
    }

    /**
     * {@code ids=} 能独立复核：它列的是真的落地条目，不是条数换一种写法。
     *
     * <p>为什么要有这一条：只给条数的话，读日志的人无法区分「三条真的进了注册表」与「我们数了三下」。
     */
    @Test
    void idsListsTheFirstThreeLandedIdentifiersInLandedOrder() {
        List<RegistryBridge.Landed> four = List.of(
                new RegistryBridge.Landed("minecraft:item", "probemod:first", "probemod"),
                new RegistryBridge.Landed("minecraft:item", "probemod:second", "probemod"),
                new RegistryBridge.Landed("minecraft:block", "probemod:third", "probemod"),
                new RegistryBridge.Landed("minecraft:block", "probemod:fourth", "probemod"));
        RegistryBridge.Summary summary = new RegistryBridge.Summary(1, 1, 1, 0, 0, four,
                RegistryBridge.Route.GAME, RegistryBridge.Landing.DONE);

        String line = summary.line();
        assertTrue(line.contains("registered=4"), "条数按落地条目数算: " + line);
        assertTrue(line.contains("ids=probemod:first,probemod:second,probemod:third"),
                "ids 必须是前三条落地标识符本身（名字能拿去注册表里查）: " + line);
        assertTrue(!line.contains("probemod:fourth"),
                "只列前三个，四个全列会让人以为那一栏是清单: " + line);
        // 反向半条：一条都没落地时这一项是空串，而不是整行省略——空着不打才是藏账。
        assertTrue(new RegistryBridge.Summary(1, 1, 1, 0, 0, List.of(),
                        RegistryBridge.Route.CLI, RegistryBridge.Landing.DONE)
                .line().contains("registered=0 ids= path="), "零落地时 ids= 留空但要出现");
    }

    private static HostRunner.GameBinding bind(
            List<UmIr.Mod> mods, Map<String, Path> jars, Map<String, ModClassLoader> loaders) throws IOException {
        Map<String, HostRunner.ModDeclarations> declarations = HostRunner.declarationsOf(mods, jars);
        return HostRunner.bindInGame(mods, declarations, loaders, jars, java.nio.file.Path.of("game"),
                NeoForgeEntrypointArguments.declared(), LoadClassSet.ofJar(jars.values().iterator().next()));
    }

    /** 关掉模组类加载器：它们在 Windows 上按住 jar 文件，不关会让 {@code @TempDir} 删不掉目录。 */
    private static void close(Map<String, ModClassLoader> loaders) {
        for (ModClassLoader loader : loaders.values()) {
            try {
                loader.close();
            } catch (IOException alreadyGone) {
                throw new IllegalStateException("夹具加载器关不掉: " + alreadyGone, alreadyGone);
            }
        }
    }

    /** 模组类加载器：与产品路径同一条（{@link HostRunner#openModLoaders}），不另写一份夹具入口。 */
    private static Map<String, ModClassLoader> loader(Path jar) throws IOException {
        return HostRunner.openModLoaders(List.of(mod()), Map.of("probemod.jar", jar),
                GameLandingTest.class.getClassLoader());
    }

    /** 摘要行里 {@code registered=} 那个数：从行上读回来，验的是「行说的」与「对象有的」一致。 */
    private static int countIds(RegistryBridge.Summary summary) {
        String line = summary.line();
        int at = line.indexOf("registered=");
        int end = line.indexOf(' ', at);
        return Integer.parseInt(line.substring(at + "registered=".length(), end));
    }

    private static UmIr.Mod mod() {
        return new UmIr.Mod(
                UmIr.VERSION,
                "NEOFORGE",
                UmIr.Side.BOTH,
                new UmIr.Artifact("probemod.jar", "0".repeat(63) + "1", 512L),
                new UmIr.Identity("probemod", "1.0.0", "probemod"),
                List.of(new UmIr.Entrypoint(
                        UmIr.Slot.INIT,
                        PROBE.replace('/', '.'),
                        "onInitialize",
                        "()V",
                        "net.neoforged.fml.common.Mod",
                        PROBE_ENTRY,
                        new UmIr.Origin("NEOFORGE", "META-INF/neoforge.mods.toml", "/entrypoints/0"))),
                List.of(),
                List.of(),
                List.of());
    }

    private static Path jar(Path directory, Map<String, byte[]> entries) throws IOException {
        Path jar = directory.resolve("probemod.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("META-INF/neoforge.mods.toml"));
            out.write(("modLoader=\"javafml\"\n[[mods]]\nmodId=\"probemod\"\n")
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
        classes.put(PROBE_ENTRY, bridgeProbeClass(paths));
        classes.put(SUPPLIER + ".class", supplierClass());
        return classes;
    }

    /**
     * 入口点方法体：{@code DeferredRegister.create(null, "probemod").register(<path>, Supplier)}。
     *
     * <p>{@code registry} 传 {@code null} 是有意的：上游这里是 {@code ForgeRegistries.ITEMS}，我们还没提供它，
     * 落地那一步识别不出目标注册表就按缺口记录并点名（不猜一张表）。
     */
    private static byte[] bridgeProbeClass(String... paths) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                // 夹具只需要 Object 级的公共父类：垫片类的签名里带着原版类型，按默认实现去解析会把它们载进来。
                return "java/lang/Object";
            }
        };
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, PROBE, null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        body.visitInsn(Opcodes.ACONST_NULL);
        body.visitLdcInsn("probemod");
        body.visitMethodInsn(Opcodes.INVOKESTATIC, "net/minecraftforge/registries/DeferredRegister", "create",
                "(Lnet/minecraftforge/registries/IForgeRegistry;Ljava/lang/String;)"
                        + "Lnet/minecraftforge/registries/DeferredRegister;", false);
        body.visitVarInsn(Opcodes.ASTORE, 1);
        for (String path : paths) {
            body.visitVarInsn(Opcodes.ALOAD, 1);
            body.visitLdcInsn(path);
            body.visitTypeInsn(Opcodes.NEW, SUPPLIER);
            body.visitInsn(Opcodes.DUP);
            body.visitMethodInsn(Opcodes.INVOKESPECIAL, SUPPLIER, "<init>", "()V", false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraftforge/registries/DeferredRegister", "register",
                    "(Ljava/lang/String;Ljava/util/function/Supplier;)"
                            + "Lnet/minecraftforge/registries/RegistryObject;", false);
            body.visitInsn(Opcodes.POP);
        }
        Label done = new Label();
        body.visitLabel(done);
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 不碰注册桥的入口点：用来验「跑过落地、没有条目」这一格。 */
    private static byte[] plainProbeClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, PROBE, null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] supplierClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, SUPPLIER, null,
                "java/lang/Object", new String[] {"java/util/function/Supplier"});
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor get = writer.visitMethod(Opcodes.ACC_PUBLIC, "get", "()Ljava/lang/Object;", null, null);
        get.visitCode();
        get.visitInsn(Opcodes.ACONST_NULL);
        get.visitInsn(Opcodes.ARETURN);
        get.visitMaxs(0, 0);
        get.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
