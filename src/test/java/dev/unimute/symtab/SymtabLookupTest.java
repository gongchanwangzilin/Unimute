package dev.unimute.symtab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.ClauseRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 符号表的查询面：四种结局各一条，外加指纹闸门与谱系顺序。
 *
 * <p>用的全是**随包发布的真表**（{@code src/main/resources/symtab}），不是夹具：夹具能证明查询代码自洽，
 * 证明不了「这份数据里有这个符号」。断言里的符号名是从表里挑出来再抄进来的，不是猜的。
 *
 * <p>三条必须分开的结局：{@code ABSENT_IN_VERSION}（查过了，没有）、{@code VERSION_NOT_COVERED}（没这份表，没查）、
 * {@code EARLIEST_KNOWN} / {@code NOT_COMPARABLE_NAMESPACE}（有符号，但比不了新旧）。
 * 把它们并成一个 false 或一个「新增」，下游就会把「我们没数据」写进对模组的判决。
 */
class SymtabLookupTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path SYMTAB_DIR = REPOSITORY_ROOT.resolve("src/main/resources/symtab");

    /** 1.20.1 的 Minecraft 客户端主类（intermediary 名）。1.21.1 里还是同一个名字。 */
    private static final String MINECRAFT = "net/minecraft/class_310";

    /** 1.21.1 才出现的类，以及它自己的一个方法。 */
    private static final String ADDED_CLASS = "net/minecraft/class_21";
    private static final String ADDED_METHOD = "method_58453";
    private static final String ADDED_METHOD_DESCRIPTOR =
            "(Ljava/lang/String;Ljava/lang/String;ZIZZ)Lnet/minecraft/class_6880;";

    private static SymbolLookup classpath() throws IOException {
        return SymbolLookup.fromClasspath();
    }

    @Test
    void classAndMemberPresenceReadTheTableInsteadOfGuessing() throws IOException {
        SymbolLookup lookup = classpath();

        SymbolLookup.Presence klass = lookup.presenceOfClass("1.20.1", MINECRAFT);
        assertEquals(SymbolLookup.PresenceStatus.PRESENT, klass.status(), klass.detail());

        SymbolLookup.Presence member = lookup.presenceOfMember(
                "1.20.1", SymbolKind.METHOD, MINECRAFT, "<init>", "(Lnet/minecraft/class_542;)V");
        assertEquals(SymbolLookup.PresenceStatus.PRESENT, member.status(), member.detail());

        // 名字对、描述符不对，必须是「没有」——只按名字查会把另一个重载当成同一个成员。
        SymbolLookup.Presence wrongDescriptor = lookup.presenceOfMember(
                "1.20.1", SymbolKind.METHOD, MINECRAFT, "<init>", "(I)V");
        assertEquals(SymbolLookup.PresenceStatus.ABSENT_IN_VERSION, wrongDescriptor.status());
        assertEquals(SymtabCodes.SYMBOL_ABSENT, wrongDescriptor.code());

        // 名字对、种类不对（当成字段问），同样必须是「没有」。
        SymbolLookup.Presence wrongKind = lookup.presenceOfMember(
                "1.20.1", SymbolKind.FIELD, MINECRAFT, "<init>", "(Lnet/minecraft/class_542;)V");
        assertEquals(SymbolLookup.PresenceStatus.ABSENT_IN_VERSION, wrongKind.status());
    }

    @Test
    void absentSymbolAndUncoveredVersionAreTwoDifferentAnswers() throws IOException {
        SymbolLookup lookup = classpath();

        SymbolLookup.Presence absent = lookup.presenceOfClass("1.20.1", "net/minecraft/class_999999");
        SymbolLookup.Presence uncovered = lookup.presenceOfClass("1.19.4", "net/minecraft/class_310");

        assertEquals(SymbolLookup.PresenceStatus.ABSENT_IN_VERSION, absent.status());
        assertEquals(SymbolLookup.PresenceStatus.VERSION_NOT_COVERED, uncovered.status());
        assertEquals(SymtabCodes.SYMBOL_ABSENT, absent.code());
        assertEquals(SymtabCodes.VERSION_NOT_COVERED, uncovered.code());
        assertNotEquals(absent.code(), uncovered.code());
        assertNotEquals(absent.status(), uncovered.status());
        assertTrue(uncovered.detail().contains("不是「没有」"), uncovered.detail());
    }

    @Test
    void originSaysWhetherTheSymbolIsNewInThatVersion() throws IOException {
        SymbolLookup lookup = classpath();

        // 这个构造器 1.20.1 就有：应当是「本来就有」，并且点名比的那一版。
        SymbolLookup.Origin existing = lookup.originOfMember(
                "1.21.1", SymbolKind.METHOD, MINECRAFT, "<init>", "(Lnet/minecraft/class_542;)V");
        assertEquals(SymbolLookup.OriginStatus.PRESENT_SINCE, existing.status(), existing.detail());
        assertEquals("1.20.1", existing.baselineVersion());

        // 这个类与它的方法都是 1.21.1 才出现的。
        SymbolLookup.Origin addedClass = lookup.originOfClass("1.21.1", ADDED_CLASS);
        assertEquals(SymbolLookup.OriginStatus.ADDED_IN_VERSION, addedClass.status(), addedClass.detail());
        assertEquals("1.20.1", addedClass.baselineVersion());

        SymbolLookup.Origin addedMethod = lookup.originOfMember(
                "1.21.1", SymbolKind.METHOD, ADDED_CLASS, ADDED_METHOD, ADDED_METHOD_DESCRIPTOR);
        assertEquals(SymbolLookup.OriginStatus.ADDED_IN_VERSION, addedMethod.status(), addedMethod.detail());

        // 反过来问同一个符号在 1.20.1 的情况：那里根本没有它。
        SymbolLookup.Origin absentEarlier = lookup.originOfMember(
                "1.20.1", SymbolKind.METHOD, ADDED_CLASS, ADDED_METHOD, ADDED_METHOD_DESCRIPTOR);
        assertEquals(SymbolLookup.OriginStatus.ABSENT_IN_VERSION, absentEarlier.status());
    }

    @Test
    void crossNamespaceOriginIsRefusedInsteadOfGuessed() throws IOException {
        SymbolLookup lookup = classpath();

        // 26.3 是去混淆版本，符号叫 official 名；1.20.1/1.21.1 是 intermediary 名。
        // 硬比会把 26.3 的每一个符号都判成「新增」，所以这里必须是「不可比」。
        SymbolLookup.Presence present = lookup.presenceOfClass("26.3-snapshot-2", "net/minecraft/client/Minecraft");
        assertEquals(SymbolLookup.PresenceStatus.PRESENT, present.status(), present.detail());

        SymbolLookup.Origin origin = lookup.originOfClass("26.3-snapshot-2", "net/minecraft/client/Minecraft");
        assertEquals(SymbolLookup.OriginStatus.NOT_COMPARABLE_NAMESPACE, origin.status(), origin.detail());
        assertEquals(SymtabCodes.NOT_COMPARABLE_NAMESPACE, origin.code());
        assertTrue(origin.detail().contains("official"), origin.detail());
    }

    @Test
    void earliestKnownVersionDoesNotClaimTheSymbolIsNew() throws IOException {
        SymbolLookup lookup = classpath();

        SymbolLookup.Origin origin = lookup.originOfClass("1.20.1", MINECRAFT);
        assertEquals(SymbolLookup.OriginStatus.EARLIEST_KNOWN, origin.status(), origin.detail());
        assertTrue(origin.baselineVersion().isEmpty());
    }

    @Test
    void aTableWhoseFingerprintDoesNotMatchItsContentIsRefused(@TempDir Path directory) throws IOException {
        VersionLineage lineage = VersionLineage.fromDirectory(SYMTAB_DIR);
        Path original = SYMTAB_DIR.resolve(lineage.tableFile("1.20.1"));
        Path tampered = directory.resolve("1.20.1--000000000000.symtab.gz");
        Files.copy(original, tampered, StandardCopyOption.REPLACE_EXISTING);

        IOException error = assertThrows(IOException.class, () -> SymbolTable.load(tampered));
        assertTrue(error.getMessage().startsWith(SymtabCodes.CONTENT_FINGERPRINT_MISMATCH), error.getMessage());
    }

    @Test
    void lineageOrderComesFromTheDeclaredArrayNotFromStringOrder(@TempDir Path directory) throws IOException {
        // 字符串序里 "10.0" 在 "2.0" 之前；谱系声明的是 2.0 然后 10.0。判据只看声明。
        String lineage = """
                {
                  "format": "unimute-version-lineage/1",
                  "versions": ["2.0", "10.0"],
                  "tables": {"2.0": "2.0--000000000000.symtab.gz", "10.0": "10.0--000000000000.symtab.gz"}
                }
                """;
        Files.writeString(directory.resolve("lineage.json"), lineage, StandardCharsets.UTF_8);
        VersionLineage parsed = VersionLineage.fromDirectory(directory);

        assertEquals(0, parsed.position("2.0"));
        assertEquals(1, parsed.position("10.0"));
        assertEquals(java.util.List.of("2.0"), parsed.earlierVersions("10.0"));
        assertTrue(parsed.earlierVersions("2.0").isEmpty());
        assertEquals(-1, parsed.position("1.20.1"));
    }

    @Test
    void tableCountsMatchTheProvenanceWrittenBesideIt() throws IOException {
        SymbolLookup lookup = SymbolLookup.fromDirectory(SYMTAB_DIR);
        VersionLineage lineage = VersionLineage.fromDirectory(SYMTAB_DIR);
        ObjectMapper mapper = new ObjectMapper();

        for (String version : lookup.versions()) {
            String tableFile = lineage.tableFile(version);
            Path provenance = SYMTAB_DIR.resolve(tableFile.replace(".symtab.gz", ".provenance.json"));
            JsonNode declared = mapper.readTree(Files.readAllBytes(provenance));
            SymbolLookup.TableFacts facts = lookup.facts(version);

            assertEquals(declared.get("contentSha256").asText(), facts.contentSha256(), version + " 的内容指纹");
            assertEquals(declared.get("namespace").asText(), facts.namespace(), version + " 的命名空间");
            assertEquals(declared.at("/counts/classes").asLong(), facts.classes(), version + " 的类数");
            assertEquals(declared.at("/counts/members").asLong(), facts.members(), version + " 的成员数");
            assertEquals(declared.at("/counts/aliases").asLong(), facts.aliases(), version + " 的别名数");
            assertFalse(facts.contentSha256().isEmpty(), version + " 没有内容指纹");
        }
    }
}
