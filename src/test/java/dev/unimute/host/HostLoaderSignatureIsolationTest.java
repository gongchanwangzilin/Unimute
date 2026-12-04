package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 宿主包 child-first 与「我们定义的字节永远不带 signer」两条判据，外加持缝的注入摘要。
 *
 * <p>为什么这一条是硬阻塞：真启动实测 {@code class "net.minecraft.client.main.Main$2"'s signer
 * information does not match}——{@code 1.20.1.jar} 是 Mojang 签名 jar，同一 package 里只要一部分类由父加载器
 * 从签名 jar 拿（带 signer）、一部分由我们的加载器定义（不带 signer），JVM 的 {@code checkCerts} 就抛
 * {@code SecurityException}，整次加载当场结束。
 *
 * <p>夹具怎么造这个形状：一份带 {@code META-INF/*.SF|*.RSA|*.DSA|*.EC} 的宿主 jar（签名条目的形状），
 * 同一个 package 里两个类——一个只在 jar 里、一个走变换字节；父层挂一个<b>记账代理</b>，它自己也能从
 * 另一份 jar 里给出同名类（所以「问一下父层」真的会成功，测试不是靠父层恰好没有来蒙对）。三条断言：
 * 两个类都由我们的加载器定义；父层<b>一次都没被问到</b>{@code net.minecraft.*}/{@code com.mojang.*}/
 * 垫片包；我们定义的类没有 {@code ProtectionDomain}（因而没有 CodeSource、没有 signer）。
 *
 * <p>做不到的部分说清楚：真正的 {@code SecurityException} 需要一份用真实密钥签过的 jar，仓内没有
 * keystore，这里不退化成「造一个假的签名文件然后宣称验过了」。所以夹具验的是让那个检查<b>无从触发</b>的
 * 两个事实（零父层混源、零 signer），并留一组对照：同一个类让 {@code URLClassLoader} 自己 define 时，
 * {@code ProtectionDomain} 是存在的（在签名 jar 上它就是那份证书，也就是混源的来源）。
 *
 * <p>同一个文件里还有接缝的注入摘要（{@code launch} 的 {@code injection applied=…} 三行）：两条修复改的是
 * 同一段装配，夹具放在一起跑一次就够。
 */
class HostLoaderSignatureIsolationTest {

    private static final String PROBE_PKG = "net.minecraft.probe";
    private static final String MOJANG_PKG = "com.mojang.blaze3d";
    private static final String SHIM_PKG = "net.fabricmc.api";

    // ------------------------------------------------------------ (1) 签名隔离

    @Test
    void samePackageBothSidesStayInOurLoaderAndCarryNoSigner(@TempDir Path directory) throws Exception {
        Path hostJar = jar(directory.resolve("host.jar"), signedShapeHostJar());
        Path foreignJar = foreignJar(directory);

        List<String> requested = new ArrayList<>();
        try (AccountingParent parent = new AccountingParent(foreignJar);
                HostClassLoader loader = HostClassLoader.openWithParent(
                        hostJar,
                        Map.of(
                                internal(PROBE_PKG, "Shadowed"), markerClass(internal(PROBE_PKG, "Shadowed"), "from-transform"),
                                internal(SHIM_PKG, "ProbeShim"), markerClass(internal(SHIM_PKG, "ProbeShim"), "from-transform")),
                        Map.of(),
                        parent)) {
            assertEquals("from-transform", marker(loader, PROBE_PKG + ".Shadowed"), "变换字节优先上场");
            assertEquals("from-jar", marker(loader, PROBE_PKG + ".FromJar"), "jar 里的同包类必须由我们自己定义");
            assertEquals("from-jar-mojang", marker(loader, MOJANG_PKG + ".Pipeline"), "com.mojang 同样 child-first");
            assertEquals("from-transform", marker(loader, SHIM_PKG + ".ProbeShim"), "垫片包 child-first");

            Class<?> transformedSide = Class.forName(PROBE_PKG + ".Shadowed", false, loader);
            Class<?> jarSide = Class.forName(PROBE_PKG + ".FromJar", false, loader);
            assertSame(loader, transformedSide.getClassLoader(), "同一个 package 的两半必须同属一个加载器");
            assertSame(loader, jarSide.getClassLoader(), "同一个 package 的两半必须同属一个加载器");
            assertNull(transformedSide.getSigners(), "变换字节没有 signer");
            assertNull(jarSide.getSigners(), "我们自己读出来的 jar 字节也没有 signer");
            assertEquals(
                    0,
                    certificateCount(jarSide),
                    "证书数为 0 ⇒ checkCerts 永远没有可比的 signer，signer information does not match 无从触发");
            // 位置从「必须为 null」改成「就是本加载器的 jar」：模组读
            // getProtectionDomain().getCodeSource().getLocation() 是生态常见写法（找同目录资源/附属 jar），
            // 位置为 null 会在它的入口点第一次执行时 NPE（第九轮 S5PROBE 实测）。
            // 签名隔离不靠「没有位置」，靠证书恒为 null——checkCerts 比的是挂上去的证书，不是 location；
            // 上面 getSigners()==null 与 certificateCount==0 两条才是这条用例的真正判据。
            assertEquals(
                    hostJar.toUri().toURL(),
                    jarSide.getProtectionDomain().getCodeSource().getLocation(),
                    "我们 define 的类带位置（模组要读它），但不带证书");
            requested.addAll(parent.requested());
        }
        assertTrue(
                requested.stream().noneMatch(HostLoaderSignatureIsolationTest::isExclusive),
                "宿主独占包一次都不许问父加载器（问一次就可能拿到带 signer 的那份）: " + requested);

        // 对照：父层确实拿得出同名类，所以上面「没有委派」是真的发生了，不是父层恰好没有。
        try (URLClassLoader plain = new URLClassLoader(new URL[] {foreignJar.toUri().toURL()},
                ClassLoader.getPlatformClassLoader())) {
            assertEquals("from-parent", marker(plain, PROBE_PKG + ".FromJar"), "父层的同名类是可加载的");
            Class<?> viaUrl = Class.forName(PROBE_PKG + ".FromJar", false, plain);
            assertNotNull(
                    viaUrl.getProtectionDomain().getCodeSource().getLocation(),
                    "对照：让 URLClassLoader 自己 define 会把类挂到 jar 位置上——签名 jar 上那份 CodeSource 就是证书，"
                            + "也就是混源的来源");
        }
    }

    @Test
    void exclusivePackageNeverFallsBackToTheParentWhenBytesAreMissing(@TempDir Path directory) throws Exception {
        Path hostJar = jar(directory.resolve("host.jar"), Map.of(
                internal(PROBE_PKG, "FromJar") + ".class", markerClass(internal(PROBE_PKG, "FromJar"), "from-jar")));
        Path foreignJar = foreignJar(directory);

        try (AccountingParent parent = new AccountingParent(foreignJar);
                HostClassLoader loader = HostClassLoader.openWithParent(hostJar, Map.of(), Map.of(), parent)) {
            ClassNotFoundException absent = assertThrows(
                    ClassNotFoundException.class,
                    () -> loader.loadClass(PROBE_PKG + ".Absent"),
                    "独占包缺字节必须带码失败，不许回落父加载器（父层确实有这个类）");
            String message = String.valueOf(absent.getMessage());
            assertTrue(message.contains(HostClassLoader.CLASS_ABSENT), "失败必须带码: " + message);
            assertTrue(message.contains(PROBE_PKG + ".Absent"), "失败必须点名那个类: " + message);
            assertTrue(
                    parent.requested().stream().noneMatch(name -> name.endsWith(".Absent")),
                    "缺字节的独占类不许去问父层: " + parent.requested());
        }
    }

    @Test
    void platformClassesGoToTheParentAndAreNotCountedAsOurs(@TempDir Path directory) throws Exception {
        Path hostJar = jar(directory.resolve("host.jar"), Map.of(
                internal(PROBE_PKG, "FromJar") + ".class", markerClass(internal(PROBE_PKG, "FromJar"), "from-jar")));

        try (AccountingParent parent = new AccountingParent(foreignJar(directory));
                HostClassLoader loader = HostClassLoader.openWithParent(hostJar, Map.of(), Map.of(), parent)) {
            // 平台类必须加载成功：它们是 JDK 的，我们既没有也不该有它们的字节。
            for (String platform : List.of("java.lang.String", "java.lang.System", "java.lang.Thread",
                    "java.util.List", "javax.swing.JFrame")) {
                assertNotNull(
                        Class.forName(platform, false, loader),
                        "平台类必须由父加载器加载成功: " + platform);
                assertEquals(
                        platform,
                        parent.requested().stream()
                                .filter(platform::equals)
                                .findFirst()
                                .orElseThrow(() -> new AssertionError(
                                        "平台类没有走委派，" + platform + " 的记账里一条都没有: " + parent.requested())));
            }
            assertTrue(
                    parent.requested().contains("java.lang.System"),
                    "记账代理必须看到平台类的委派请求: " + parent.requested());
            assertTrue(
                    HostClassLoader.PLATFORM_PREFIXES.stream()
                            .noneMatch(prefix -> HostClassLoader.EXCLUSIVE_PREFIXES.stream()
                                    .anyMatch(exclusive -> exclusive.startsWith(prefix)
                                            || prefix.startsWith(exclusive))),
                    "平台包与宿主独占包不许重叠：重叠会把 String/Object 也算成「本该由我们提供」");
            assertEquals(
                    "from-jar",
                    marker(loader, PROBE_PKG + ".FromJar"),
                    "同一轮里独占包仍然由我们自己定义（委派只覆盖平台包）");
        }
    }

    @Test
    void signatureEntriesAreNotClassBytesAndReadableCheckAgrees(@TempDir Path directory) throws IOException {
        Path hostJar = jar(directory.resolve("host.jar"), signedShapeHostJar());
        assertEquals(
                Set.of(
                        internal(PROBE_PKG, "FromJar"),
                        internal(PROBE_PKG, "Shadowed"),
                        internal(MOJANG_PKG, "Pipeline")),
                Set.copyOf(HostClassLoader.readClasses(hostJar).keySet()),
                "META-INF/ 下的签名条目与 multi-release 变体都不算类字节");
        assertDoesNotThrow(
                () -> HostClassLoader.verifyReadable(hostJar),
                "只有可读的类条目才算「可读」；签名条目不该让校验改变判据");
    }

    @Test
    void ourShimPackageIsDefinedHereButSharedStateStaysSingleCopy(@TempDir Path directory) throws Exception {
        Path hostJar = jar(directory.resolve("host.jar"), Map.of(
                internal(PROBE_PKG, "FromJar") + ".class", markerClass(internal(PROBE_PKG, "FromJar"), "from-jar")));
        try (AccountingParent parent = new AccountingParent(foreignJar(directory));
                HostClassLoader loader = HostClassLoader.openWithParent(hostJar, Map.of(), Map.of(), parent)) {
            Class<?> modsButton = Class.forName("dev.unimute.host.builtin.ModsButton", false, loader);
            assertSame(loader, modsButton.getClassLoader(), "垫片包（含 builtin）必须由宿主加载器自己定义");
            Class<?> handle = Class.forName(HostLoaderHandle.class.getName(), false, loader);
            assertSame(
                    HostLoaderHandle.class,
                    handle,
                    "跨加载器共享的静态状态（登记句柄）必须只有一份：两份就是「写进去的那份没人读」");
        }
    }

    // ------------------------------------------------------------ (2) 接缝的注入摘要

    @Test
    void launchInjectionSummaryUsesLoaderMainFormat(@TempDir Path directory) throws Exception {
        Path hostJar = jar(directory.resolve("host.jar"), Map.of(
                "net/example/HostWidget.class", markerClass("net/example/HostWidget", "original")));
        Path modJar = jar(directory.resolve("probemod.jar"), Map.of(
                "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"probemod\",\"version\":\"1.0.0\"}"
                        .getBytes(StandardCharsets.UTF_8),
                "com/example/mixin/ProbeMixin.class", mixinClass("com/example/mixin/ProbeMixin")));
        InjectionWiring.Applied applied = InjectionWiring.apply(
                List.of(probeMod()), Map.of("probemod.jar", modJar), HostClassLoader.readClasses(hostJar));

        List<String> lines = new ArrayList<>();
        HostLauncher.reportInjection(applied, 12, 10, 2, lines::add);

        assertEquals("injection-class-table 12 (host=10 libraries=2)", lines.get(0), "类表行与 LoaderMain 同格式");
        assertEquals(
                "injection applied=" + applied.applied() + " located=" + applied.located() + " refused="
                        + applied.refused() + " classes=" + applied.transformedClasses().size(),
                lines.get(1),
                "计数行就是 Applied.summary()，与 LoaderMain 逐字一致");
        assertTrue(
                lines.get(1).matches("injection applied=\\d+ located=\\d+ refused=\\d+ classes=\\d+"),
                "计数行必须能被同一个解析器读懂: " + lines.get(1));
        assertEquals(
                applied.ledgerLines(),
                lines.subList(2, 2 + applied.ledgerLines().size()),
                "逐条台账原样落地，不重排、不加前缀");
        assertTrue(
                applied.ledgerLines().stream().allMatch(line -> line.startsWith("injection ")),
                "台账行形如 `injection <described>`: " + applied.ledgerLines());
        assertTrue(
                applied.ledger().stream()
                        .anyMatch(entry -> "com.example.mixin.ProbeMixin".equals(entry.mixinClass())
                                && entry.status() == InjectionEngine.Status.REFUSED),
                "夹具里这条 require=1 的注解零匹配，必须以 REFUSED 进台账——这一条要落在模组自己那一行上，"
                        + "聚合计数会被内置钩子的 TARGET_CLASS_ABSENT 垫高，验不出它: " + applied.ledgerLines());
        assertEquals(
                2 + applied.ledgerLines().size() + applied.gaps().size(),
                lines.size(),
                "摘要只由这四段构成: " + lines);
    }

    // ------------------------------------------------------------ fixtures

    /**
     * 父加载器记账代理：它自己能从另一份 jar 里给出同名类，同时记下每一次 {@code loadClass}。
     *
     * <p>「父层拿得出同名类」是这组夹具的关键——只有这样，「没有从父层加载」才是被证明的事实，
     * 而不是因为父层恰好缺这个类。
     */
    private static final class AccountingParent extends URLClassLoader {

        private final List<String> requested = Collections.synchronizedList(new ArrayList<>());

        AccountingParent(Path jar) throws IOException {
            super(new URL[] {jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            requested.add(name);
            return super.loadClass(name, resolve);
        }

        List<String> requested() {
            synchronized (requested) {
                return new ArrayList<>(requested);
            }
        }
    }

    /**
     * 签名 jar 的形状：同一 package 里两个类（一个只在 jar 里、一个靠变换字节），加上
     * {@code META-INF/} 下的签名条目与 multi-release 变体。
     *
     * <p>为什么不必是真签名：见类注释——夹具验的是「signer 无从产生」，不是「signer 校验器放过了谁」。
     */
    private static Map<String, byte[]> signedShapeHostJar() {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(internal(PROBE_PKG, "FromJar") + ".class", markerClass(internal(PROBE_PKG, "FromJar"), "from-jar"));
        entries.put(internal(PROBE_PKG, "Shadowed") + ".class", markerClass(internal(PROBE_PKG, "Shadowed"), "from-jar"));
        entries.put(
                internal(MOJANG_PKG, "Pipeline") + ".class", markerClass(internal(MOJANG_PKG, "Pipeline"), "from-jar-mojang"));
        entries.put("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
        for (String suffix : List.of("SF", "RSA", "DSA", "EC")) {
            entries.put("META-INF/PROBE." + suffix, ("Signature-Version: 1.0\n").getBytes(StandardCharsets.UTF_8));
        }
        entries.put(
                "META-INF/versions/9/" + internal(PROBE_PKG, "FromJar") + ".class",
                markerClass(internal(PROBE_PKG, "FromJar"), "from-multi-release"));
        entries.put("META-INF/versions/9/module-info.class", markerClass("module-info", "unused"));
        return entries;
    }

    /** 父层的同名类：每一份的 marker 都与宿主侧不同，加载到哪一份一眼可辨。 */
    private static Path foreignJar(Path directory) throws IOException {
        return jar(directory.resolve("parent.jar"), Map.of(
                internal(PROBE_PKG, "FromJar") + ".class", markerClass(internal(PROBE_PKG, "FromJar"), "from-parent"),
                internal(PROBE_PKG, "Shadowed") + ".class", markerClass(internal(PROBE_PKG, "Shadowed"), "from-parent"),
                internal(PROBE_PKG, "Absent") + ".class", markerClass(internal(PROBE_PKG, "Absent"), "from-parent"),
                internal(MOJANG_PKG, "Pipeline") + ".class", markerClass(internal(MOJANG_PKG, "Pipeline"), "from-parent"),
                internal(SHIM_PKG, "ProbeShim") + ".class", markerClass(internal(SHIM_PKG, "ProbeShim"), "from-parent")));
    }

    private static UmIr.Mod probeMod() {
        UmIr.MixinClass mixin = new UmIr.MixinClass(
                "com.example.mixin.ProbeMixin",
                "com/example/mixin/ProbeMixin.class",
                List.of(new UmIr.InjectionTarget(
                        "net.example.HostWidget",
                        "marker()Ljava/lang/String;",
                        UmIr.InjectionStrategy.MODIFY_ARG,
                        new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"))),
                new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"));
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("probemod.jar", "0".repeat(63) + "2", 1024L),
                new UmIr.Identity("probemod", "1.0.0", "probemod"),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        "probemod.mixins.json",
                        "probemod.mixins.json",
                        "com.example.mixin",
                        true,
                        List.of(),
                        List.of(mixin),
                        new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"))),
                List.of(),
                List.of());
    }

    private static boolean isExclusive(String binaryName) {
        String internal = binaryName.replace('.', '/');
        return HostClassLoader.EXCLUSIVE_PREFIXES.stream().anyMatch(internal::startsWith);
    }

    private static int certificateCount(Class<?> type) {
        java.security.CodeSource source = type.getProtectionDomain().getCodeSource();
        return source == null || source.getCertificates() == null ? 0 : source.getCertificates().length;
    }

    private static String internal(String binaryPackage, String simple) {
        return binaryPackage.replace('.', '/') + "/" + simple;
    }

    private static String marker(ClassLoader loader, String binaryName) throws Exception {
        Class<?> widget = Class.forName(binaryName, true, loader);
        return (String) widget.getMethod("marker").invoke(null);
    }

    /** 一个只有静态方法 {@code marker()} 的类：返回常量，用来区分「哪一份字节被定义了」。 */
    private static byte[] markerClass(String internalName, String marker) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                internalName,
                null,
                "java/lang/Object",
                null);
        MethodVisitor body = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "marker", "()Ljava/lang/String;", null, null);
        body.visitCode();
        body.visitLdcInsn(marker);
        body.visitInsn(Opcodes.ARETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一个声明了 {@code @Mixin} 的类，方法上挂一条本层不支持的 {@code @ModifyConstant}。 */
    private static byte[] mixinClass(String internalName) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                internalName,
                null,
                "java/lang/Object",
                null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        mixin.visit("targets", "net/example/HostWidget");
        mixin.visitEnd();
        MethodVisitor handler = writer.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "probe", "()V", null, null);
        AnnotationVisitor modifyConstant =
                handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/ModifyConstant;", false);
        modifyConstant.visit("method", "marker()Ljava/lang/String;");
        // require=1：上游的「至少匹配一处」。零匹配即失败，这条注解才会真的落到 REFUSED；
        // 缺省 0 是「没有计数要求」，那种零匹配只算缺席（不是被拒），验不了下面那句人话。
        modifyConstant.visit("require", 1);
        modifyConstant.visitEnd();
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 0);
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Path jar(Path jar, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(jar.getParent());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }
}
