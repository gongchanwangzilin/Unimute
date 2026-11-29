package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.unimute.host.WrittenBytecodeVerification.WrittenBytecodeInvalid;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 原版 jar 里的**每一个**类都必须过改写器，不是「对照表里改得动名字的类」才过。
 *
 * <p>这条事故的形状：{@code com/mojang/blaze3d/systems/RenderSystem} 的名字本来就是明文，对照表里
 * 没有 {@code c} 行给它起 {@code class_} 名，于是 {@code covers} 判它「不是游戏类」，字节走原始 jar 那条路
 * 直接 define 出去——它的名字没变（看不出来），但方法描述符里 {@code ()Lapv$a;} 原样带进运行期，
 * 调用方按 {@code ()Lnet/minecraft/class_7576$class_7577;} 解析就得到 {@code NoSuchMethodError}，
 * 而错误指向模组。
 *
 * <p>四条用例都打真实客户端 jar 的字节（缺 jar 时 assume 跳过，不假装通过）：
 * ① 明文名的类的描述符被改写；② 名字本身要变的类照样通；
 * ③ 原版 jar 的类一个不少地被本路径承接；④ 残留判据真的会在**没改写**的字节上拒一次。
 */
class GameClassRewritingTest {

    private static final Path CLIENT_JAR = Path.of(
            "D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar");
    private static final Path MAPPINGS = Path.of(
            "C:/Users/Administrator/.capy/work/host-jar/maps/intermediary/mappings/mappings.tiny");

    /** RenderSystem 的 {@code initBackendSystem}：返回类型必须被改写，否则运行期按 intermediary 名解析不到。 */
    private static final String RENDER_SYSTEM = "com/mojang/blaze3d/systems/RenderSystem";
    private static final String INIT_BACKEND_SYSTEM = "initBackendSystem";
    private static final String MAPPED_RETURN = "()Lnet/minecraft/class_7576$class_7577;";

    @Test
    void plainNamedClassStillHasItsDescriptorsRewritten() throws IOException {
        assumeRealJar();
        RemappedGameClasses game = game();
        byte[] rewritten = game.bytes(RENDER_SYSTEM);

        assertNotNull(rewritten, "原版 jar 里的类必须由本路径给出，不许落到原始字节那条路: " + RENDER_SYSTEM);
        assertEquals(MAPPED_RETURN, methodDescriptor(rewritten, INIT_BACKEND_SYSTEM),
                "名字本身是明文，但它引用的混淆类型必须改写: " + RENDER_SYSTEM + "#" + INIT_BACKEND_SYSTEM);
    }

    /** 名字本身要变的类走同一条路：两条路都通才算真的只有一条路。 */
    @Test
    void nameChangingClassIsServedThroughTheSamePath() throws IOException {
        assumeRealJar();
        IntermediaryNames names = names();
        RemappedGameClasses game = RemappedGameClasses.prepare(HostClassLoader.readClasses(CLIENT_JAR), names, java.util.List.of());

        String intermediary = names.mapClass("ejq$b");
        assertEquals("net/minecraft/class_4877$class_4320", intermediary,
                "映射表里 ejq$b 的 intermediary 名变了，夹具前提就没了");
        byte[] rewritten = game.bytes(intermediary);
        assertNotNull(rewritten, "名字要变的类也必须由本路径给出: " + intermediary);
        assertTrue(signatureOf(rewritten).contains("L" + intermediary + ";"),
                "父类参数化签名里的名字必须一起换掉: " + signatureOf(rewritten));
    }

    /** 原版 jar 的类一个不少：{@code allBytes()} 是注入层的输入，缺一类就是注入层看不见一类。 */
    @Test
    void everyClientJarClassIsServed() throws IOException {
        assumeRealJar();
        IntermediaryNames names = names();
        Map<String, byte[]> official = HostClassLoader.readClasses(CLIENT_JAR);
        Map<String, byte[]> all = RemappedGameClasses.prepare(official, names, java.util.List.of()).allBytes();
        assertEquals(official.size(), all.size(),
                "原版 jar 里 " + official.size() + " 个类，本路径只承接了 " + all.size() + " 个");
        for (String officialName : official.keySet()) {
            String intermediary = names.mapClass(officialName);
            assertTrue(all.containsKey(intermediary), "这个类没被承接: " + officialName + " → " + intermediary);
        }
    }

    /**
     * 残留判据必须能在「没改写」的字节上真的拒一次——否则它只是个恒真的装饰。
     *
     * <p>同一份字节改写之后必须放过：唯一变量是有没有过改写器。
     */
    @Test
    void residueCheckRejectsUnrewrittenBytesAndAcceptsRewrittenOnes() throws IOException {
        assumeRealJar();
        IntermediaryNames names = names();
        byte[] raw = readOfficial(RENDER_SYSTEM);
        byte[] rewritten = game().bytes(RENDER_SYSTEM);

        WrittenBytecodeInvalid refused = assertThrows(
                WrittenBytecodeInvalid.class,
                () -> ObfuscatedNameResidue.requireNone(RENDER_SYSTEM, raw, names),
                "没走改写器的字节里带着混淆名，必须被拒");
        assertTrue(refused.getMessage().contains("apv$a"),
                "拒绝要指名残留的那个混淆名，否则读的人不知道漏了谁: " + refused.getMessage());
        assertDoesNotThrow(() -> ObfuscatedNameResidue.requireNone(RENDER_SYSTEM, rewritten, names),
                "改写过的同一份字节必须放过");
    }

    private static RemappedGameClasses game() throws IOException {
        return RemappedGameClasses.prepare(HostClassLoader.readClasses(CLIENT_JAR), names(), java.util.List.of());
    }

    private static IntermediaryNames names() throws IOException {
        return IntermediaryNames.load(MAPPINGS, CLIENT_JAR);
    }

    private static void assumeRealJar() {
        assumeTrue(Files.isRegularFile(CLIENT_JAR) && Files.isRegularFile(MAPPINGS),
                "本机缺少真实客户端 jar 或映射表，跳过（这四条是验收项，不许在这里假装通过）");
    }

    private static byte[] readOfficial(String officialInternal) throws IOException {
        try (ZipFile zip = new ZipFile(CLIENT_JAR.toFile())) {
            var entry = zip.getEntry(officialInternal + ".class");
            if (entry == null) {
                throw new IOException("真实客户端 jar 里没有这个类: " + officialInternal);
            }
            return zip.getInputStream(entry).readAllBytes();
        }
    }

    private static String methodDescriptor(byte[] bytes, String methodName) {
        StringBuilder found = new StringBuilder();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (found.isEmpty() && name.equals(methodName)) {
                    found.append(descriptor);
                }
                return null;
            }
        }, 0);
        return found.toString();
    }

    private static String signatureOf(byte[] bytes) {
        StringBuilder found = new StringBuilder();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version, int access, String name, String signature, String superName, String[] interfaces) {
                if (signature != null) {
                    found.append(signature);
                }
            }
        }, 0);
        return found.toString();
    }
}
