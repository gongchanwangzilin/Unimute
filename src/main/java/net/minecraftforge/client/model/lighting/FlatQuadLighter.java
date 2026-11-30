package net.minecraftforge.client.model.lighting;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.class_1920;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraft.class_324;

/**
 * 「平光」光照（每个 quad 一个亮度，等价于原版不用 AO 的那条路；对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.lighting.FlatQuadLighter}）。
 *
 * <p>语料在**构造器**里用它（{@code body}，1 个模组类）：模组 {@code new FlatQuadLighter(blockColors)} 后
 * 交给渲染器。构造器是真值（把 {@code BlockColors} 交上去即可）；
 * 三个计算方法与 {@link QuadLighter#setup}/{@link QuadLighter#process} 一样是缺口——
 * 理由写在 {@link QuadLighter} 的类注释里（没有 {@code IQuadTransformer} 与 {@code ForgeModelBlockRenderer}，
 * 而我们不愿意写一份没核对过的光照数学）。
 */
public class FlatQuadLighter extends QuadLighter {

    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    public FlatQuadLighter(class_324 colors) {
        super(colors);
    }

    @Override
    protected void computeLightingAt(class_1920 level, class_2338 pos, class_2680 state) {
        throw unimplemented("computeLightingAt");
    }

    @Override
    protected float calculateBrightness(float[] position) {
        throw unimplemented("calculateBrightness");
    }

    @Override
    protected int calculateLightmap(float[] position, byte[] normal) {
        throw unimplemented("calculateLightmap");
    }

    @Override
    protected float calculateShade(float normalX, float normalY, float normalZ, boolean constantAmbientLight) {
        throw unimplemented("calculateShade");
    }

    private static UnsupportedOperationException unimplemented(String member) {
        String key = "FlatQuadLighter#" + member;
        if (REPORTED.add(key)) {
            System.out.println("CLIENT_LIGHTING_UNIMPLEMENTED: " + key
                    + " —— 本宿主没有 Forge 的光照重算，调用即抛（见 QuadLighter 的类注释）");
        }
        return new UnsupportedOperationException("CLIENT_LIGHTING_UNIMPLEMENTED: " + key);
    }
}
