package net.minecraftforge.client.extensions;

import net.minecraft.class_2960;

/**
 * {@code GuiGraphics} 的扩展接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.IForgeGuiGraphics}）。
 *
 * <p><b>常量全是真值</b>（上游原样抄写，逐字相同）：{@code DEFAULT_BACKGROUND_COLOR = 0xF0100010}、
 * {@code DEFAULT_BORDER_COLOR_START = 0x505000FF}、
 * {@code DEFAULT_BORDER_COLOR_END = (START & 0xFEFEFE) >> 1 | START & 0xFF000000}、
 * {@code UNDO_CHAR = "\u21B6"}、{@code RESET_CHAR = "\u2604"}、{@code VALID = "\u2714"}、
 * {@code INVALID = "\u2715"}、{@code TEXT_COLOR_CODES}（32 项，两档各 16 色）。
 * 模组会把它们当配色与图标字符直接用。
 *
 * <p>{@code getColorFromFormattingCharacter} 也是真值——纯数组查表，上游那行照抄。
 *
 * <p><b>{@code blit*} 里真正绘制的那三条未实现（抛带码异常）</b>：它们上游是十几个原版
 * {@code GuiGraphics#m_280218_blit}/{@code m_280411_blitScaled} 调用拼出来的九宫格/内切绘制。
 * 这些调用本身我们用不了：宿主没有 GuiGraphics 的绘制上下文（没有窗口、没有 RenderSystem 状态），
 * 而「按 1:1 的比例拼一遍调用」在没有真实渲染的情况下只会在第一帧抛另一种异常。
 * 它们的签名保留（模组编译与 {@code instanceof} 都需要），调用即响亮失败。
 */
public interface IForgeGuiGraphics {

    int DEFAULT_BACKGROUND_COLOR = 0xF0100010;
    int DEFAULT_BORDER_COLOR_START = 0x505000FF;
    int DEFAULT_BORDER_COLOR_END = (DEFAULT_BORDER_COLOR_START & 0xFEFEFE) >> 1 | DEFAULT_BORDER_COLOR_START & 0xFF000000;
    String UNDO_CHAR = "\u21B6";
    String RESET_CHAR = "\u2604";
    String VALID = "\u2714";
    String INVALID = "\u2715";
    int[] TEXT_COLOR_CODES = new int[] {
            0, 170, 43520, 43690, 11141120, 11141290, 16755200, 11184810,
            5592405, 5592575, 5635925, 5636095, 16733525, 16733695, 16777045, 16777215,
            0, 42, 10752, 10794, 2752512, 2752554, 2763264, 2763306,
            1381653, 1381695, 1392405, 1392447, 4134165, 4134207, 4144917, 4144959};

    /** 上游：{@code TEXT_COLOR_CODES[isLighter ? 小写索引 : 大写索引 + 16]}。 */
    default int getColorFromFormattingCharacter(char c, boolean isLighter) {
        return TEXT_COLOR_CODES[isLighter
                ? "0123456789abcdef".indexOf(c)
                : "0123456789abcdef".indexOf(c) + 16];
    }

    /** 上游：四边边框都取 {@code borderSize}，转手给十二参那条。 */
    default void blitWithBorder(class_2960 texture, int x, int y, int u, int v, int width, int height,
            int textureWidth, int textureHeight, int borderSize) {
        blitWithBorder(texture, x, y, u, v, width, height, textureWidth, textureHeight,
                borderSize, borderSize, borderSize, borderSize);
    }

    /** 上游真正绘制的那条（边框 + 拉伸填充）：见类注释，本宿主没有绘制上下文。 */
    default void blitWithBorder(class_2960 texture, int x, int y, int u, int v, int width, int height,
            int textureWidth, int textureHeight, int topBorder, int bottomBorder, int leftBorder, int rightBorder) {
        throw unimplemented("blitWithBorder/12");
    }

    /** 上游：居中，转手给九参那条。 */
    default void blitInscribed(class_2960 texture, int x, int y, int boundsWidth, int boundsHeight, int rectWidth,
            int rectHeight) {
        blitInscribed(texture, x, y, boundsWidth, boundsHeight, rectWidth, rectHeight, true, true);
    }

    /** 上游真正绘制的那条（按 bounds 等比内切）：见类注释，本宿主没有绘制上下文。 */
    default void blitInscribed(class_2960 texture, int x, int y, int boundsWidth, int boundsHeight, int rectWidth,
            int rectHeight, boolean centerX, boolean centerY) {
        throw unimplemented("blitInscribed/9");
    }

    /** 上游：转手给 {@code sliceWidth = sliceHeight = sliceSize} 那条重载（11 个 int）。 */
    default void blitNineSlicedSized(class_2960 texture, int x, int y, int width, int height, int sliceSize,
            int uWidth, int vHeight, int uOffset, int vOffset, int textureWidth, int textureHeight) {
        blitNineSlicedSized(texture, x, y, width, height, sliceSize, sliceSize, uWidth, vHeight, uOffset, vOffset,
                textureWidth, textureHeight);
    }

    /** 上游：转手给 {@code corner = edge = 给定切片} 的那条重载（12 个 int）。 */
    default void blitNineSlicedSized(class_2960 texture, int x, int y, int width, int height, int sliceWidth,
            int sliceHeight, int uWidth, int vHeight, int uOffset, int vOffset, int textureWidth, int textureHeight) {
        blitNineSlicedSized(texture, x, y, width, height, sliceWidth, sliceHeight, sliceWidth, sliceHeight,
                uWidth, vHeight, uOffset, vOffset, textureWidth, textureHeight);
    }

    /** 上游真正绘制的那条重载（14 个 int）：见类注释，本宿主没有绘制上下文。 */
    default void blitNineSlicedSized(class_2960 texture, int x, int y, int width, int height, int cornerWidth,
            int cornerHeight, int edgeWidth, int edgeHeight, int uWidth, int vHeight, int uOffset, int vOffset,
            int textureWidth, int textureHeight) {
        throw unimplemented("blitNineSlicedSized/14");
    }

    private static UnsupportedOperationException unimplemented(String member) {
        return new UnsupportedOperationException(
                "CLIENT_HUD_UNIMPLEMENTED: IForgeGuiGraphics#" + member
                        + " —— 上游是十几个 GuiGraphics blit 调用拼出的九宫格/内切绘制；本宿主没有绘制上下文"
                        + "（见本接口的类注释）");
    }
}
