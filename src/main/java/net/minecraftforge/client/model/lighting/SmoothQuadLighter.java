package net.minecraftforge.client.model.lighting;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.class_1920;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraft.class_324;

/**
 * 平滑光照（逐顶点插值，对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.lighting.SmoothQuadLighter}）。
 *
 * <p>语料在**构造器**里用它（{@code body}，1 个模组类），所以构造器是真值；
 * 其余成员与 {@link FlatQuadLighter} 一样是缺口（理由见 {@link QuadLighter} 的类注释）。
 */
public class SmoothQuadLighter extends QuadLighter {

    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    public SmoothQuadLighter(class_324 colors) {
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
        String key = "SmoothQuadLighter#" + member;
        if (REPORTED.add(key)) {
            System.out.println("CLIENT_LIGHTING_UNIMPLEMENTED: " + key
                    + " —— 本宿主没有 Forge 的光照重算，调用即抛（见 QuadLighter 的类注释）");
        }
        return new UnsupportedOperationException("CLIENT_LIGHTING_UNIMPLEMENTED: " + key);
    }
}
