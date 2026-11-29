package dev.unimute.inject;

import java.util.Optional;

/**
 * 「目标名 → 我方类表键」的翻译入口，由装配方注入。
 *
 * <p>注入引擎拿到的类表以<b>我方索引</b>的命名空间为键（intermediary）。Forge/NeoForge 制品里的
 * {@code @Mixin} 目标写的是 mojmap 名，两边对不上时，索引改得再对也进不了这次查找——L5 实测
 * BadOptimizations 在接上 mojmap 索引前后 {@code TARGET_CLASS_ABSENT} 都是 50，逐条相同，就是这件事。
 *
 * <p>引擎自己不建映射也不猜名字：翻译由调用方给，给的什么就是什么。四类结局分开，是因为归属不同：
 *
 * <ul>
 *   <li>{@link Outcome.Translated}：翻译成功，用它。</li>
 *   <li>{@link Outcome.ModOwnClass}：这是制品自己的类（模组把 Mixin 打在自己的类上是常见写法），
 *       不算缺失，按原名在制品字节里找。</li>
 *   <li>{@link Outcome.NotInVersion}：该命名空间我们索引<b>完整</b>，确实没有这个类 —— 模组指定了
 *       本版本不存在的东西，归模组。</li>
 *   <li>{@link Outcome.NotIndexed}：我们没覆盖这个命名空间 —— 我方账，绝不许当成模组的错。</li>
 * </ul>
 */
public interface TargetNameTranslation {

    /** 翻译一个目标类的内部名。实现必须是纯函数：同一个名字每次给同一个结局。 */
    Outcome translate(String requestedInternalName);

    /** 不接索引时的默认翻译：名字原样通过。行为与没有这个入口时逐字相同。 */
    TargetNameTranslation IDENTITY = requestedInternalName -> new Outcome.Translated(requestedInternalName);

    /**
     * 成员选择器的翻译：类名对上以后，选择器里写的成员名可能仍在另一套命名空间里。
     *
     * <p>默认不翻（空），此时成员名按字面量核对，行为与没有这个入口时逐字相同。返回空表示
     * 「这一处我不翻」，不是失败——调用方必须继续用原文核对，也不许把它当成「成员不存在」。
     *
     * @param translatedClassInternal 已经翻译过的目标类（内部名），成员名要按这个类的坐标系翻
     * @param requestedMember         制品里写的成员选择器，{@code name+descriptor}
     */
    default Optional<String> translateMember(String translatedClassInternal, String requestedMember) {
        return Optional.empty();
    }

    /** 一次翻译的结局。 */
    sealed interface Outcome {

        /** 翻译成功：{@code internalName} 是我方类表里的键。 */
        record Translated(String internalName) implements Outcome {

            public Translated {
                if (internalName == null || internalName.isBlank()) {
                    throw new IllegalArgumentException("translated.internalName 不得为空");
                }
            }
        }

        /** 制品自己的类：按原名找，缺失与否由制品的字节说了算。 */
        record ModOwnClass(String internalName) implements Outcome {

            public ModOwnClass {
                if (internalName == null || internalName.isBlank()) {
                    throw new IllegalArgumentException("modOwnClass.internalName 不得为空");
                }
            }
        }

        /** 该命名空间索引完整、且确实没有这个类：归模组缺陷。 */
        record NotInVersion(String requestedInternalName, String evidence) implements Outcome {

            public NotInVersion {
                if (evidence == null || evidence.isBlank()) {
                    throw new IllegalArgumentException("notInVersion.evidence 不得为空");
                }
            }
        }

        /** 我方索引没覆盖这个命名空间：归加载器缺陷，不许记成模组的错。 */
        record NotIndexed(String requestedInternalName, String evidence) implements Outcome {

            public NotIndexed {
                if (evidence == null || evidence.isBlank()) {
                    throw new IllegalArgumentException("notIndexed.evidence 不得为空");
                }
            }
        }
    }
}
