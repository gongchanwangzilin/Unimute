package dev.unimute.host.packs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Refusals;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/**
 * 资源层台账的三条判据：同名覆盖、合并语义、同族重复。
 *
 * <p>每条都对着语料里的真实形态（2026-12-02 UNIM-40：61441 条条目 / 8855 条同名，其中 8706 条是同一模组的
 * 两个加载器构建、131 条是 MC 自己合并的语义、18 条才是真·跨模组同名）。这里用合成 jar 把三类分开打，
 * 因为「同族」与「跨模组」在台账里走的是两条不同的出口：前者一行计数，后者逐条列。
 */
class ModResourceLedgerTest {

    @Test
    void samePathFromTwoModsIsAnOverrideAndTagsLangAreMerges() throws Exception {
        ModResourceIndex.Artifact alpha = artifact("alpha", "alpha-1.0.jar",
                "assets/minecraft/lang/en_us.json",
                "assets/alpha/textures/a.png",
                "data/alpha/tags/items/t.json");
        ModResourceIndex.Artifact beta = artifact("beta", "beta-1.0.jar",
                "assets/minecraft/lang/en_us.json",
                "assets/alpha/textures/a.png",
                "data/alpha/tags/items/t.json",
                "assets/beta/textures/b.png");

        PackLedger ledger = PackLedger.of(ModResourceIndex.scan(List.of(alpha, beta)));
        List<String> lines = ledger.lines();

        assertTrue(lines.contains("pack-override path=assets/alpha/textures/a.png winner=beta loser=alpha"),
                "同名纹理按包优先级先到者胜，台账要写出赢家与输家：" + lines);
        assertEquals(1, ledger.overrides(), "只有那一条纹理是覆盖：" + lines);
        assertTrue(lines.contains("pack-merge path=assets/minecraft/lang/en_us.json packs=alpha,beta"),
                "语言文件是合并语义，不能记成覆盖：" + lines);
        assertTrue(lines.contains("pack-merge path=data/alpha/tags/items/t.json packs=alpha,beta"),
                "标签是合并语义，两个包都提供同一标签是常态：" + lines);
        assertEquals(2, ledger.merges(), "两条合并路径：" + lines);
        assertEquals("pack-summary resources=5 data=2 overrides=1 merges=2 same_family=0 "
                + "illegal_paths=0 skipped=0 reasons:-", ledger.summary());
    }

    @Test
    void twoBuildsOfTheSameModAreOneCountedLineNotAFakeOverride() throws Exception {
        ModResourceIndex.Artifact forge = artifact("create", "create-1.20.1-6.0.8.jar",
                "assets/create/models/block/cog.json");
        ModResourceIndex.Artifact fabric = artifact("create", "create-fabric-1.20.1-6.0.8.jar",
                "assets/create/models/block/cog.json");

        PackLedger ledger = PackLedger.of(ModResourceIndex.scan(List.of(forge, fabric)));
        List<String> lines = ledger.lines();

        assertEquals(0, ledger.overrides(), "同一个 modId 的两份制品不是跨模组覆盖：" + lines);
        assertTrue(lines.contains("pack-same-family count=1（同 modId 的多份制品，不是跨模组覆盖）"),
                "同族重复只占一行计数：" + lines);
        assertFalse(lines.stream().anyMatch(line -> line.startsWith("pack-override")),
                "不许把它列成覆盖，否则摘要第一页全是噪声：" + lines);
    }

    @Test
    void illegalEntryNameIsRecordedButNeverServed() throws Exception {
        ModResourceIndex.Artifact hostile = artifact("evil", "evil-1.0.jar",
                "../../outside.png",
                "assets/evil/ok.png");

        ModResourceIndex index = ModResourceIndex.scan(List.of(hostile));
        PackLedger ledger = PackLedger.of(index);

        assertEquals(List.of("evil-1.0.jar!/../../outside.png"), index.illegalPaths(),
                "非法路径要带制品名与条目名：" + index.illegalPaths());
        assertEquals(1, index.resources().size(), "非法条目不许进索引：" + index.resources());
        assertTrue(ledger.lines().stream().anyMatch(line ->
                        line.startsWith("pack-illegal-path entry=evil-1.0.jar!/../../outside.png")),
                "台账要写出被跳过的条目：" + ledger.lines());
        assertTrue(ledger.summary().contains("skipped=1 reasons:illegal-path"),
                "跳过数要与理由一起给：" + ledger.summary());
    }

    @Test
    void malformedArchiveIsRefusedWithArtifactAndEntryNames() {
        ModResourceIndex.Artifact broken = new ModResourceIndex.Artifact("broken", "broken-1.0.jar",
                "not a zip at all".getBytes(StandardCharsets.UTF_8));

        ModResourceIndex.Rejected refused = assertThrows(ModResourceIndex.Rejected.class,
                () -> ModResourceIndex.scan(List.of(broken)));

        assertEquals(Refusals.MOD_ARCHIVE_UNREADABLE, refused.code(), "畸形 zip 是制品形态，用已登记的码");
        assertEquals("broken-1.0.jar", refused.artifact(), "拒绝必须点名制品");
        assertEquals("<central-directory>", refused.entry(),
                "连中央目录都读不出来时也要指出读到哪一步，不许写「未知」");
        assertTrue(refused.getMessage().contains("artifact=broken-1.0.jar"),
                "一行证据里要带制品名：" + refused.getMessage());
    }

    private static ModResourceIndex.Artifact artifact(String modId, String fileName, String... entries)
            throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            for (String entry : entries) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write(entry.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new ModResourceIndex.Artifact(modId, fileName, buffer.toByteArray());
    }
}
