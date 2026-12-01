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
     * 成员名的翻译：类名对上以后，选择器里写的成员名可能仍在另一套命名空间里。
     *
     * <p>默认不翻（空），此时成员名按字面量核对，行为与没有这个入口时逐字相同。返回空表示
     * 「这一处我不翻」，不是失败——调用方必须继续用原文核对，也不许把它当成「成员不存在」。
     *
     * <p><b>为什么按名字进、按名字出</b>：描述符是调用方自己算出来的（{@code @Accessor} 取处理器
     * 返回类型、{@code @Invoker} 取处理器描述符），翻译只该换名字。让接口回一个整串，调用方就得再把
     * 它拆开——而真实 refmap 的键有「裸名」「名字+描述符」「名字:描述符」三种写法，拆回来这一步
     * 已经在语料上踩过一次（左侧字段 {@code leftPos} 被拆成 {@code leftPosI}）。
     *
     * <p><b>为什么要 mixin 类</b>：refmap 的键是<b>混合类</b>，不是目标类（同一份 refmap 里两个 mixer
     * 对同一目标类写同一个名字，映射可以不同）。
     *
     * @param mixinClassInternal      混合类的内部名（refmap 的键）
     * @param translatedClassInternal 已经翻译过的目标类（内部名），成员名要按这个类的坐标系翻
     * @param name                    制品里写的成员名
     * @param descriptor              调用方算出的成员描述符，翻译只按它校验，不改它
     */
    default Optional<String> translateMemberName(
            String mixinClassInternal, String translatedClassInternal, String name, String descriptor) {
        return Optional.empty();
    }

    /**
     * 裸名选择器（{@code method = "tick"}：没有括号也没有描述符）的翻译：<b>一组</b>宿主名，不是单个。
     *
     * <p>为什么必须是集合：上游对裸名的语义是「按名字匹配<b>全部</b>重载」，而同一个 mojmap 名下的不同重载
     * 在宿主命名空间里叫不同的 intermediary 名（`getHeldItem` 的两个重载并不是同一个 {@code method_*}）。
     * 让接口只回一个名字，调用方要么丢掉其余重载（替模组少注入），要么放弃展开（把可解析的声明判成不存在）。
     * 真实语料里裸名是主力形态：一次产品路台账 156 条成员级拒绝里 **147 条 targetMember 是空串**，
     * 全是 {@code @Inject(method = "initWidgets")} 这类裸名，名字仍是 mojmap。
     *
     * <p><b>空集是「这一处我不翻」</b>（非 MC 类、表里没有这个类、或同名重载映射出多个不同宿主名而要由描述符定夺），
     * 不是失败：调用方必须按原文核对，也不许把它记成「成员不存在」。
     *
     * @param mixinClassInternal      混合类的内部名（refmap 的键）
     * @param translatedClassInternal 已经翻译过的目标类（内部名）
     * @param name                    制品里写的裸名
     */
    default java.util.Set<String> translateBareName(
            String mixinClassInternal, String translatedClassInternal, String name) {
        return java.util.Set.of();
    }

    /**
     * 整个选择器的翻译（{@code name+descriptor} 一起给）：能拆开就换名、描述符原样带回，
     * 拆不开（量词、正则、裸名）就说不翻。
     */
    default Optional<String> translateMember(
            String mixinClassInternal, String translatedClassInternal, String requestedSelector) {
        // 「选择器拆不开」（量词、正则、裸名）是这一层的正常回答，用 flatMap 表达而不是 isEmpty 守卫：
        // 守卫分支会让读代码的人以为这里吞了什么（SC006 拦的就是这个形态）。
        return MemberSelectorText.parse(requestedSelector)
                .flatMap(parsed -> translateMemberName(mixinClassInternal, translatedClassInternal,
                                parsed.name(), parsed.descriptor())
                        .map(name -> MemberSelectorText.selectorOf(name, parsed.descriptor())));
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
