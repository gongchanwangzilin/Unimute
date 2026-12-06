package dev.unimute.host.patch;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.StaticMemberPatch;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * donor 资源按**根相对**名字找（{@code META-INF/…}、{@code dev/unimute/…}），不是包相对。
 *
 * <p><b>为什么这条非有不可。</b>{@code Class.getResource("META-INF/x.properties")} 在名字不带前导斜杠时
 * 是**包相对**的：它去找 {@code dev/unimute/host/patch/META-INF/x.properties}。那里永远没有东西，
 * 于是 {@code donorsBundled()} 恒为 false——而症状是「这次分发没带 donor」，与「打包漏了」看不出区别。
 * 真机上就是这么差点蒙过去：入口 jar 里七个条目一个不少（`unzip -l` 数得出来），判据读的却是另一个路径。
 *
 * <p>夹具在临时目录里造一份**与发布形态一致**的 jar（{@code META-INF/…} 在根、donor 在
 * {@code dev/unimute/patch/donor/}），再用一个独立的加载器去读——验的是解析语义，不是我们自己的 classpath。
 */
class DonorResourceResolutionTest {

    private static final String PROVENANCE = "META-INF/unimute-patch-donors.properties";
    private static final String MAP = "META-INF/unimute-patch-donors.map";
    private static final String ENTRY = "dev/unimute/patch/donor/BrainPatchDonor.class";

    @Test
    void thePublishedLayoutIsFoundByRootRelativeNames(@TempDir Path directory) throws Exception {
        Path jar = publishedShape(directory);
        try (URLClassLoader loader = new URLClassLoader(
                new URL[] {jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            assertTrue(ForgePatchMembers.classpath() != null, "本类自己的加载器必须存在（否则资源从系统加载器找）");
            assertTrue(text(ForgePatchMembers.open(loader, PROVENANCE)).contains("unimute-patch-donors/1"),
                    "根相对名字必须找到 provenance 清单：这份清单在，donorsBundled() 才会为真");
            assertEquals(5, ForgePatchMembers.parseDonorMap(text(ForgePatchMembers.open(loader, MAP))).size(),
                    "名表同样要按根相对名字读到");
            assertArrayEquals(
                    Map.of(ENTRY, bytes("donor")).get(ENTRY),
                    ForgePatchMembers.open(loader, ENTRY).readAllBytes(),
                    "donor 条目也要按发布形态的路径读到");
        }
    }

    @Test
    void aPackageRelativeOnlyLayoutIsNotWhatWeLookFor(@TempDir Path directory) throws Exception {
        // 只在「包相对」的位置放一份：若哪天有人把它改回 Class.getResource，这里会被当成找到了。
        Path jar = jar(directory, "package-relative.jar", Map.of(
                "dev/unimute/host/patch/" + PROVENANCE, bytes("unimute-patch-donors/1")));
        try (URLClassLoader loader = new URLClassLoader(
                new URL[] {jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            assertFalse(loader.getResource(PROVENANCE) != null,
                    "包相对那份不在根相对位置上，加载器按根相对名查应当是找不到的");
            IllegalStateException refused = assertThrows(IllegalStateException.class,
                    () -> ForgePatchMembers.open(loader, PROVENANCE));
            assertTrue(refused.getMessage().contains(StaticMemberPatch.CLIENT_RENDER_TYPE_PATCH_ABSENT),
                    "找不到要带码拒，不许返回 null 让上层猜: " + refused.getMessage());
        }
    }

    // ---------------------------------------------------------------- 夹具

    /** 与 `unimute-loader.jar` 里一致的布局：META-INF 两个清单 + dev/unimute/patch/donor 五个条目。 */
    private static Path publishedShape(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(PROVENANCE, bytes(String.join("\n",
                "format=unimute-patch-donors/1",
                "source.forge.jar.sha256=fcf268af",
                "source.srg-intermediary.sha256=a11f5271",
                "generator.class.sha256=92b5c6e1")));
        entries.put(MAP, bytes(String.join("\n",
                "dev/unimute/patch/donor/BrainPatchDonor\tdev/unimute/patch/donor/BrainPatchDonor.class"
                        + "\tnet/minecraft/world/entity/ai/Brain",
                "dev/unimute/patch/donor/PlayerDataStoragePatchDonor"
                        + "\tdev/unimute/patch/donor/PlayerDataStoragePatchDonor.class"
                        + "\tnet/minecraft/world/level/storage/PlayerDataStorage",
                "dev/unimute/patch/donor/ItemPatchDonor\tdev/unimute/patch/donor/ItemPatchDonor.class"
                        + "\tnet/minecraftforge/common/extensions/IForgeItem",
                "dev/unimute/patch/donor/BlockPatchDonor\tdev/unimute/patch/donor/BlockPatchDonor.class"
                        + "\tnet/minecraftforge/common/extensions/IForgeBlock",
                "dev/unimute/patch/donor/BlockStateBasePatchDonor"
                        + "\tdev/unimute/patch/donor/BlockStateBasePatchDonor.class"
                        + "\tnet/minecraftforge/common/extensions/IForgeBlock")));
        entries.put(ENTRY, bytes("donor"));
        return jar(directory, "published-shape.jar", entries);
    }

    private static Path jar(Path directory, String fileName, Map<String, byte[]> entries) throws IOException {
        Path jar = directory.resolve(fileName);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }

    private static String text(InputStream in) throws IOException {
        try (InputStream stream = in) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
