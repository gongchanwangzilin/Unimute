package dev.unimute.inject.patch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * {@link ForgeVanillaPatchTable}：每一行的「原版字节里确实没有这个成员」必须在真实原版字节上重核一遍。
 *
 * <p>这条用例存在的理由只有一个：**表里的宿主名写错、或者成员其实原版就有，都不会在写表的时候报错。**
 * 前者取到不相干的类（交接文档里 {@code class_1797} 就是 {@code ItemCooldowns$CooldownInstance}，
 * 真正的 {@code Item} 是 {@code class_1792}），后者会让补丁往类里塞重复成员、JVM 直接
 * {@code ClassFormatError}。两种都只有拿真字节逐行问才会显形。
 */
class ForgeVanillaPatchTableTest {

    /** 与表里证据行写死的同一份字节：换 jar 就得重核整张表。 */
    private static final String VANILLA_JAR = "libs/minecraft-1.20.1-intermediary.jar";

    @Test
    void everyMemberIsAbsentFromTheRealVanillaBytes() throws IOException {
        List<String> problems = new ArrayList<>();
        try (ZipFile jar = new ZipFile(VANILLA_JAR)) {
            for (ForgeVanillaPatchTable.Entry entry : ForgeVanillaPatchTable.entries()) {
                ClassNode target = readEntry(jar, entry, problems);
                if (target == null) {
                    continue;
                }
                for (ClassPatchAppender.Member member : entry.members()) {
                    String key = member.name() + member.descriptor();
                    boolean present = declares(target, member);
                    // 两种落法的断言方向相反，混成一条会给「替换实现」那一档挂上一条它必然违反的期望：
                    // APPEND 要求原版没有（有就是重复成员），REPLACE 要求原版**有**（没有就无从替换）。
                    if (member.mode() == ClassPatchAppender.Mode.APPEND && present) {
                        problems.add(entry.targetClass() + " 原版里已经有 " + key
                                + "：这一行补上去就是重复成员，JVM 会以 ClassFormatError 拒绝整份字节");
                    }
                    if (member.mode() == ClassPatchAppender.Mode.REPLACE && !present) {
                        problems.add(entry.targetClass() + " 原版里没有 " + key
                                + "：标成「改实现」的成员必须在原版字节里存在，否则改的是空气");
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    @Test
    void vanillaJarIsTheOneTheEvidenceLinesCite() throws IOException {
        // 证据行里写的 sha 前缀必须还对得上：换了字节却留着旧证据，等于拿别人的结论当自己的。
        try (InputStream stream = java.nio.file.Files.newInputStream(java.nio.file.Path.of(VANILLA_JAR))) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = stream.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(String.format("%02x", b));
            }
            assertTrue(hex.toString().startsWith("34d604be01282a22"),
                    "原版 jar 的 sha256 变了（现在 " + hex.substring(0, 16) + "…），"
                            + "表里四条证据行的核对结论全部作废，必须重跑一遍再改证据行");
        } catch (java.security.NoSuchAlgorithmException missing) {
            throw new AssertionError("JDK 必须提供 SHA-256", missing);
        }
    }

    @Test
    void interfaceDefaultEntriesNameTheirDeclaringInterface() {
        for (ForgeVanillaPatchTable.Entry entry : ForgeVanillaPatchTable.entries()) {
            if (entry.kind() != ForgeVanillaPatchTable.Kind.INTERFACE_DEFAULT) {
                assertTrue(entry.declaredBy().equals(entry.targetClass()),
                        entry.targetClass() + " 标成类上补丁，却把声明方写成 " + entry.declaredBy());
                continue;
            }
            assertTrue(entry.declaredBy().startsWith("net/minecraftforge/"),
                    entry.targetClass() + " 标成接口 default，声明方必须是 Forge 的那个接口，实际写的是 "
                            + entry.declaredBy() + "——写成目标类本身就是把「接口 default」记成「类上补丁」");
            assertFalse(entry.declaredBy().equals(entry.targetClass()),
                    entry.targetClass() + " 标成接口 default，声明方却就是它自己");
        }
    }

    @Test
    void everyEntryCarriesBothEvidenceLines() {
        for (ForgeVanillaPatchTable.Entry entry : ForgeVanillaPatchTable.entries()) {
            assertFalse(entry.upstreamEvidence().isBlank(), entry.targetClass() + " 缺上游补丁段证据");
            assertFalse(entry.vanillaEvidence().isBlank(), entry.targetClass() + " 缺原版缺席证据");
        }
    }

    @Test
    void entriesAreSortedAndTargetsAreUnique() {
        List<String> targets = ForgeVanillaPatchTable.targetClasses();
        List<String> sorted = new ArrayList<>(new LinkedHashSet<>(targets));
        sorted.sort(String::compareTo);
        assertEquals(sorted, targets, "表按目标类内部名排序，且一个目标类只能有一行");
    }

    @Test
    void lookupOfAnUnlistedClassReturnsEmptyRatherThanGuessing() {
        assertTrue(ForgeVanillaPatchTable.membersOf("net/minecraft/class_999999").isEmpty());
        assertEquals(1, ForgeVanillaPatchTable.membersOf("net/minecraft/class_1792").size());
    }

    @Test
    void blankEvidenceIsRefusedAtConstruction() {
        ClassPatchAppender.Member member = new ClassPatchAppender.Member("x", "()V");
        IllegalArgumentException blankUpstream = assertThrows(IllegalArgumentException.class,
                () -> new ForgeVanillaPatchTable.Entry("net/minecraft/class_1", "x", "dev/unimute/patch/donor/X",
                        List.of(member), ForgeVanillaPatchTable.Kind.INTERFACE_DEFAULT,
                        "net/minecraftforge/common/extensions/IForgeItem", " ", "证据"));
        assertTrue(blankUpstream.getMessage().contains("upstreamEvidence"), blankUpstream.getMessage());

        IllegalArgumentException noMembers = assertThrows(IllegalArgumentException.class,
                () -> new ForgeVanillaPatchTable.Entry("net/minecraft/class_1", "x", "dev/unimute/patch/donor/X",
                        List.of(), ForgeVanillaPatchTable.Kind.INTERFACE_DEFAULT,
                        "net/minecraftforge/common/extensions/IForgeItem", "证据", "证据"));
        assertTrue(noMembers.getMessage().contains("没有任何成员"), noMembers.getMessage());

        IllegalArgumentException duplicate = assertThrows(IllegalArgumentException.class,
                () -> new ForgeVanillaPatchTable.Entry("net/minecraft/class_1", "x", "dev/unimute/patch/donor/X",
                        List.of(member, member), ForgeVanillaPatchTable.Kind.INTERFACE_DEFAULT,
                        "net/minecraftforge/common/extensions/IForgeItem", "证据", "证据"));
        assertTrue(duplicate.getMessage().contains("ClassFormatError"), duplicate.getMessage());
    }

    @Test
    void missingDonorIsRefusedRatherThanSilentlySkipped() throws IOException {
        byte[] vanilla;
        try (ZipFile jar = new ZipFile(VANILLA_JAR)) {
            try (InputStream stream = jar.getInputStream(jar.getEntry("net/minecraft/class_29.class"))) {
                vanilla = stream.readAllBytes();
            }
        }
        ClassPatchAppender.Result refused = ForgeVanillaPatchTable.applyTo(
                "net/minecraft/class_29", vanilla, donor -> null);
        assertFalse(refused.applied(), "来源类没装配时不许当成「不用补」");
        assertTrue(refused.detail().contains("PlayerDataStoragePatchDonor"), refused.detail());

        ClassPatchAppender.Result untouched =
                ForgeVanillaPatchTable.applyTo("net/minecraft/class_999999", vanilla, donor -> null);
        assertTrue(untouched.skipped(), "表里没有这个类时原样返回，且是一次显式跳过而不是成功");
    }

    private static ClassNode readEntry(ZipFile jar, ForgeVanillaPatchTable.Entry entry, List<String> problems)
            throws IOException {
        ZipEntry classFile = jar.getEntry(entry.targetClass() + ".class");
        if (classFile == null) {
            problems.add("原版 jar 里没有 " + entry.targetClass()
                    + "（" + entry.officialName() + "）：这一行的宿主内部名写错了，"
                    + "按它取字节只会取到空或者别的类");
            return null;
        }
        ClassNode node = new ClassNode();
        try (InputStream stream = jar.getInputStream(classFile)) {
            new ClassReader(stream.readAllBytes()).accept(node, 0);
        }
        return node;
    }

    private static boolean declares(ClassNode node, ClassPatchAppender.Member member) {
        if (member.isMethod()) {
            for (MethodNode method : node.methods) {
                if (method.name.equals(member.name()) && method.desc.equals(member.descriptor())) {
                    return true;
                }
            }
            return false;
        }
        for (FieldNode field : node.fields) {
            if (field.name.equals(member.name()) && field.desc.equals(member.descriptor())) {
                return true;
            }
        }
        return false;
    }
}
