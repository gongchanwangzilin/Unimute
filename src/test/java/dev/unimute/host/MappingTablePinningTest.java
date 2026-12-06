package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.MappingTables;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 映射表**指纹**核对：命中之后必须按发行物自带的清单核实际字节，四种结局各自一条用例。
 *
 * <p>为什么必须有这一条：`unimute-maps.properties` 是发行物自己写的指纹清单，而在本条之前
 * **它没有任何消费方**——表被换掉时没有人知道，症状最后出现在模组身上。所以这里把四种结局钉死：
 * 相符放行并计入核过数、改一个字节必拒、删一行必拒、开发树无清单只留痕不拒。
 */
class MappingTablePinningTest {

    private static final String SRG_TABLE = "srg-intermediary-ccccdddd.tiny";

    private static final String SPELL_TABLE = "mojmap-srg-eeeeffff.tiny";

    private static final String SRG_BODY = String.join("\n",
            "tiny\t2\t0\tsrg\tintermediary",
            "c\tnet/minecraft/src/C_5264_\tnet/minecraft/class_7924",
            "\tf\tLnet/minecraft/src/C_5264_;\tf_279569_\tfield_44688",
            "");

    private static final String SPELL_BODY = String.join("\n",
            "tiny\t2\t0\tmojmap\tsrg",
            "c\tnet/minecraft/resources/ResourceKey\tnet/minecraft/src/C_5264_",
            "\tf\tLnet/minecraft/resources/ResourceKey;\tCREATIVE_MODE_TAB\tf_279569_",
            "");

    private String previousRepoRoot;

    @AfterEach
    void reset() {
        MappingTables.resetForTest();
        System.clearProperty(MappingTables.JAR_PROPERTY);
        System.clearProperty(MappingTables.DIR_PROPERTY);
        if (previousRepoRoot == null) {
            System.clearProperty(MappingTables.REPO_ROOT_PROPERTY);
        } else {
            System.setProperty(MappingTables.REPO_ROOT_PROPERTY, previousRepoRoot);
        }
    }

    @Test
    void aMatchingManifestLetsTheTablesThroughAndCountsBoth(@TempDir Path directory) throws IOException {
        System.setProperty(MappingTables.JAR_PROPERTY, jar(directory, SRG_BODY, true, true).toString());

        MappingTables.Found srg = MappingTables.require("srg-intermediary-");
        MappingTables.Found spell = MappingTables.require("mojmap-srg-");

        assertTrue(srg.text().contains("f_279569_") && spell.text().contains("CREATIVE_MODE_TAB"),
                "核过指纹之后拿到的必须还是表本身的内容");
        assertEquals(
                "maps-verified=2/2 pinned=present source=classpath",
                MappingTables.verificationLine(),
                "自证行必须同时给核过数与加载数：只打 n 不算自证");
    }

    @Test
    void oneChangedByteIsRefusedWithTheTableNameAndBothHashes(@TempDir Path directory) throws IOException {
        // 清单按**原样**写，表体多一个字节：唯一变量就是「实际字节与清单不符」。
        System.setProperty(MappingTables.JAR_PROPERTY, jar(directory, SRG_BODY, false, true).toString());

        MappingTables.RefusedException refused = assertThrows(
                MappingTables.RefusedException.class,
                () -> MappingTables.require("srg-intermediary-"),
                "实际字节与清单不符必须拒绝加载，不许降级成警告");

        assertEquals(MappingTables.SHA_MISMATCH_CODE, refused.code(), "码必须是登记的那一个");
        assertTrue(refused.getMessage().contains(SRG_TABLE), "判决行必须点名是哪张表：" + refused.getMessage());
        assertTrue(refused.getMessage().contains("sha256="), "判决行必须给出实际 sha：" + refused.getMessage());
    }

    @Test
    void aTableWithoutItsManifestLineIsRefused(@TempDir Path directory) throws IOException {
        System.setProperty(MappingTables.JAR_PROPERTY, jar(directory, SRG_BODY, false, false).toString());

        MappingTables.RefusedException refused = assertThrows(
                MappingTables.RefusedException.class,
                () -> MappingTables.require("srg-intermediary-"),
                "表进了发行物却没登记，同样是发行缺陷，必须拒绝");

        assertEquals(MappingTables.UNPINNED_CODE, refused.code(), "码必须是登记的那一个");
        assertTrue(refused.getMessage().contains(SRG_TABLE), "判决行必须点名是哪张表：" + refused.getMessage());
    }

    @Test
    void aDevelopmentTreeWithoutAnyManifestIsOnlyRecordedNotRefused(@TempDir Path directory) throws IOException {
        Path maps = directory.resolve("maps");
        Files.createDirectories(maps);
        Files.writeString(maps.resolve(SRG_TABLE), SRG_BODY);
        Files.writeString(maps.resolve(SPELL_TABLE), SPELL_BODY);
        previousRepoRoot = System.getProperty(MappingTables.REPO_ROOT_PROPERTY);
        System.setProperty(MappingTables.REPO_ROOT_PROPERTY, directory.resolve("no-repo").toString());
        System.setProperty(MappingTables.DIR_PROPERTY, maps.toString());

        MappingTables.require("srg-intermediary-");
        MappingTables.require("mojmap-srg-");

        assertEquals(
                "maps-verified=0/2 pinned=absent source=filesystem",
                MappingTables.verificationLine(),
                "没有清单时放行但**不许**算通过：n 必须是 0，pinned 必须是 absent");
    }

    /**
     * 按 `loader-dist` 的规则造一个最小 jar：两张表 + 指纹清单。
     *
     * @param corruptTable 表体比清单多一个字节（清单按原样算）
     * @param pinSrg       清单里是否登记 `srg-intermediary-*` 那一行
     */
    private static Path jar(Path directory, String srgBody, boolean corruptTable, boolean pinSrg) throws IOException {
        Path file = directory.resolve("unimute-maps-test.jar");
        byte[] srgBytes = (corruptTable ? srgBody + "X" : srgBody).getBytes(StandardCharsets.UTF_8);
        byte[] spellBytes = SPELL_BODY.getBytes(StandardCharsets.UTF_8);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/unimute/maps/" + SRG_TABLE, srgBytes);
        entries.put("META-INF/unimute/maps/" + SPELL_TABLE, spellBytes);
        StringBuilder manifest = new StringBuilder();
        if (pinSrg) {
            manifest.append("map.").append(SRG_TABLE).append('=')
                    .append(sha256(srgBody.getBytes(StandardCharsets.UTF_8))).append(' ')
                    .append(srgBody.getBytes(StandardCharsets.UTF_8).length).append('\n');
        }
        manifest.append("map.").append(SPELL_TABLE).append('=')
                .append(sha256(spellBytes)).append(' ').append(spellBytes.length).append('\n');
        entries.put("META-INF/unimute-maps.properties", manifest.toString().getBytes(StandardCharsets.UTF_8));

        try (OutputStream raw = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(raw)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("这个 JVM 没有 SHA-256", impossible);
        }
    }
}
