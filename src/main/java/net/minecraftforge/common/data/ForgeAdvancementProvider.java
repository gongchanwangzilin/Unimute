package net.minecraftforge.common.data;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import net.minecraft.class_161;
import net.minecraft.class_2409;
import net.minecraft.class_7225;
import net.minecraft.class_7784;
import net.minecraft.class_7785;

/**
 * 带 {@link ExistingFileHelper} 的进度生成器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.data.ForgeAdvancementProvider}）。
 *
 * <p>原版的 {@code class_2409}（{@code AdvancementProvider}）只收 {@code List<class_7785>}，子 provider 拿不到
 * 「这个文件存在吗」的查询器；Forge 这一层把 {@link AdvancementGenerator} 包成 {@code class_7785}，
 * 顺便把 {@link ExistingFileHelper} 带进去。我们的 {@link ExistingFileHelper} 已在仓内，
 * 所以这一层可以照上游真实现，不留缺口。
 *
 * <p><b>谁读它</b>：模组的 {@code GatherDataEvent} 里 new 它并传自己的 {@link AdvancementGenerator} 列表。
 *
 * <p><b>语义对齐点</b>：构造器把生成器逐个 {@code toSubProvider(existingFileHelper)} 后交给父类，
 * <b>不做</b>额外缓存或惰性化；{@code toSubProvider} 的默认实现是把 {@code existingFileHelper} 绑进 lambda，
 * 与上游逐字相同（上游就是 `(registries, saver) -> this.generate(registries, saver, existingFileHelper)`）。
 *
 * <p>继承判定：父类型 {@code class_2409} 经 {@code javap} 为 {@code public class … implements class_2405}，
 * 非 final、构造器 public，故是 **A（真实现）**，不需要字节码加宽。
 */
public class ForgeAdvancementProvider extends class_2409 {

    public ForgeAdvancementProvider(class_7784 output, CompletableFuture<class_7225.class_7874> registries,
            ExistingFileHelper existingFileHelper, List<AdvancementGenerator> subProviders) {
        super(output, registries, subProviders.stream()
                .map(generator -> generator.toSubProvider(existingFileHelper))
                .toList());
    }

    /**
     * 与 {@code class_7785} 平行、但多一个 {@link ExistingFileHelper} 的生成器。
     */
    public interface AdvancementGenerator {

        /**
         * 生成一个模组的进度。建议经
         * {@code net.minecraftforge.common.extensions.IForgeAdvancementBuilder#save(Consumer, ResourceLocation, ExistingFileHelper)}
         * 构建并落盘。
         */
        void generate(class_7225.class_7874 registries, Consumer<class_161> saver, ExistingFileHelper existingFileHelper);

        /**
         * 把本生成器包成原版的 {@code class_7785}。
         */
        default class_7785 toSubProvider(ExistingFileHelper existingFileHelper) {
            return (registries, saver) -> this.generate(registries, saver, existingFileHelper);
        }
    }
}
