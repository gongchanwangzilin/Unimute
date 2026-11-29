package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 泛型签名必须活过改写：真实客户端 jar 的字节，不是自造夹具。
 *
 * <p>为什么用真字节：这次丢的是**整份游戏**的 `Signature` 属性（类、字段、方法三处一起），
 * 症状由 Gson 的匿名 {@code TypeToken} 子类撞出来。自造一个「带签名的小类」只能证明我们的映射器
 * 对那一种形态成立，证明不了真实 jar 里那几万份字节。所以三条用例都从真实 jar 取类：
 * ① 匿名内部类的父类参数化签名；② 有形式类型参数与泛型返回值的类；③ 点式内部类签名（{@code Outer<TT;>.Inner}）。
 */
class SignatureMappingTest {

    private static final Path CLIENT_JAR = Path.of(
            "D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar");
    private static final Path MAPPINGS = Path.of(
            "C:/Users/Administrator/.capy/work/host-jar/maps/intermediary/mappings/mappings.tiny");

    @Test
    void anonymousInnerClassKeepsItsParentTypeArgument() throws IOException {
        assumeRealJar();
        IntermediaryNames names = IntermediaryNames.load(MAPPINGS, CLIENT_JAR);
        byte[] original = officialBytes(names.officialName("net/minecraft/class_315$1"));
        byte[] rewritten = new IntermediaryClassRewriter(names).rewrite(original);

        String signature = signatureOf(rewritten);
        assertNotNull(signature, "匿名 TypeToken 子类的父类参数化签名被抹掉了");
        assertTrue(signature.contains("TypeToken"), "签名内容必须还在，且是原来那份: " + signature);
        SignaturePreservation.requirePreserved("net/minecraft/class_315$1", original, rewritten);
    }

    @Test
    void classSignatureAndGenericMethodSignatureSurvive() throws IOException {
        assumeRealJar();
        IntermediaryNames names = IntermediaryNames.load(MAPPINGS, CLIENT_JAR);
        Map<String, String> withSignatures = scanOfficial(original -> signatureOf(original) != null, 1);
        assumeTrue(!withSignatures.isEmpty(), "真实 jar 里找不到带签名类的样本");
        String official = withSignatures.keySet().iterator().next();
        byte[] original = readOfficial(official);
        byte[] rewritten = new IntermediaryClassRewriter(names).rewrite(original);

        assertNotNull(signatureOf(rewritten), "类级签名在改写后消失: " + official);
        assertTrue(methodSignatures(rewritten) >= methodSignatures(original),
                "方法级泛型签名不许在改写后减少: " + official);
        SignaturePreservation.requirePreserved(names.mapClass(official), original, rewritten);
    }

    @Test
    void dottedInnerClassSignatureIsMapped() throws IOException {
        assumeRealJar();
        IntermediaryNames names = IntermediaryNames.load(MAPPINGS, CLIENT_JAR);
        Map<String, String> dotted = scanOfficial(original -> {
            String signature = signatureOf(original);
            return signature != null && signature.contains(">.");
        }, 1);
        assumeTrue(!dotted.isEmpty(), "真实 jar 里找不到点式内部类签名的样本");
        String official = dotted.keySet().iterator().next();
        byte[] original = readOfficial(official);
        byte[] rewritten = new IntermediaryClassRewriter(names).rewrite(original);

        assertNotNull(signatureOf(rewritten), "点式内部类签名在改写后消失: " + official);
        SignaturePreservation.requirePreserved(names.mapClass(official), original, rewritten);
    }

    @Test
    void losingASignatureIsRefusedNamingTheClassAndMember() throws IOException {
        assumeRealJar();
        IntermediaryNames names = IntermediaryNames.load(MAPPINGS, CLIENT_JAR);
        byte[] original = officialBytes(names.officialName("net/minecraft/class_315$1"));
        byte[] stripped = withoutSignatures(original);
        IllegalStateException lost = assertThrows(IllegalStateException.class,
                () -> SignaturePreservation.requirePreserved("net/minecraft/class_315$1", original, stripped));
        assertTrue(lost.getMessage().contains(HostFailure.WRITTEN_BYTECODE_INVALID),
                "丢签名必须走既有拒绝码: " + lost.getMessage());
        assertTrue(lost.getMessage().contains("net/minecraft/class_315$1"),
                "证据必须点名类: " + lost.getMessage());
    }

    private static void assumeRealJar() {
        assumeTrue(Files.isRegularFile(CLIENT_JAR) && Files.isRegularFile(MAPPINGS),
                "本机缺少真实客户端 jar 或映射表，跳过（这两条是验收项，不许在这里假装通过）");
    }

    private static byte[] officialBytes(String officialInternal) throws IOException {
        if (officialInternal == null) {
            throw new IOException("映射表里没有这个类（intermediary 名没对照）");
        }
        return readOfficial(officialInternal);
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

    private static Map<String, String> scanOfficial(SignaturePredicate wanted, int limit) throws IOException {
        Map<String, String> found = new TreeMap<>();
        try (ZipFile zip = new ZipFile(CLIENT_JAR.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements() && found.size() < limit) {
                var entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || name.startsWith("META-INF/")) {
                    continue;
                }
                byte[] bytes = zip.getInputStream(entry).readAllBytes();
                if (wanted.test(bytes)) {
                    found.put(name.substring(0, name.length() - ".class".length()), name);
                }
            }
        }
        return found;
    }

    private static String signatureOf(byte[] bytes) {
        String[] signature = new String[1];
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version, int access, String name, String written, String superName, String[] interfaces) {
                signature[0] = written;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return signature[0];
    }

    private static int methodSignatures(byte[] bytes) {
        int[] count = new int[1];
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (signature != null && !signature.isBlank()) {
                    count[0]++;
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return count[0];
    }

    /** 复刻「改写路径当年干的事」：把三处签名都写成 null，其余原样搬运。 */
    private static byte[] withoutSignatures(byte[] original) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visit(
                    int version, int access, String name, String signature, String superName, String[] interfaces) {
                super.visit(version, access, name, null, superName, interfaces);
            }

            @Override
            public FieldVisitor visitField(
                    int access, String name, String descriptor, String signature, Object value) {
                return super.visitField(access, name, descriptor, null, value);
            }

            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                return super.visitMethod(access, name, descriptor, null, exceptions);
            }
        }, 0);
        return writer.toByteArray();
    }

    private interface SignaturePredicate {
        boolean test(byte[] bytes);
    }
}
