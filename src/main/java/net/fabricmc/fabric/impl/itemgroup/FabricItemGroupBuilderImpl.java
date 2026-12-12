package net.fabricmc.fabric.impl.itemgroup;

import net.minecraft.class_1761;
import net.minecraft.class_2561;

/**
 * 上游 {@code fabric-item-group-api-v1 4.0.12+1802ada577}（Minecraft 1.20.1）的
 * {@code net.fabricmc.fabric.impl.itemgroup.FabricItemGroupBuilderImpl}。
 *
 * <p><b>依据</b>：同一个 jar 的 {@code javap -p -s} 与 {@code javap -p -c}（连同原版
 * {@code class_1761$class_7913} 的字段与方法表，取自 {@code libs/minecraft-1.20.1-intermediary.jar}）。
 *
 * <h2>对齐情况：三个成员全部按字节实现</h2>
 *
 * <ul>
 *   <li>构造器——{@code super(null, -1)} 后 {@code hasDisplayName = false}（上游字节码原样：
 *       {@code aconst_null} / {@code iconst_m1}）。</li>
 *   <li>{@code method_47321(Text)}（{@code displayName}）——先把 {@code hasDisplayName} 置真，
 *       再转发给父类同一个方法。</li>
 *   <li>{@code method_47324()}（{@code build()}）——没设过显示名就抛
 *       {@code IllegalStateException("No display name set for ItemGroup")}（消息文本照抄），
 *       否则调父类 {@code build()}。</li>
 * </ul>
 *
 * <p><b>与原版的差别就这两条</b>：原版 {@code ItemGroup.Builder} 不记显示名、也不拦空名，
 * 于是模组会造出一个无名页签而在界面上看不出来。这一层是我们按上游字节码补上的判据，不是我们另加的规矩。
 */
public final class FabricItemGroupBuilderImpl extends class_1761.class_7913 {

    private boolean hasDisplayName;

    public FabricItemGroupBuilderImpl() {
        super(null, -1);
        this.hasDisplayName = false;
    }

    @Override
    public class_1761.class_7913 method_47321(class_2561 displayName) {
        this.hasDisplayName = true;
        return super.method_47321(displayName);
    }

    @Override
    public class_1761 method_47324() {
        if (!hasDisplayName) {
            throw new IllegalStateException("No display name set for ItemGroup");
        }
        return super.method_47324();
    }
}
