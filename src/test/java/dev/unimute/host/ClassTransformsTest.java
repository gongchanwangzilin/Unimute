package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * access 位白名单的两向判据：白名单内真摘掉、白名单外同形类保持原样。
 *
 * <p>只做「白名单内摘掉了」那一向是不够的——一个「凡是 {@code final} 都摘」的实现能让那一向全绿，而它把整份
 * 原版的 final 语义都放开了。所以这里同时验：
 * <ul>
 *   <li>白名单内：类级位真的少了，别的位一个没动；</li>
 *   <li>白名单外：<b>同形</b>（同样带 ACC_FINAL）的另一个类逐字节不变；</li>
 *   <li>不开洞：{@code Ingredient} 的 private 构造仍是 private，包内可见的嵌套类型 {@code class_1856$class_1859}
 *       完全没被碰过——Forge 也没给模组这两样能力。</li>
 * </ul>
 */
class ClassTransformsTest {

    private static final String VANILLA_JAR = "libs/minecraft-1.20.1-intermediary.jar";

    @Test
    void theRealIngredientLosesFinalAndKeepsEveryOtherClassBit() throws IOException {
        ClassNode before = read(vanilla("net/minecraft/class_1856"));
        assertTrue((before.access & Opcodes.ACC_FINAL) != 0, "前置：原版 class_1856 是 final");

        byte[] transformed = ClassTransforms.apply("net/minecraft/class_1856", vanilla("net/minecraft/class_1856"));
        ClassNode after = read(transformed);

        assertEquals(before.access & ~Opcodes.ACC_FINAL, after.access,
                "只许少 ACC_FINAL 这一位：多摘一位就是替上游改了别的语义");
        assertTrue(ClassTransforms.appliedLines().stream()
                        .anyMatch(line -> line.contains("target=net/minecraft/class_1856")
                                && line.contains("removed=ACC_FINAL")),
                "摘要那一节必须能读到这一行，实际: " + ClassTransforms.appliedLines());
    }

    @Test
    void theRealEnchantmentCategoryLosesAbstractSoItCanBeInstantiated() throws IOException {
        ClassNode before = read(vanilla("net/minecraft/class_1886"));
        assertTrue((before.access & Opcodes.ACC_ABSTRACT) != 0,
                "前置：原版 class_1886 是 ACC_ABSTRACT（14 个常量各带 body）");

        ClassNode after = read(ClassTransforms.apply("net/minecraft/class_1886", vanilla("net/minecraft/class_1886")));

        assertEquals(before.access & ~Opcodes.ACC_ABSTRACT, after.access,
                "摘掉 ABSTRACT 之外不许动别的位");
    }

    @Test
    void aSameShapedClassOutsideTheWhitelistIsReturnedUntouched() {
        byte[] outsider = syntheticFinalClass("net/minecraft/class_999999");

        byte[] result = ClassTransforms.apply("net/minecraft/class_999999", outsider);

        assertArrayEq(outsider, result, "白名单外一个字节都不许动——「凡是 final 都摘」正是这条要挡的形态");
        assertTrue(ClassTransforms.appliedLines().stream().noneMatch(line -> line.contains("class_999999")),
                "白名单外不许出现在「我们改了什么」那一节里");
    }

    @Test
    void aPrivateConstructorStaysPrivateAndANestedTypeIsNotTouched() throws IOException {
        ClassNode ingredient = read(ClassTransforms.apply("net/minecraft/class_1856", vanilla("net/minecraft/class_1856")));
        MethodNode constructor = ingredient.methods.stream()
                .filter(method -> method.name.equals("<init>")).findFirst()
                .orElseThrow(() -> new AssertionError("class_1856 没有构造器"));
        assertTrue((constructor.access & Opcodes.ACC_PRIVATE) != 0,
                "private 构造不开洞：Forge 也没给模组直接 new Ingredient 的能力，替它开就是替上游扩面");

        byte[] nested = vanilla("net/minecraft/class_1856$class_1859");
        byte[] nestedAfter = ClassTransforms.apply("net/minecraft/class_1856$class_1859", nested);
        assertArrayEq(nested, nestedAfter, "包内可见的嵌套类型不在白名单里，必须逐字节不变");
        assertEquals(0x0600, read(nested).access, "同一份字节：接口的包内可见（INTERFACE|ABSTRACT）原样保留");
    }

    @Test
    void everyWhitelistedRuleCitesAClauseThatExists() throws IOException {
        String clauses = Files.readString(Path.of("contracts", "clauses.json"), StandardCharsets.UTF_8);
        for (ClassTransforms.Rule rule : ClassTransforms.rules()) {
            assertTrue(clauses.contains("\"" + rule.clause() + "\""),
                    rule.internalName() + " 挂的条款 " + rule.clause() + " 不在 contracts/clauses.json 里："
                            + "引用不到执行器的条款等于没有");
            assertFalse(rule.reason().isBlank(), rule.internalName() + " 的 reason 是空的：没有证据的摘位不许进表");
            assertFalse(rule.internalName().contains("$"),
                    "白名单只管类级：嵌套类型（" + rule.internalName() + "）不许靠摘位开洞");
        }
    }

    @Test
    void installIsSelfEvidentEvenWithZeroHits() {
        ClassTransforms.install();
        // install 是幂等的（多个装配入口各调一次）；这里只断言它不抛——自证行的内容由上面几条覆盖。
        assertFalse(ClassTransforms.rules().isEmpty(), "白名单为空时 install 也要照打 entries=0，但两处入口都空说明表被删了");
    }

    // ---------------------------------------------------------------- 夹具

    private static byte[] vanilla(String internalName) throws IOException {
        try (ZipFile jar = new ZipFile(VANILLA_JAR)) {
            ZipEntry entry = jar.getEntry(internalName + ".class");
            assertTrue(entry != null, VANILLA_JAR + " 里必须有 " + internalName);
            return jar.getInputStream(entry).readAllBytes();
        }
    }

    private static byte[] syntheticFinalClass(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
                internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static void assertArrayEq(byte[] expected, byte[] actual, String message) {
        assertArrayEquals(expected, actual, message);
    }
}
