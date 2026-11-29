package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 换皮包的两件事实：纹理真写出来了、{@code options.txt} 里真启用了它。
 *
 * <p>这两条都得有，缺一条的结果都是「玩家看到原版」：
 * 写了纹理但没启用，原版还画它自己那张；启用了但没有纹理，原版画到的是一张坏图。
 * 所以断言不只是「文件存在」，而是「能当 512×512 的图读出来」与「启用表里有这一条」。
 */
class BrandPackTest {

    @Test
    void writesAReadableTextureAndEnablesThePack(@TempDir Path gameDirectory) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);
        Files.writeString(gameDirectory.resolve("options.txt"),
                "version:3465\nresourcePacks:[\"vanilla\"]\nincompatibleResourcePacks:[]\n",
                StandardCharsets.UTF_8);

        BrandPack.install(gameDirectory, "Unimute 0.1.0 (1.20.1)", out);

        Path texture = gameDirectory.resolve("resourcepacks").resolve(BrandPack.PACK_ID)
                .resolve("assets/minecraft/textures/gui/title/mojangstudios.png");
        assertTrue(Files.isRegularFile(texture), "加载屏纹理必须写出来: " + texture);
        BufferedImage image = ImageIO.read(texture.toFile());
        assertEquals(512, image.getWidth(), "尺寸必须与原版一致，否则取样窗口错位");
        assertEquals(512, image.getHeight());
        assertEquals(0xFF10161C, image.getRGB(4, 4), "背景必须是我们的深色，而不是原版红底");

        List<String> options = Files.readAllLines(gameDirectory.resolve("options.txt"), StandardCharsets.UTF_8);
        String packs = options.stream().filter(line -> line.startsWith("resourcePacks:")).findFirst()
                .orElseThrow(() -> new AssertionError("options.txt 里没有 resourcePacks 行: " + options));
        assertEquals("resourcePacks:[\"vanilla\",\"file/" + BrandPack.PACK_ID + "\"]", packs,
                "原版那份必须留着，我们的条目追加在后面");
        assertTrue(buffer.toString(StandardCharsets.UTF_8).contains("UNIMUTE_UI pack="),
                "证据行要能看出装到哪、多大: " + buffer.toString(StandardCharsets.UTF_8));
    }

    @Test
    void enablingTwiceKeepsOneEntryAndOtherKeysUntouched(@TempDir Path gameDirectory) throws Exception {
        Path options = gameDirectory.resolve("options.txt");
        Files.writeString(options, "version:3465\nfov:0.0\nresourcePacks:[\"vanilla\"]\n",
                StandardCharsets.UTF_8);
        PrintStream out = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);

        BrandPack.install(gameDirectory, "Unimute 0.1.0 (1.20.1)", out);
        BrandPack.install(gameDirectory, "Unimute 0.1.0 (1.20.1)", out);

        List<String> lines = Files.readAllLines(options, StandardCharsets.UTF_8);
        assertTrue(lines.contains("fov:0.0"), "别的键一个都不许动: " + lines);
        assertEquals(1, lines.stream().filter(line -> line.startsWith("resourcePacks:")).count(),
                "只应有一行 resourcePacks: " + lines);
        assertTrue(lines.contains("resourcePacks:[\"vanilla\",\"file/unimute-ui\"]"),
                "重复安装不许把同一条追加两次: " + lines);
    }
}
