package net.minecraftforge.client.model.lighting;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.class_1920;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraft.class_324;
import net.minecraft.class_4587;
import net.minecraft.class_4588;
import net.minecraft.class_777;

/**
 * 光照提供者的基类（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.lighting.QuadLighter}）。
 *
 * <p>上游这个类做的是「Forge 自己算一遍顶点亮度与 lightmap」，替代原版 {@code ModelBlockRenderer} 的 AO 计算：
 * {@code setup(level,pos,state)} 先按方块状态缓存着色，{@code process(consumer,pose,quad,tintIndex)} 逐顶点
 * 算亮度/法线/lightmap 后写进 {@code VertexConsumer}。整套 400 多行，依赖
 * {@code LightTexture}、{@code Level#getBrightness(LightLayer,pos)}、{@code BlockColors#getColor(...)}、
 * {@code IQuadTransformer} 的顶点属性布局——其中 {@code IQuadTransformer} 我们还没有，
 * 而唯一会调用这套的 {@code ForgeModelBlockRenderer} 也还没落地（语料 0 引用）。
 *
 * <p><b>所以这里的边界是</b>：构造器与 {@code reset()} 是真实的（模组会 {@code new FlatQuadLighter(colors)}），
 * 而 {@code setup}/{@code process} 一旦被调用就**留痕一次并抛** {@code CLIENT_LIGHTING_UNIMPLEMENTED}。
 * 不写一份没核对过的光照数学：画错的亮度在游戏里表现为「有点暗」，而没有人能从那种现象反推出我们算错了。
 */
public abstract class QuadLighter {

    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private final class_324 colors;

    protected QuadLighter(class_324 colors) {
        this.colors = colors;
    }

    /** 上游：每个方块位置重算一次着色与光照（{@code QuadLighter} 内部缓存的是同一格）。 */
    public void setup(class_1920 level, class_2338 pos, class_2680 state) {
        throw unimplemented("setup");
    }

    /** 上游：把一个 quad 的 4 个顶点按当前光照写进 consumer。 */
    public void process(class_4588 consumer, class_4587.class_4665 pose, class_777 quad, int tintIndex) {
        throw unimplemented("process");
    }

    /** 上游：清掉按位置缓存的状态。这一步是纯内存操作，按上游语义实现。 */
    public void reset() {
        // 状态在 setup/process 里（当前不可用），此处没有可清的东西；保留方法是因为模组按上游会调它。
    }

    protected abstract void computeLightingAt(class_1920 level, class_2338 pos, class_2680 state);

    protected abstract float calculateBrightness(float[] position);

    protected abstract int calculateLightmap(float[] position, byte[] normal);

    protected abstract float calculateShade(float normalX, float normalY, float normalZ, boolean constantAmbientLight);

    /** 该 lightmap 值（上游在基类里有一份实现，逐 quad 复用）。 */
    protected int getLightColor(class_1920 level, class_2338 pos, class_2680 state) {
        throw unimplemented("getLightColor");
    }

    private static UnsupportedOperationException unimplemented(String member) {
        String key = "QuadLighter#" + member;
        if (REPORTED.add(key)) {
            System.out.println("CLIENT_LIGHTING_UNIMPLEMENTED: " + key
                    + " —— 本宿主没有 Forge 的光照重算（依赖 IQuadTransformer 顶点布局与 ForgeModelBlockRenderer），"
                    + "调用即抛，不写没核对过的亮度数学");
        }
        return new UnsupportedOperationException("CLIENT_LIGHTING_UNIMPLEMENTED: " + key);
    }
}
