package dev.unimute.boot.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;

/**
 * 「原版那张图换成我们的」：把一个只做换皮的内置资源包写进游戏目录，并在 {@code options.txt} 里启用它。
 *
 * <p><b>为什么是资源包而不是注入</b>：原版加载屏（{@code LoadingOverlay}）画的是
 * {@code minecraft:textures/gui/title/mojangstudios.png} 这一张 512×512 的图——整块红底就是这个纹理本身。
 * 换掉它等于换掉整块屏幕，不需要改原版任何一个类，也不和宿主的资源层抢位置：资源包是原版自己的机制，
 * 我们只是把包里那个文件放过去。
 *
 * <p><b>为什么在启动器里做</b>：这是启动器该负的责任（门面是我们的），而且它必须对每个玩家生效，
 * 不能只在某台机器上手工放过一次。同一份文件每次启动重写一遍，内容按字节比对，路径与内容都可复算。
 *
 * <p><b>写不进去就不许装作写进去了</b>：任何一步失败直接抛，由入口那层的统一收尾显示成「加载器缺陷」。
 * 换皮失败却静默继续，玩家看到的就是原版红屏——那正是这一轮要消掉的东西。
 */
public final class BrandPack {

    /** 资源包目录名，同时也是 {@code options.txt} 里的条目名（{@code file/unimute-ui}）。 */
    public static final String PACK_ID = "unimute-ui";

    /** 原版加载屏那张图的路径：换掉它就换掉了整块红屏。 */
    private static final String LOADING_TEXTURE = "assets/minecraft/textures/gui/title/mojangstudios.png";

    /** 原版那张图的尺寸；尺寸必须一致，否则加载屏的取样窗口会错位。 */
    private static final int TEXTURE_EDGE = 512;

    /** 1.20.1 的资源包格式号。 */
    private static final int PACK_FORMAT = 15;

    private static final String OPTIONS_KEY = "resourcePacks:";

    private static final Pattern QUOTED = Pattern.compile("\"([^\"]*)\"");

    private BrandPack() {}

    /**
     * 装包并启用，然后打一行可复算的证据。
     *
     * @param gameDirectory 游戏目录（沙箱运行目录）
     * @param version       版本串，画在图上；与窗口标题、主菜单左下角同一串
     * @param out           证据输出
     * @return 本次写出的纹理字节数
     */
    public static int install(Path gameDirectory, String version, PrintStream out) throws IOException {
        Path pack = gameDirectory.resolve("resourcepacks").resolve(PACK_ID);
        Path texture = pack.resolve(LOADING_TEXTURE);
        Files.createDirectories(texture.getParent());
        Files.writeString(pack.resolve("pack.mcmeta"), packMeta(), StandardCharsets.UTF_8);
        int bytes = writeTexture(texture, version);
        List<String> enabled = enableOptions(gameDirectory.resolve("options.txt"));
        out.println("UNIMUTE_UI pack=" + pack + " texture=" + texture + " size=" + TEXTURE_EDGE + "x"
                + TEXTURE_EDGE + " bytes=" + bytes + " resourcePacks=" + enabled);
        return bytes;
    }

    private static String packMeta() {
        return "{\"pack\":{\"pack_format\":" + PACK_FORMAT
                + ",\"description\":\"Unimute - 启动画面与品牌\"}}\n";
    }

    /**
     * 画我们的加载屏纹理。
     *
     * <p>原版这张图是整屏背景（铺满），所以我们画的是<b>一整块背景</b>而不是一个居中小图：
     * 深色底 + 一条品牌色的横线 + 我们的名字与副标题 + 右下角的版本串。
     */
    /** 烤进加载屏纹理的副标题：**早期上屏**，所以只能是 ASCII（含中文就是永久方块）。 */
    private static final String BAKED_SUBTITLE = "unified mod host";

    static int writeTexture(Path texture, String version) throws IOException {
        BufferedImage image = new BufferedImage(TEXTURE_EDGE, TEXTURE_EDGE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setColor(new Color(0x10161C));
        graphics.fillRect(0, 0, TEXTURE_EDGE, TEXTURE_EDGE);

        Font base = BootProgress.pickFont();
        graphics.setColor(new Color(0xE8E8E8));
        graphics.setFont(base.deriveFont(Font.BOLD, 64f));
        centre(graphics, "Unimute", 236);
        graphics.setColor(new Color(0x39C0B0));
        graphics.fillRect(96, 262, TEXTURE_EDGE - 192, 5);
        graphics.setColor(new Color(0x9AD1FF));
        graphics.setFont(base.deriveFont(Font.PLAIN, 24f));
        // 这条文案是**烤进 PNG** 的：字库选错就是永久方块（图已落盘，字库到位也变不回来）。
        // 所以与启动窗口同一条规矩——早期只许 ASCII，中文等我们捆了自己的 CJK 字体再说。
        SplashText.requireAscii("加载屏纹理副标题", BAKED_SUBTITLE);
        centre(graphics, BAKED_SUBTITLE, 306);
        graphics.setColor(new Color(0x8A8A8A));
        graphics.setFont(base.deriveFont(Font.PLAIN, 18f));
        SplashText.requireAscii("加载屏纹理版本串", version);
        centre(graphics, version, 434);
        graphics.dispose();

        Files.createDirectories(texture.getParent());
        ImageIO.write(image, "png", texture.toFile());
        return (int) Files.size(texture);
    }

    /** 把一行字画在水平正中，基线落在 {@code baseline}。 */
    private static void centre(Graphics2D graphics, String text, int baseline) {
        FontMetrics metrics = graphics.getFontMetrics();
        int x = (TEXTURE_EDGE - metrics.stringWidth(text)) / 2;
        graphics.drawString(text, x, baseline);
    }

    /**
     * 在 {@code options.txt} 里启用这个包，返回启用后的条目表（顺序原样保留）。
     *
     * <p>只动 {@code resourcePacks:} 那一行：其余键一个字节都不碰。文件不存在时按原版默认值新建，
     * 因为我们不写 {@code vanilla} 那份就只剩我们的包，原版资源全部消失——那是另一种「看不见东西」。
     */
    private static List<String> enableOptions(Path options) throws IOException {
        List<String> lines = Files.exists(options)
                ? new ArrayList<>(Files.readAllLines(options, StandardCharsets.UTF_8))
                : new ArrayList<>();
        String entry = "file/" + PACK_ID;
        String desired = OPTIONS_KEY + listOf(enabledPacks(lines, entry));
        boolean replaced = false;
        for (int index = 0; index < lines.size(); index++) {
            if (!lines.get(index).startsWith(OPTIONS_KEY)) {
                continue;
            }
            lines.set(index, desired);
            replaced = true;
            break;
        }
        if (!replaced) {
            lines.add(desired);
        }
        Files.write(options, lines, StandardCharsets.UTF_8);
        return enabledPacks(lines, entry);
    }

    /** 现有的启用表，保证 {@code vanilla} 在、我们的条目在。 */
    private static List<String> enabledPacks(List<String> lines, String entry) {
        Set<String> packs = new LinkedHashSet<>();
        packs.add("vanilla");
        for (String line : lines) {
            if (!line.startsWith(OPTIONS_KEY)) {
                continue;
            }
            Matcher quoted = QUOTED.matcher(line);
            while (quoted.find()) {
                packs.add(quoted.group(1));
            }
        }
        packs.add(entry);
        return List.copyOf(packs);
    }

    private static String listOf(List<String> values) {
        StringBuilder text = new StringBuilder("[");
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) {
                text.append(',');
            }
            text.append('"').append(values.get(index)).append('"');
        }
        return text.append(']').toString();
    }

    /** 没有图形环境（无头 CI）时连 AWT 字体都拿不到：这条明说，不静默跳过。 */
    public static boolean drawable() {
        return !GraphicsEnvironment.isHeadless();
    }
}
