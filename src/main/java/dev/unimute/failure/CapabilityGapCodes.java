package dev.unimute.failure;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 插槽解析阶段的能力缺口码登记表。
 *
 * <p>"能力缺口"与"真实缺陷"是两种归因，必须在统计口径上分开：前者表示我们的插槽代数/推断能力不完备，
 * 拒绝加载是默认正确行为（CLS-005），但它不是模组的问题，也不该混进加载器缺陷计数。
 * 本类登记全部 {@code MIXIN_TARGET_*} 解析码，并作为唯一的判定入口（{@link #isCapabilityGap}）。
 *
 * <p>不变的约束：新增一个 {@code MIXIN_TARGET_*} 码必须同时加进 {@link Code}，
 * 集合从枚举派生，因此"登记"与"存在"在同一处；{@code CapabilityGapCodesTest} 用独立清单核对两者一致，
 * 漏登记会直接让测试失败（而不是静默落进加载器缺陷桶）。
 */
public final class CapabilityGapCodes {

    /**
     * 能力缺口码：插槽解析码（CLS-005）+ 来源加载器缺口码（CLS-006）+ 入口点参数缺口码（CLS-004）。
     *
     * <p><b>{@link Code#MIXIN_TARGET_MEMBER_MALFORMED} 算不算缺口由 {@link #NOT_A_CAPABILITY_GAP} 决定</b>，
     * 选择器文本本身不成形是模组写坏了，不是我们没做到。把它算作我方债，两边都失真——读报表的人
     * 替我们认了错，模组作者也不会去改。
     *
     * <p>这条移出曾等过一段时序：L2 一度借它表达「名字成形、我们认不出属于哪个命名空间」
     * （{@code named-without-refmap}），那是我们的债，先移出就会把那批拒绝记成模组缺陷。
     * 现在 {@code convert/GapLedger#kindOf} 已改指 {@link #MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN}，
     * 窗口关闭。三桶分工写在 {@link #MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN} 的注释里。
     */
    public enum Code {
        /** 成员声明不是合法的 name+descriptor。<b>不是缺口</b>（模组的事），见类注释。 */
        MIXIN_TARGET_MEMBER_MALFORMED,
        /** 构造器 / 静态初始化器：v1 不做语义推断。 */
        MIXIN_TARGET_SCOPE_UNSUPPORTED,
        /**
         * refmap 里的**整条类型引用**解析不出来（不是成员名，是它指向的类型）。
         *
         * <p>与 {@link #MIXIN_TARGET_SCOPE_UNSUPPORTED} 必须分开：那个码马上要表示「构造器级目标被承载」，
         * 同一个码讲两件事会让报表把「我们不支持构造器注入」与「refmap 类型引用解析不出」混成一桶。
         * 我方债：进 gaps、判决 PARTIALLY_EFFECTIVE、`--strict` 才中止。
         */
        MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED,
        /** 宿主索引里没有这个类。 */
        MIXIN_TARGET_CLASS_UNRESOLVED,
        /**
         * 模组写的描述符没能翻译到宿主命名空间：**判不了**，所以归我方债。
         *
         * <p>与 {@link #MIXIN_TARGET_SIGNATURE_MISMATCH} 拆开的原因：那个码断言「宿主里确实没有这个签名」，
         * 只有在我们成功把描述符换到宿主命名空间之后才成立。描述符里的类型我们既换不过去、索引里也没有，
         * 拿未换算的描述符去比对宿主成员表，必然不一致——那个不一致是**我们视野的产物**，不是模组写错了。
         * 合成一个码的后果是归因翻向模组，而那是最贵的一类误判（玩家以为是模组坏了）。
         */
        MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED,
        /**
         * 目标类声明了同名方法但描述符不同——**描述符已成功翻译之后**的否定证据，归模组缺陷。
         *
         * <p>为什么不再算缺口：能走到这里说明我们看懂了模组写的那条描述符（它已经落到宿主命名空间），
         * 而宿主里确实没有这么一条。换算失败的那一档由 {@link #MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED} 承走。
         */
        MIXIN_TARGET_SIGNATURE_MISMATCH,
        /**
         * 裸名选择器在继承链上对应多个同名成员，且模组没写描述符来消歧。
         *
         * <p>与 {@link #MIXIN_TARGET_SIGNATURE_MISMATCH} 是两件事：那个码说的是「模组写了描述符，
         * 但宿主里没有这个签名」，归因是模组写错了；这个码说的是「模组没写描述符，我们看见多个候选
         * 却无法替他挑」，归因是我们不做语义推断。混用一个码会让审计把「我们没做到」算成模组缺陷。
         */
        MIXIN_TARGET_MEMBER_AMBIGUOUS,
        /**
         * 目标成员存在，但对外不可访问：既不是 public / protected，也没有被 access widener 放宽。
         *
         * <p>判定是三态，理由文本里必须写清是哪一态，因为「不可访问」这个结论只对第三态成立：
         * {@code ACCESSIBLE}（本来就是 public/protected，可见性不是失败原因）、
         * {@code WIDENED}（被 AW 放宽过，所以「不可访问」不成立——这一态专门用来证明
         * 「NOT_ACCESSIBLE」清单里哪些是假阳性）、{@code NOT_ACCESSIBLE}（确实不可访问且没有放宽）。
         */
        MIXIN_TARGET_NOT_ACCESSIBLE,
        /**
         * Mixin 的前缀通配选择器（{@code setupAnim*}）命中多个落点，而当前入口只接受单值。
         *
         * <p>通配是 Mixin 的合法语法，命中多个是正常语义；我们没有多值入口，所以这是我们没做到，
         * 不是模组写错。它必须有自己的码：混进 MIXIN_TARGET_MEMBER_AMBIGUOUS 会把「裸名多候选」
         * 与「通配多命中」记成一个数，而两者的修法完全不同。
         */
        MIXIN_TARGET_WILDCARD_UNSUPPORTED,
        /**
         * 选择器是正则（Mixin 允许 {@code /regex/} 形式），本加载器还不解释正则。
         *
         * <p>与 {@link #MIXIN_TARGET_WILDCARD_UNSUPPORTED} 分开记：正则需要改写语义（要能理解正则、
         * 或至少要能证明它命中了哪些目标），通配可以补成精确名——两者的修法不同，合成一个数会让
         * 下一轮不知道该先做哪个。
         */
        MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED,
        /**
         * 注入点 / slice 端点用了我们不解释的 {@code @At} 形态（{@code @At("STORE")} 这类）。
         *
         * <p><b>这是唯一的名字</b>（主导者 2026-11-29 裁决）：转换期与注入期说的是同一件事
         * 「我们不解释这个端点形态」，此前转换器写 {@code MIXIN_SLICE_UNSUPPORTED}、注入器写
         * {@code SLICE_ENDPOINT_UNSUPPORTED}。保留本名、端点形态写进 detail，后者退役——
         * 同一个失败两种记法会被审计读成两类问题。
         */
        MIXIN_SLICE_UNSUPPORTED,
        /**
         * {@code @Slice} 的写法合法、我们读得懂，**只是那一种形态我们没实现**。
         *
         * <p>与 {@link #MIXIN_SLICE_UNSUPPORTED} 分家的理由（主导者 2026-12-01 裁定：按**我们怎么处置**
         * 切，不按谁产出）：那一条是模组自己的声明不自洽（端点点名的不是一条指令、{@code from} 落在
         * {@code to} 之后）——谁都读不懂，整件拒绝；这一条是形态存在而我们没做——我们的债，照常加载、
         * 吵一行。两个名字必须不同：拒绝计数说的是「我们不肯装的制品」，缺口计数说的是「装了但少了东西」，
         * 共用一个名字就得靠读文字才分得清。
         */
        MIXIN_SLICE_FORM_UNIMPLEMENTED,
        /** 方法不存在，且继承链已完整探查后仍不存在。 */
        MIXIN_TARGET_MEMBER_UNRESOLVED,
        /** 无法推断：父类不在索引内，或更上层仍存在未探查的层级（继承推断只做一层）。 */
        MIXIN_TARGET_INHERITED_UNSUPPORTED,
        /**
         * 目标类不在宿主索引里，我们**证明不了它不存在**。
         *
         * <p>与 {@code MIXIN_TARGET_CLASS_UNRESOLVED} 是两件事：后者断言「这个类确实不存在」，
         * 需要覆盖完整的索引作正面证据；当索引本身不完整时，说「类不存在」等于把我们的视野缺口
         * 写成模组的缺陷。归我方债，继续加载，启动摘要里记「放弃了哪条注入」。
         */
        MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT,
        /**
         * Mixin 配置 {@code required=true} 的注入目标缺失，而类索引在该命名空间上**已证完整**。
         *
         * <p>与 {@link #MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT} 是一对，不许合并：那一档是
         * 「我们说不了它在不在」（我方债），这一档是「目标确实不在」（模组声明与宿主不匹配）。
         * 归模组的前提是正面证据——{@code classCoverage == COMPLETE}；没有那条证据就走那一档。
         *
         * <p>为此它在 {@link #NOT_A_CAPABILITY_GAP} 里：登记照旧、「算不算债」另说。
         */
        MIXIN_REQUIRED_TARGET_UNRESOLVED,
        /**
         * 条款登记表本身取不到（打包启动里没有仓库根、也没有随包带条款表）。
         *
         * <p>我们的债，不是制品的：它只影响「这条拒绝引用哪条条款」这一件事，不许把一次真实的制品级拒绝
         * 换成一条「找不到仓库根目录」的错——那会把模组的失败永久吞掉，比崩溃更贵。
         */
        CLAUSE_REGISTRY_UNAVAILABLE,
        /**
         * 制品身份（模组 id / 版本 / 作者）还没接上转换结果，模组屏只能显示 {@code UNKNOWN}。
         *
         * <p>我们的债：它是「报表里缺一栏」而不是「制品有毛病」。有了它，「屏幕上显示 UNKNOWN」在数据里
         * 是个可数的值，而不是一句只能靠人记得的解释。
         */
        MOD_IDENTITY_UNKNOWN,
        /** 窗口标题换不了：拿不到 GLFW 或调用抛了（我们的债，玩家看到的是原版标题）。 */
        UI_BRAND_TITLE_FAILED,
        /**
         * 换标题时拿不到游戏主线程队列，只能在当前线程直调 GLFW。
         *
         * <p>GLFW 的窗口 API 只在主线程安全；没有这条可数的记录，今天在 Windows 上能跑、明天在别的平台崩，
         * 日志里什么都没有。
         */
        UI_BRAND_TITLE_THREAD_UNPROVEN,
        /** 制品属于没有转换器的来源加载器（当前是 Forge）：我们没实现，不是模组缺陷。 */
        SOURCE_LOADER_UNSUPPORTED,
        /** 入口点描述符里的某个参数类型不在宿主可提供清单内：宿主没实现该类型的实参来源，不是模组缺陷。 */
        ENTRYPOINT_ARGUMENT_UNSUPPORTED,
        /** MixinExtras 注入族（WrapOperation / ModifyExpressionValue / ModifyReturnValue / WrapMethod 等）：v1 只做五类原版注解。 */
        MIXIN_INJECTOR_UNSUPPORTED,
        /**
         * 一条注入的**注解级** {@code require} 与配置级 {@code defaultRequire} 不一致：IR 只有配置级
         * {@code requiredCount} 一个槽位，逐注解覆盖做不到。
         *
         * <p><b>它不是历史态</b>（2026-12-05 更正）：配置级的「至少匹配 N 处」已经由
         * {@code MIXIN_REQUIRE_COUNT_UNMET} 硬拒承载，但逐注解覆盖仍然做不到——三处转换器各写一条
         * {@code mixinRequire.override (<config>)} 未承载声明，{@code GapLedger} 映射到这一枚。
         *
         * <p>它不能记成 {@code UNMAPPED_DECLARATIONS}：那个码的意思是「有声明我们没承载」，会把
         * 「模型缺一个逐注解的整数字段」说成「这份制品有声明没被转换」，性质从我们的债变成制品的账。
         */
        MIXIN_REQUIRE_COUNT_UNSUPPORTED,
        /**
         * 注入点种类是合法 Mixin 语义，但不在我们的词表里（{@code CONSTANT}/{@code JUMP}/{@code STORE} 等）。
         *
         * <p>以下七个码来自 {@code inject/arg/ArgRefusalCode}，语义都是「模组写的是合法 Mixin 语义，
         * 我们不承载」。它们必须进能力缺口桶：记成模组缺陷等于把我们的债转嫁给用户。
         */
        AT_KIND_UNKNOWN,
        /** {@code at.shift=BY}：按 N 条指令平移会让注入点越过一条以上指令，骨架只承载 BEFORE/AFTER。 */
        AT_SHIFT_BY_UNSUPPORTED,
        /** {@code at} 上的 {@code by}/{@code args}/{@code opcode} 元素：合法语义，骨架未承载。 */
        AT_ELEMENT_UNSUPPORTED,
        /** {@code @Slice} 上的 {@code id} 等元素：合法语义，骨架未承载。 */
        SLICE_ELEMENT_UNSUPPORTED,
        /** {@code @Slice} 端点的 {@code :ALL} 说明符：端点必须收敛到一条指令，我们不做区间注入。 */
        SLICE_SPECIFIER_UNSUPPORTED,
        /** 注解上的 {@code require}/{@code expect}/{@code allow} 元素：合法语义，骨架未承载。 */
        ELEMENT_UNSUPPORTED,
        /** 注解的 {@code target} 元素（{@code @Desc} 数组选择器）：骨架未承载。 */
        SELECTOR_TARGET_ARRAY_UNSUPPORTED,
        /** Access Widener 声明：v1 不消费 {@code .accesswidener}，无法保证访问面与模组预期一致。 */
        ACCESS_WIDENER_UNSUPPORTED,
        /** Mixin 配置的 {@code plugin} 键：第三方 Mixin 插件会在我们的变换流程之外改写注入目标。 */
        MIXIN_PLUGIN_UNSUPPORTED,
        /** 制品内嵌 jar（{@code jars}）：v1 不展开嵌套制品，内层声明无法进入转换。 */
        NESTED_JAR_UNSUPPORTED,
        /** {@code languageAdapters} 声明：v1 没有对应的语言适配层。 */
        LANGUAGE_ADAPTER_UNSUPPORTED,
        /** {@code [[accessTransformers]]} 声明：v1 不消费访问转换器，访问面无法与模组预期对齐。 */
        ACCESS_TRANSFORMER_UNSUPPORTED,
        /**
         * 我们**应用**访问转换器时，某条规则的目标类/成员/修饰符解析不到。
         *
         * <p>归我方债，不是模组缺陷：规则原文是模组给的上游写法的声明，解析不到通常是我们的
         * 命名空间投影或修饰符语法没接上（真实案例：Forge AT 的 {@code public-f} / {@code private+f}
         * 后缀，17 条在解析器修正前全部落空）。所以它进缺口桶、判决 PARTIALLY_EFFECTIVE，
         * {@code --strict} 才中止。
         *
         * <p>理由文本必须写清：哪件制品、原文那一行、断在哪一跳（找类 / 找成员 / 认修饰符）。
         */
        ACCESS_TRANSFORMER_UNRESOLVED,
        /**
         * 随加载器发布的 Forge AT 数据资产没读到：本次只剩模组自带的那几条，默认加载器的放宽面缺失。
         *
         * <p>真实形态：入口 jar 长期没有打包 {@code build/resources/main}，于是
         * {@code dev/unimute/host/at/forge-47.4.28.cfg} 里 456 条 widening 一条都不生效，
         * 日志上只看到 {@code rules=35}（模组自己那份）。这类「我们以为发了、其实没发」必须出码，
         * 否则它会安静地缩小放宽面，然后把后果记成模组的 {@code IllegalAccessError}。
         */
        ACCESS_TRANSFORMER_SOURCE_MISSING,
        /**
         * 一条访问放宽规则的目标类或成员，在我们查过的每一个来源里都不存在：该项被跳过，其余照常。
         *
         * <p>与 {@link #ACCESS_TRANSFORMER_UNRESOLVED} 分开的理由是判据走到了不同的终点：那个码说的是
         * 「**断在某一跳**（找类 / 找成员 / 认修饰符），我们没判完」，这条说的是「每一跳都走完了，
         * 全部来源都没有这个目标」。合成一个码，报表上就分不清「我们没查完」和「查完了没有」，
         * 而这两件事的处置完全不同——前者要继续查，后者只能跳过并说清跳过了什么。
         *
         * <p>归属仍是**我方债**，不是模组缺陷：`目标不存在` 这个结论依赖「我们看见的表面是完整的」，
         * 而索引、别名表、本批制品自有类三样我们都没有正面证据说明已经齐了（`查不到 ≠ 不存在`）。
         * 归给模组会让玩家去找模组作者，而作者会说 AT 本来就该指向那儿——两边都输。
         *
         * <p>产出点在宿主应用访问放宽数据的那一路（{@code host/AccessTransformers} 的类级与成员级
         * 定位失败分支），不在本类里：本类只登记「这个码是什么、归谁、哪条条款」。
         */
        ACCESS_TRANSFORMER_TARGET_ABSENT,
        /**
         * 注入类收到了，而它自己**没有声明 {@code @Mixin(targets=…)}**。
         *
         * <p>归模组侧：类是它给的、注解是它漏的，与我们看不看得见目标无关。此前这一行挂的是
         * {@link #MIXIN_TARGET_CLASS_UNRESOLVED}（「你想改的类不在我们看到的游戏类里」）——那句话是假的，
         * 我们明明收到了这个类；也不是 {@link dev.unimute.failure.Refusals#MIXIN_DECLARATION_MISSING}（那条的意思是一个注入类都
         * 没接到，是我方债）。两条都是错归因，所以单立一条，clause 用 CLS-032（模组声明缺陷不得折成
         * 加载器插槽不完备）。
         */
        MIXIN_TARGETS_UNDECLARED,
        /**
         * 制品声明了一份 refmap 文件，而那个文件**不在制品里**。
         *
         * <p>**归我方债**：上游 {@code ReferenceMapper:258-279} 在缺表时返回 {@code DEFAULT_MAPPER} 并继续，
         * 不报错。我们硬拒比上游更严——那是误杀，不是「模组打包遗漏」。按缺口处理：记一条、默认继续
         * 加载、{@code --strict} 才中止。
         *
         * <p>真实案例：{@code PuzzlesLib-v8.1.36-1.20.1-Forge.jar!/META-INF/jarjar/puzzlesaccessapi-forge-20.1.1.jar}
         * 声明 {@code puzzlesaccessapi.common.refmap.json} 而该载荷里没有这个文件；生产点在
         * {@code FabricConverter:1428} / {@code NeoForgeConverter:1041} / {@code forge/ForgeConverter:1172}。
         */
        REFMAP_DECLARED_BUT_ABSENT,
        /**
         * {@code @Mixin(targets=…)} 点名了一个官方名（例如
         * {@code net.minecraft.world.entity.projectile.AbstractArrow}），而我们没有 mojmap→intermediary
         * 的类级投影可查。
         *
         * <p>归我方债：模组按官方名写是对的（Forge/NeoForge 生态就那样写），缺的是我们那张投影表。
         * 真实案例：{@code touhoulittlemaid-1.5.3-forge+mc1.20.1.jar}。
         */
        MIXIN_TARGET_NAME_NOT_PROJECTED,
        /**
         * 类级 {@code @Unique}：上游 {@code Unique.java:69} 的 {@code @Target({METHOD, FIELD, TYPE})}
         * 与 {@code MixinInfo:330} 都证明类级是合法用法，我们不承载。
         *
         * <p>归我方债。真实案例：{@code architectury-9.2.14-fabric.jar} 的 2 条类级 {@code @Unique}。
         */
        UNIQUE_CLASS_LEVEL_UNSUPPORTED,
        /**
         * 成员级 {@code @Unique}（字段或方法上的）：Mixin 私有成员不许并进宿主，UMIR v1 没有这一栏。
         *
         * <p><b>为什么必须与 {@link #UNIQUE_CLASS_LEVEL_UNSUPPORTED} 分开</b>：那一枚的 javadoc 钉的是
         * 类级用法（上游 {@code Unique.java} 的 {@code @Target({METHOD, FIELD, TYPE})} 里 TYPE 那一档），
         * 真实案例是 {@code architectury} 的 2 条类级声明。一格管两种形态，报表上就分不出
         * 「我们没实现类级」与「我们没实现成员级」——两者的修法完全不同，条数却会并成一个数。
         *
         * <p>归<b>我方债</b>：成员级 {@code @Unique} 在上游是合法写法，我们不承载它。
         * 默认继续加载、启动摘要逐条点名、{@code --strict} 才中止；{@code gaps>0} 记 REFUSED（我方）。
         *
         * <p>产出点在本码登记<b>之后</b>才接线——登记（L1，本文件）与产出点（L2，转换侧）分属两栏，
         * 所以这一枚有一段只登记、无产出点的窗口。L2 的成员注解批次在 {@code convert/MixinClassReader} 里把成员级 {@code @Unique} 记成声明键
         * {@code mixinMember.unique}（字段级与方法级各一处），再由 {@code convert/GapLedger#codeOf}
         * 映射到本码。在那一笔落地之前，本码只登记、无产出点——这是双方知情的一笔债，不是漏登记。
         */
        UNIQUE_MEMBER_UNSUPPORTED,
        /**
         * 嵌套载荷（JiJ 里的库）我们跳过了：它转不过，外层其余照常装载。
         *
         * <p>归我方债，不是模组缺陷——载荷自己的失败原因抄进台账的 {@code reason}，由那一条案子定性。
         * 产出链：{@code convert/NestedModules} → {@code LoaderPipeline#nestedNotes} → {@code HostLauncher#nestedGaps}。
         */
        NESTED_LIBRARY_SKIPPED,
        /**
         * 同一个库 id 由两个不同父制品各自内嵌：我们**各自识别出来了**，但运行期隔离不了，
         * 于是两份都装进运行期并按「未隔离」记账，继续加载。
         *
         * <p>归我方债。三条分界，别混：
         * <ul>
         *   <li>{@link #NESTED_LIBRARY_SKIPPED} 是「我们主动没装」；这枚是「装了两份、隔离不了」——</li>
         *   <li>{@code MOD_ID_DUPLICATE} 只在**同一作用域**内成立（两个顶层 / 嵌套×顶层 / 同父内两份），
         *       跨父同名不归它：嵌套库的 id 作用域是父制品，上游 jarjar/JiJ 本来就按父隔离；</li>
         *   <li>所以这枚既不是模组冲突，也不是「跳过」，是我们没做到运行期隔离。</li>
         * </ul>
         *
         * <p>一行要能自己站住：{@code nested-library-unisolated id=<id> a=<父A>@<版本A> b=<父B>@<版本B>}。
         * 默认继续加载并列出每一行，{@code --strict} 下中止。
         * 实测口径：45 件语料跨父同名库 15 条（{@code mixinextras} 9 个父、{@code fabric-api-base} 4 个父、
         * {@code fabric-key-binding-api-v1} / {@code fabric-resource-loader-v0} 各 3 个父）。
         */
        NESTED_LIBRARY_UNISOLATED,
        /** 事件监听器解析不到：我们认不出该订阅点，事件不会被派发。 */
        EVENT_LISTENER_UNRESOLVED,
        /** 客户端钩子解析不到：渲染/输入钩子没有落点。 */
        CLIENT_HOOK_UNRESOLVED,
        /**
         * 入口点方法引用（{@code Class::method}）在类里找不到对应方法：类在、写法我们不认识。
         *
         * <p><b>为什么是缺口而不是拒绝</b>：拒绝族的 {@code ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED}
         * 讲的是「v1 只支持无参入口点这一种形态」——那是我们没实现。若最终把「类在、方法写法不认识」
         * 也按模组缺陷拒，等于把我们的没实现算到模组头上；玩家会看到「这件模组坏了」而其实是我们不会读。
         * 归我方债：记进缺口台账、默认继续加载、启动摘要里说清哪一件、哪个符号、我们查了什么。
         */
        ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED,
        /** Mixin 类在制品里没有字节码：类声明在配置里，但 jar 内不存在该 .class。 */
        MIXIN_CLASS_BYTES_ABSENT,
        /** 注册值的类型我们还不支持（非 item/block/entity 等已知族）。 */
        REGISTRY_VALUE_CLASS_UNSUPPORTED,
        /** 注册插槽我们还不支持（不是我们认识的注册表）。 */
        REGISTRY_SLOT_UNSUPPORTED,
        /** 注册调用可识别但参数形态无法映射到 UMIR。 */
        REGISTRY_UNMAPPED,
        /**
         * 模组字节里引用了 {@code net/minecraftforge} 包下某个接口，而接口注入表里没有任何原版类被补成实现它。
         *
         * <p>归<b>我方债</b>：表是我们铺的，铺不全是我们没做到；模组引用的接口本身是存在的。
         * 进 gaps 台账与启动摘要「本次加载我们放弃了什么」，判决 PARTIALLY_EFFECTIVE，不进通过率分子。
         */
        INTERFACE_INJECTION_REFERENCE_UNREACHED,
        /**
         * 表里还声明了「把父类换成 {@code PartEntity}」，但换不动：原版构造器调的是
         * {@code super(EntityType, Level)}，而 {@code PartEntity} 只有 {@code (T parent)}，
         * 上游是打补丁改掉了那句调用，我们没有那一手。
         *
         * <p>归<b>我方债</b>：字节层面我们做不到，不是模组写错。玩家看到的是：龙部件仍按原版类跑，
         * 引用 {@code PartEntity} 的代码路径会在链接期炸——所以这一条必须进启动摘要。
         */
        INTERFACE_INJECTION_SUPER_UNSUPPORTED,
        /**
         * 制品订阅了 {@code CustomizeGuiOverlayEvent} 一族的外观定制事件，而我们按裁定不派发它们。
         *
         * <p>归<b>我方债</b>：事件表是我们自己划的，划掉的那几条就是没做到。**注意口径**：
         * 语料 38 件与 45 件对这三条事件的订阅命中都是 0，所以这条缺口手上没有触发者——
         * 报表里不许写成「有 N 件受影响」，只能记「码已登记、暂零触发」。
         */
        CLIENT_GUI_CUSTOMIZE_UNDISPATCHED,
        /**
         * {@code BlockEvent.CropGrowEvent} 的 {@code ALLOW} 结果我们做不到（原版那一处只有 SET/RESULT 语义）。
         *
         * <p>归<b>我方债</b>：上游有的能力我们没实现，不是模组写错。玩家看到的是：这条作物生长被允许/拒绝
         * 的判定没有生效，作物照常生长。
         */
        BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED,
        /** 事件 API 可识别但形态无法映射。 */
        EVENT_UNMAPPED,
        /** 客户端 API 可识别但形态无法映射。 */
        CLIENT_UNMAPPED,
        /** 模组主类解析不到：元数据指向的类不在制品里。 */
        MOD_CLASS_UNRESOLVED,
        /**
         * 制品字节没有可用的映射表做投影（缺表时不再整件拒绝，改成带着缺口继续装载）。
         *
         * <p><b>归我方债</b>：缺的是我们的表，不是模组的问题；这条必须出现在启动摘要
         * 「本次放弃了什么」里，否则「我们没投影」看起来和「模组装载成功」一模一样。
         */
        MOD_MAPPINGS_ABSENT,
        /**
         * 映射表<b>在</b>，但表里没有我们要的那一列命名空间：这次投影做不了。
         *
         * <p><b>为什么必须与 {@link #MOD_MAPPINGS_ABSENT} 分开</b>：那一枚说的是「一张表都没有」，
         * 这一枚说的是「表在、列不在」。两者对玩家的下一步不同——前者是补一张表，后者是换一份
         * 带那一列的表（或扩这一份），而报表按码聚合时并成一个数就分不出是哪一种。
         * 真实形态：Tiny v2 的头部命名空间列表里没有目标那一列，tsrg2 的头部也没有。
         *
         * <p>归<b>我方债</b>：表是我们的产出，列也是我们决定的；模组作者无需改动。
         *
         * <p>产出点在采集这一事实的那一侧（{@code preflight/host/HostNameMappings} 读 Tiny v2 / tsrg2
         * 头部时发现缺列），由宿主侧拿本码替换掉裸异常，带证据（表的 sha、头部原文、要的那一列）。
         * 落在这一侧之前，本码只登记、无产出点。
         */
        MAPPING_NAMESPACE_COLUMN_ABSENT,
        /**
         * 制品字节里带着 <b>SRG 名</b>，而 SRG → 目标命名空间的投影表这次不可用（{@code SrgMapping.shared()} 为空）。
         *
         * <p><b>归我方债</b>（{@code LOADER_DEBT}）：表是我们发行物的一部分，缺表是我们没带，不是模组写错——
         * 归 {@code MOD_DEFECT} 会让玩家去找模组作者，而作者那边一切正常。
         *
         * <p>判据与处置写死在这里：「制品里有 SRG 值待投影 + 投影表不可用」⇒ 出本码、判决
         * {@code REFUSED（我方债）}、进启动摘要「本次放弃了什么」；<b>绝不许</b>把 SRG 名当目标命名空间
         * 静默交下去——那样注入会落空，而日志里一个字都不会说。
         */
        SRG_PROJECTION_UNAVAILABLE,
        /** 元数据里可识别但 v1 无语义的键（custom / showAsResourcePack / modproperties / ordering 等）。 */
        METADATA_KEY_UNSUPPORTED,
        /** 制品没有声明它面向的 MC 版本：不拒，但必须留痕，否则「为哪个版本写的」无从追溯。 */
        MC_VERSION_UNDECLARED,
        /**
         * 依赖声明的版本区间我们解析不了（Maven 区间语法：{@code [1,)}、{@code [1.20.1,1.21)} 这类）。
         *
         * <p><b>归我方债。</b>区间是合法语法，判不了是「我们没写求值器」，不是模组写错——把这条记成模组缺陷，
         * 玩家会去删一个本来正确的模组。它与「语法就是坏的」分成两个码：那种才归模组。
         */
        DEPENDENCY_RANGE_UNPARSEABLE,
        /**
         * Forge / NeoForge 制品里找不到 {@code @Mod} 类。**归模组侧**（前提是格式判定没错）。
         */
        FORGE_ENTRYPOINT_ABSENT,
        /** NeoForge 版本的同一件事。 */
        NEOFORGE_ENTRYPOINT_ABSENT,
        /**
         * 依赖元数据读不懂（TOML 坏、必填键缺失）。**归模组侧**，与「区间我们不实现」那一栏分开。
         */
        DEPENDENCY_METADATA_INVALID,
        /**
         * Mixin 配置声明了 {@code parent}（跨制品父配置）：v1 不解析它。
         *
         * <p>为什么是缺口而不是 CLS-006 的「未映射声明」：{@code parent} 是<b>配置键</b>，不是制品对我们的声明。
         * 把它折进 CLS-006，报表就会把「我们不认这个键」写成「制品有未映射声明」——性质从我们的债变成模组的缺陷，
         * 玩家会以为是模组坏了。跨制品父配置在运行期没有确定解析顺序，忽略它并留痕比猜一个顺序安全，
         * 所以结局是「带缺口继续加载」，不是硬拒。
         *
         * <p>detail 必须写清三样，缺一样读的人就查不出漏了什么：<b>哪个配置引用它</b>、<b>父配置 id</b>、
         * <b>父配置属于哪个制品</b>。
         */
        MIXIN_CONFIG_PARENT_UNSUPPORTED,
        /**
         * 类视图里这条名字<b>没有被索引覆盖到</b>：既不是「目标确实不存在」，也不是「形态不支持」。
         *
         * <p>它必须与 {@link #MIXIN_TARGET_INHERITED_UNSUPPORTED} 分开：那个讲的是「继承链上我们推不出」，
         * 这个讲的是「我们根本没索引到这个名字」——借前者的码会让报表把「视野不足」写成「继承形态不支持」，
         * 归因不变（都是我方债）但分类失真，读的人查不到真正的缺口在哪。
         *
         * <p>detail 必须写清三样：索引覆盖了多少类、被查的名字、以及<b>为什么无法区分「不存在」与「没索引」</b>
         * （例如「索引来自客户端 jar + 库清单，该名字不在覆盖范围内」）。少了这句，这条码与「目标缺失」无法区分。
         */
        MIXIN_TARGET_COVERAGE_UNPROVEN,
        /**
         * 名字与描述符都对不上，但**我们的视野不全**——这一条不许判模组有罪。
         *
         * <p>与 {@link #MIXIN_TARGET_SIGNATURE_MISMATCH} 是同一个事实的两个版本：那条说「换算完了、宿主里确实只有同名
         * 不同描述符的方法」（模组缺陷），这条说「我们没看全，所以那个不一致还不成立」。实测形态：iris / oculus 那次
         * 宿主索引里 {@code net/minecraftforge/**} 0 条、{@code libs=0}，却照样出了 {@code MOD_DEFECT}。
         */
        MIXIN_TARGET_SIGNATURE_NOT_PROVEN,

        /**
         * 成员在继承链上找不到，但**我们的视野不全**：查不到不能当结论。
         *
         * <p>与 {@link #MIXIN_TARGET_MEMBER_UNRESOLVED} 的分界就是 coverage：那条要「整条继承链都探过」，
         * 这条说的是「我们连那条链都没看全」。两者不许共用同一个码，报表按码聚合时分不出「模组写错」与「我们没证」。
         */
        MIXIN_TARGET_MEMBER_NOT_PROVEN,
        /**
         * 名字认得出来、类也覆盖到了，但<b>这个拼写属于哪一套命名空间我们认不出</b>。
         *
         * <p>三种形态必须在数据里是三个值，否则读报表的人得靠文字猜自己看到的是哪一种：
         * <ul>
         *   <li>{@link #MIXIN_TARGET_COVERAGE_UNPROVEN}：我们视野没覆盖到这个名字；</li>
         *   <li>本来这里：覆盖到了，但名字属于哪套拼写（intermediary / mojmap / 运行名）认不出；</li>
         *   <li>{@link #MIXIN_TARGET_MEMBER_MALFORMED}：文本本身不成形，模组写坏了。</li>
         * </ul>
         * 前两个是我方债，第三个才是模组的事——把前两个折成第三个，等于让读日志的人去查一个不存在的错。
         *
         * <p>detail 必须写清：目标类、成员名原文、<b>我们试过哪几套拼写</b>（intermediary、mojmap、运行名）、
         * 以及为什么都认不出。少写「试过哪几套」，这条码与「我们根本没试」无法区分。
         */
        MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN,
        /**
         * 我们在转换里看见了上游的启动插件声明（{@code META-INF/services/…}），但<b>我们从来没有那个阶段</b>。
         *
         * <p>它必须是我们这一栏的缺口，而不是「上游说没有插件」：我们一个 plugin 都不装载，
         * 所以既不能回空列表（那等于告诉模组「问过了，确实没有」），也不能判它坏。
         *
         * <p>detail 必须写清三样：制品名、它声明的 service 文件路径、以及我们缺的那个阶段名。
         * 少写阶段名，读报表的人会以为是插件内容不支持，而不是整段生命周期不存在。
         */
        LAUNCH_PLUGIN_UNSUPPORTED,
        /**
         * 我们读到的宿主索引与当前生成器的指纹不符：**我们拿着过期索引在作答**。
         *
         * <p>归我方缺陷（{@code LOADER_DEFECT} + 缺口桶）。这条码存在的理由是本仓库记过多次的那个坑：
         * 拿着过期索引当基准，得出的结论会集体指向模组，而模组是对的。所以它不是「可能读到了旧索引」，
         * 而是「读到了就带码拒」。
         *
         * <p>detail 必须写清三样：{@code generator.class.sha256} 的期望值与实际值、索引文件路径、以及类数。
         * 少了期望值，读日志的人无法判断到底是索引旧还是生成器变了。
         */
        HOST_INDEX_PROVENANCE_MISMATCH,
        /**
         * 计划进仲裁时**描述符仍然是空的**：说明 L3 的回填那一步没跑完。
         *
         * <p>它记的是**我们自己流水线漏了一节**，不是模组写错了：L3 认得出该回填成什么之后就一定会有值，
         * 走到仲裁还空着，只可能是回填没发生。（模组在 {@code @At} 上少写描述符、我们装不下这种形态时，
         * 由注入层当场记缺口或拒绝，不会走到仲裁这一步。）
         * 产出点唯一：仲裁入口的前置检查。
         *
         * <p>「候选非空但选不出唯一」是另一件事，归台账码 {@code LedgerCodes.INJECT_TARGET_AMBIGUOUS}，
         * 不进本表：那是模组声明形态带来的歧义，默认继续并留痕。两种证据长在不同地方（一处在我们
         * 自己的流水线上，一处在模组成员表里），一个码聚合两种证据，报表就再也分不清
         * 「我们欠多少」与「模组歧义多少」。
         */
        INJECT_PLAN_UNRESOLVED_AT_ARBITRATION,
        /**
         * 描述符都已就位、候选都合法，落点仍然定不下来（没有任何一条能被判为唯一）。
         *
         * <p>**进缺口桶**，判决 {@code PARTIALLY_EFFECTIVE}。为什么不只记台账：用户定的「非我方问题」只有
         * 模组冲突、重名、重复、依赖不正常四类，落点定不下来不属于任何一类——它既不能进通过率的分子，
         * 也不能算干净 PASS，只有缺口桶这一个合法位置。只记台账等于这条歧义在报表里没有任何后果。
         * 台账负责说「我们做过什么选择」，缺口负责说「这一件没干净跑完」，两件事不能互相顶替。
         *
         * <p>与上游那条宽松规则的分工：裸名 + 多候选 + 无描述符时上游取第一条并留痕
         * （{@code MIXIN_TARGET_FIRST_CANDIDATE_CHOSEN}，列全候选），那条**不产缺口、可以干净 PASS**。
         * 本码只收那条规则覆盖不到的残渣。
         */
        INJECT_TARGET_AMBIGUOUS,
        /**
         * 制品的可读源解析不到：顶层 jar 不在、或嵌套层（JiJ）读不出来。
         *
         * <p>归我方债，**不拒启动**：制品里那些声明我们已经转换完了，唯独注入源拿不到对应字节；
         * 整件拒绝会把「我们不能注入」记成「这个模组不能装」。detail 必须点名模组 id 与那个复合名
         * （{@code outer.jar!/inner.jar}），否则读日志的人分不清是哪个嵌套层丢了。
         */
        MOD_ARTIFACT_UNRESOLVED,
        /**
         * 一个注入源一条计划都没生成：既没有 {@code APPLIED} 也没有 {@code REFUSED}。
         *
         * <p>这是最容易从日志里消失的形态——它不失败、也不成功，只是没有出现。归我方债：源文件在、
         * 我们却什么都没读出来，说明扫描那一段没跑到。产出点：注入汇总。
         */
        INJECTION_NO_PLAN,
        /**
         * 能力数据不落盘：任何一次存档重载都会把挂在物品 / 方块实体上的能力清零。
         *
         * <p>归<b>我方债</b>：既没有写出点也没有读入点，是我们没实现，模组没做错任何事
         * （载入已有 Forge 存档同样读不回，这一句要在理由里写出来）。
         *
         * <p><b>归属分两级（{@code scope}）</b>，这是本表里第一个不是纯制品级的码：
         *
         * <ul>
         *   <li>{@code scope=artifact}：点得名受影响的是哪几件制品——一个模组一条，模组 id 就是归属；</li>
         *   <li>{@code scope=host}：点不出（或还点不出）受影响者，记 {@code mod=host}，<b>不动任何制品的判决</b>，
         *       但启动摘要、{@code unimute-report.json} 与报表里各占一行。</li>
         * </ul>
         *
         * <p>产出点签名是 {@code HostLauncher#capabilityPersistenceGap(Set<String> affectedModIds)}，
         * 那条语义写死在这里，别让下一个读码表的人以为是零影响：<b>空集合表示「归属暂时算不出来」，
         * 不是「没有受影响者」</b>——容器真的注入过才会产出，而那时受影响者一定存在，只是我们还没有
         * 「监听者 → 模组归属」那一手。所以现在调用点传 {@code Set.of()}，产出的是 {@code scope=host} 一条；
         * 归属接入后只改实参，判据与产出点都不动。
         *
         * <p>{@link #SCOPES} 里登记的是<b>默认级</b>（{@link Scope#HOST}）：报表在缺口行没带 {@code scope}
         * 分量时按它兜底；带了就以那一行为准——一条码可以两种级别都产，级别是行的属性，不是码的。
         */
        CAPABILITY_DATA_NOT_PERSISTED,
        /**
         * {@code @ModifyArg} / {@code @ModifyArgs} 一类**参数变换**：落点找到了，改写没有。
         *
         * <p>归<b>我方债</b>：这是合法的 Mixin 语义，v1 没实现改写器。玩家看到的是：这个参数没被改，
         * 模组的功能少一截，而日志里原先一行都没有——它曾经只落在注入台账里（{@link LedgerCodes}），
         * 台账不进缺口桶，于是带 {@code @ModifyArgs} 的制品在报表上**仍被算成 clean 通过**。
         * 这正是「缺口是债，不是通过」最坏的一种漏法：有证据、有码、却没有一处把它算成债。
         *
         * <p>产出点分两段（主导者 2026-12-01 定）：引擎只报台账，{@code Status.LOCATED} + 本码；
         * 「这算不算债」由装配层判断，L5 的 {@code InjectionWiring.run} 对台账里本码的条目产
         * {@code HostRunner.Gap}。归属级 {@code scope=artifact}——点得名，是某件制品的某条声明。
         *
         * <p>字面量仍定义在 {@link LedgerCodes#ARG_TRANSFORM_UNIMPLEMENTED}（那边引用本枚举，
         * 不是第二份字面量）：注入台账要按码打印，缺口表要按码统计，同一个码在两处被读，值只在这里定。
         */
        ARG_TRANSFORM_UNIMPLEMENTED,
        /**
         * 模组标了 {@code @Coerce}（要求注入器把处理器返回值/常量强转成目标类型），但那个宽度要类层级表才判得了，
         * 而我们没有那张表。
         *
         * <p>归<b>我方债</b>（{@code LOADER_DEBT}）：声明是合法的上游语义，判不了是我们没做到。
         * 产出点两处，都走同一个判据：{@code RedirectTransform.returnShape}（INVOKE 与字段读共用）、
         * {@code ConstantTransform} 的常量位。
         *
         * <p><b>与 {@code REDIRECT_HANDLER_DESCRIPTOR_MISMATCH} 是两件事，不许合成一个</b>：那个是
         * 「模组没标 {@code @Coerce}，返回类型本来就不该变」（模组缺陷）；这个是「标了、我们判不了」（我方债）。
         * 合成一个码就等于把我们的债记到模组头上——那是我们最不能犯的那类错。
         *
         * <p>归属级 {@code scope=artifact}：点得名，是某件制品的某条声明。
         */
        HANDLER_COERCION_UNSUPPORTED,
        /**
         * 制品自带资源包的 {@code pack.mcmeta} 声明了本加载器不认可的 {@code pack_format}。
         *
         * <p>归<b>我方债</b>（缺口语义）：声明是合法的、官方的，我们不认这个数字就是没做到。
         * 按能力缺口处置——<b>记一条缺口、继续加载</b>，不阻断：资源包格式不对只影响那几张贴图/声音，
         * 把整件制品拒掉等于因为一张贴图让人丢掉整个模组。
         *
         * <p>产出点：模组资源包扫描时读到 {@code pack_format} 而它不在本版本认可集合内，
         * 证据带制品名与声明值原文（{@code resources/<pack>.pack_format=NN}）。
         *
         * <p>与拒绝码 {@code MOD_ARCHIVE_PATH_TRAVERSAL} 分属两栏：那个是恶意/畸形输入（模组的事、必须拒），
         * 这个是格式认不认（我们的事、继续加载并记账）。两类混成一个数，会让「我们的债」藏在「模组的错」后面。
         */
        RESOURCE_PACK_FORMAT_INCOMPATIBLE,
        /**
         * 转换期读到一条**我们没登记过**的声明形态。
         *
         * <p>归<b>我方债</b>：声明可能是合法的新写法，我们只是没见过。原先这类落进 {@code GapLedger#codeOf}
         * 的兜底分支 {@code return null}，然后走 {@code CLS-006} 硬拒——等于把「我们不认识」说成「模组写坏了」，
         * 而 {@code CLS-006} 管的是未映射的**声明**，不是我们视野的边界。
         *
         * <p>产出点：{@code convert/GapLedger#codeOf} 的兜底分支，{@code subject} 带声明名原文。
         * 它存在的意义是把「有多少件制品是因为我们没见过的写法被拒的」变成一个**可数的数**——
         * 这个数此前藏在 {@code CLS-006} 里，报表上根本看不见。
         *
         * <p>处置按缺口口径：记缺口、默认继续加载、{@code --strict} 才中止。
         */
        UNREGISTERED_DECLARATION_FORM,
        /**
         * 模组订阅了事件，而那个事件类型我们提供不了（上游那个类在我们这里没有对应物）。
         *
         * <p>归<b>我方债</b>：模组的写法是合法的上游语义，是我们没铺到那个类型。处置按缺口口径——
         * 记一行、继续加载、{@code --strict} 才中止。
         */
        EVENT_TYPE_UNSUPPORTED,
        /**
         * 派发时要交给监听器的事件对象构造不出来（{@code payload=marker} 那种形态）。
         *
         * <p>归<b>我方债</b>：**绝不把标记串当事件对象递过去**——监听器形参是具体类型，模组第一行就会炸，
         * 而炸点离现场很远。正确处置是这一次派发跳过、记本码、启动摘要逐条打印。
         *
         * <p>与拒绝码 {@code EVENT_DISPATCH_FAILED} 分属两栏：那个是监听器自己抛的（模组的事），
         * 这个是我们连对象都没造出来（我们的事）。
         */
        EVENT_PAYLOAD_UNAVAILABLE,
        /**
         * 一次事件派发没能走完（部分监听器没被调用）。
         *
         * <p>归<b>我方债</b>，但依据待补：{@code host/**} 的产出点目前只有一处，尚未贴出真实产出行
         * 证明它区分得开「派发中途停下来」与「派发本身就抛了」（后者是 {@code EVENT_DISPATCH_FAILED}）。
         * 在证据到手之前，它按缺口记账、**不按通过算，也不按模组缺陷算**。
         */
        EVENT_DISPATCH_INCOMPLETE,
        /**
         * 模组要往某个注册槽里取/放一个值，而那个槽位我们没有对应的注册表。
         *
         * <p>归<b>我方债</b>：注册面没铺全是我们的事。与 {@code REGISTRY_SLOT_UNSUPPORTED} 分开记：
         * 那个是「槽位形态我们不认」，这个是「这个槽位我们根本没有」。
         */
        REGISTRY_VALUE_ABSENT,
        /**
         * 往原版类补**静态成员**这条路还没接（XKX-83）。
         *
         * <p>归<b>我方债</b>：Forge 的 {@code @Mod} 类与一部分垫片声明需要在原版类上补静态字段或静态方法，
         * 而宿主装配阶段只做了实例成员那一侧。产出点在 {@code host/HostClassLoader} 装配时记一行
         * {@code abandoned-host}，点不出具体制品——所以它默认 {@link Scope#HOST}，报表里单列、不动任何制品的判决。
         *
         * <p>不按拒绝处理：这条缺口不影响其余部分的加载，玩家该看到的是「这个模组缺了一处补丁」，
         * 而不是「模组被拒」。按「缺口是债」的口径记逾期，由启动摘要逐条打印。
         */
        STATIC_MEMBER_PATCH_UNAVAILABLE,
        /**
         * 模组类里还有没换到宿主命名空间的类型名（我们的映射表有该类的类级行，却没把成员换掉）。
         *
         * <p>归<b>我方债</b>：表是我们给的、换是我们做的。此前它只是 {@code host/ModByteProjection} 里的一个
         * 包内常量，写的是一条缺口行却没进这张表——于是 {@code isCapabilityGap} 答「不是缺口」，
         * 按缺口聚合的地方看不到它。
         */
        MOD_CLASS_NOT_PROJECTED,
        /**
         * 1.20.1 的 Forge 与 NeoForge 在制品字节里分不开，而这件模组**确实去探 NeoForge 面**。
         *
         * <p><b>命中条件</b>：制品按 Forge 线装载（{@code LoaderClaims.Chosen#forgeLine()}），且它的类里
         * 引用了 {@code net/neoforged/**}（含 {@code Class.forName("net.neoforged.…")} 这种反射字符串）。
         * 逐件扫字节可复现，见 {@code convert/NeoForgeIdentityReferences}；语料 45 件里命中 2 件
         * （BadOptimizations、ModernFix），其余 21 件 Forge 线制品只进观测行、不记缺口。
         *
         * <p><b>为什么归我方债</b>：这些模组会**按 NeoForge 是否为真来分支**，而我们答
         * {@code isNeoForge()=false}（1.20.1 的 NeoForge 就是 Forge 分叉，{@code net.neoforged} 面我们一个类都没有）。
         * 答 false 对 Forge 线是对的，但它走不到自己那条 NeoForge 分支——这个「我们答不了细分」的代价记在
         * 我们账上，不记在模组账上。
         *
         * <p><b>按引用计，不区分可达</b>：常量池里有符号不等于运行期会走到那行代码。
         */
        LOADER_FAMILY_AMBIGUOUS,
        /**
         * `fabric.mod.json#/entrypoints` 里有一个我们**不认识**的插槽名。
         *
         * <p><b>为什么单独一枚码</b>：这与「元数据键没映射」不是一回事。插槽名由加载器定义，
         * 主流 Fabric 生态里 `modmenu`/`rei_client`/`jei_mod_plugin`/`emi`/`fabric-datagen` 等都是
         * 别的加载器或别的模组约定的扩展插槽；我们既不执行它，也不该把它记成「元数据键缺失」——
         * 那条码的语义是「v1 还没有该键的映射」，玩家读到的是"少一个元数据字段"，而这里真实的后果是
         * **这个插槽里的入口点不会执行**。
         *
         * <p>结局：记缺口、制品照常装载（与 `ENTRYPOINT_NOT_REACHED` 的区别是那条指「认识的插槽但没执行到」）。
         */
        ENTRYPOINT_SLOT_UNKNOWN,
        /**
         * 命中「不许改名」的四类（覆写 / 接口实现 / {@code <init>}·{@code <clinit>} / {@code @Shadow} 目标），
         * P5 的成员命名空间解不了。
         *
         * <p><b>归我方债</b>：这是我们的裁定能力边界，不是模组写错。**不拒**，按落点裁定走，并在启动摘要留一行。
         *
         * <p>产出点：{@code plan/MemberNamespacePlan#decide}。
         */
        MEMBER_NAMESPACE_UNRESOLVABLE,
        /**
         * 指向被改成员 owner、键却不在改名集合里的引用：判不出来是「改名之外的合法引用」还是「我们漏了」。
         *
         * <p><b>归我方债、不拒</b>：判据宁可可证伪，也不假装判过。
         *
         * <p>产出点：{@code host/MemberNamespace#rewrite}（自证判据 3）。
         */
        MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE,
        /**
         * 渲染目标里的注入目标不在渲染线程入口名单里，无法证明只在渲染线程被调用。**归我方债、不拒。**
         *
         * <p>产出点：{@code plan/RenderTier#classify}（三查之①）。
         */
        RENDER_THREAD_AFFINITY_UNPROVEN,
        /**
         * 渲染目标的新成员可能被 {@code <clinit>} 触发，而渲染管线的建立时序我们没有可证明的证据。**不拒。**
         *
         * <p>产出点：{@code plan/RenderTier#classify}（三查之②）。
         */
        RENDER_INIT_ORDER_UNPROVEN,
        /**
         * 同一渲染落点有多条注入且没有声明优先级，先后无法定序。**不拒。**
         *
         * <p>产出点：{@code plan/RenderTier#classify}（三查之③）。
         */
        RENDER_HOOK_ORDER_UNDECIDED;

        /** 稳定的失败码文本，与枚举名一致。 */
        public String code() {
            return name();
        }
    }

    private static final List<String> REGISTERED = List.of(
            Code.MIXIN_TARGET_SCOPE_UNSUPPORTED.code(),
            Code.MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED.code(),
            Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(),
            Code.MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED.code(),
            Code.MIXIN_TARGET_SIGNATURE_MISMATCH.code(),
            Code.MIXIN_TARGET_MEMBER_AMBIGUOUS.code(),
            // 以下五枚是「同一事实的不同版本/不同侧面」，登记照旧；算不算债由 NOT_A_CAPABILITY_GAP 决定。
            // 它们曾经只进了枚举与测试清单、没进这张登记表，于是静态初始化在运行时抛 IllegalStateException——
            // 类初始化失败打中的是**所有消费者**，而闸门与编译都看不见它。
            Code.MIXIN_TARGET_NOT_ACCESSIBLE.code(),
            Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED.code(),
            Code.MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED.code(),
            Code.MIXIN_SLICE_UNSUPPORTED.code(),
            Code.MIXIN_SLICE_FORM_UNIMPLEMENTED.code(),
            Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
            Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(),
            Code.MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT.code(),
            Code.SOURCE_LOADER_UNSUPPORTED.code(),
            Code.ENTRYPOINT_ARGUMENT_UNSUPPORTED.code(),
            Code.MIXIN_INJECTOR_UNSUPPORTED.code(),
            Code.MIXIN_REQUIRE_COUNT_UNSUPPORTED.code(),
            Code.AT_KIND_UNKNOWN.code(),
            Code.AT_SHIFT_BY_UNSUPPORTED.code(),
            Code.AT_ELEMENT_UNSUPPORTED.code(),
            Code.SLICE_ELEMENT_UNSUPPORTED.code(),
            Code.SLICE_SPECIFIER_UNSUPPORTED.code(),
            Code.ELEMENT_UNSUPPORTED.code(),
            Code.SELECTOR_TARGET_ARRAY_UNSUPPORTED.code(),
            Code.ACCESS_WIDENER_UNSUPPORTED.code(),
            Code.MIXIN_PLUGIN_UNSUPPORTED.code(),
            Code.NESTED_JAR_UNSUPPORTED.code(),
            Code.LANGUAGE_ADAPTER_UNSUPPORTED.code(),
            Code.ACCESS_TRANSFORMER_UNSUPPORTED.code(),
            Code.ACCESS_TRANSFORMER_UNRESOLVED.code(),
            Code.ACCESS_TRANSFORMER_SOURCE_MISSING.code(),
            Code.ACCESS_TRANSFORMER_TARGET_ABSENT.code(),
            Code.MIXIN_TARGETS_UNDECLARED.code(),
            Code.REFMAP_DECLARED_BUT_ABSENT.code(),
            Code.MIXIN_TARGET_NAME_NOT_PROJECTED.code(),
            Code.UNIQUE_CLASS_LEVEL_UNSUPPORTED.code(),
            Code.UNIQUE_MEMBER_UNSUPPORTED.code(),
            Code.NESTED_LIBRARY_SKIPPED.code(),
            Code.NESTED_LIBRARY_UNISOLATED.code(),
            Code.EVENT_LISTENER_UNRESOLVED.code(),
            Code.CLIENT_HOOK_UNRESOLVED.code(),
            Code.ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED.code(),
            Code.MIXIN_CLASS_BYTES_ABSENT.code(),
            Code.REGISTRY_VALUE_CLASS_UNSUPPORTED.code(),
            Code.REGISTRY_SLOT_UNSUPPORTED.code(),
            Code.REGISTRY_UNMAPPED.code(),
            Code.EVENT_UNMAPPED.code(),
            Code.CLIENT_UNMAPPED.code(),
            Code.MOD_CLASS_UNRESOLVED.code(),
            Code.MOD_MAPPINGS_ABSENT.code(),
            Code.MAPPING_NAMESPACE_COLUMN_ABSENT.code(),
            Code.SRG_PROJECTION_UNAVAILABLE.code(),
            Code.METADATA_KEY_UNSUPPORTED.code(),
            Code.MC_VERSION_UNDECLARED.code(),
            Code.DEPENDENCY_RANGE_UNPARSEABLE.code(),
            Code.FORGE_ENTRYPOINT_ABSENT.code(),
            Code.NEOFORGE_ENTRYPOINT_ABSENT.code(),
            Code.DEPENDENCY_METADATA_INVALID.code(),
            Code.MIXIN_CONFIG_PARENT_UNSUPPORTED.code(),
            Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(),
            // 视野不全时用的两个对方码：它们有产出点（Refusals.capabilityGap 的视野闸），不是只登记不产出。
            Code.MIXIN_TARGET_SIGNATURE_NOT_PROVEN.code(),
            Code.MIXIN_TARGET_MEMBER_NOT_PROVEN.code(),
            Code.MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN.code(),
            Code.LAUNCH_PLUGIN_UNSUPPORTED.code(),
            Code.HOST_INDEX_PROVENANCE_MISMATCH.code(),
            Code.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION.code(),
            Code.INJECT_TARGET_AMBIGUOUS.code(),
            Code.MOD_ARTIFACT_UNRESOLVED.code(),
            Code.INJECTION_NO_PLAN.code(),
            // 枚举里有、按判据不算我方债的码也登记在这里：登记表要与枚举一一对应（稳定性检查不变），
            // 是不是缺口由 NOT_A_CAPABILITY_GAP 排除。这样「存在」与「算不算债」是两个可分别核对的事实。
            Code.MIXIN_TARGET_MEMBER_MALFORMED.code(),
            Code.MIXIN_REQUIRED_TARGET_UNRESOLVED.code(),
            Code.CLAUSE_REGISTRY_UNAVAILABLE.code(),
            Code.MOD_IDENTITY_UNKNOWN.code(),
            Code.UI_BRAND_TITLE_FAILED.code(),
            Code.UI_BRAND_TITLE_THREAD_UNPROVEN.code(),
            // 2026-12-01 第二批：接口注入引用未覆盖 / 作物生长 ALLOW 不支持。两条都算我方债。
            Code.INTERFACE_INJECTION_REFERENCE_UNREACHED.code(),
            Code.INTERFACE_INJECTION_SUPER_UNSUPPORTED.code(),
            Code.CLIENT_GUI_CUSTOMIZE_UNDISPATCHED.code(),
            Code.BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED.code(),
            // 2026-12-01 第三批：宿主级缺口的第一条（scope 见该枚举成员的注释）。
            Code.CAPABILITY_DATA_NOT_PERSISTED.code(),
            Code.ARG_TRANSFORM_UNIMPLEMENTED.code(),
            Code.HANDLER_COERCION_UNSUPPORTED.code(),
            // 2026-12-02：资源包 pack_format 认不认（我方债、不阻断）。
            Code.RESOURCE_PACK_FORMAT_INCOMPATIBLE.code(),
            // 转换期读到没登记过的声明形态：我们没见过，不是模组写坏。
            Code.UNREGISTERED_DECLARATION_FORM.code(),
            // 2026-12-02 第四批：事件面与注册面的四处缺口（UNIM-97 报的「登记与产出分处两地」）。
            Code.EVENT_TYPE_UNSUPPORTED.code(),
            Code.EVENT_PAYLOAD_UNAVAILABLE.code(),
            Code.EVENT_DISPATCH_INCOMPLETE.code(),
            Code.REGISTRY_VALUE_ABSENT.code(),
            // 2026-12-04：宿主装配阶段补静态成员那一路未接（XKX-83）。产出点 host/HostClassLoader，
            // 点不出制品，默认 scope=host。
            Code.STATIC_MEMBER_PATCH_UNAVAILABLE.code(),
            Code.MOD_CLASS_NOT_PROJECTED.code(),
            // 2026-12-12：1.20.1 Forge 线制品探 net/neoforged 面（按引用计）。产出点 convert/NestedModules。
            Code.LOADER_FAMILY_AMBIGUOUS.code(),
            // 2026-12-12：fabric.mod.json 里不认识的入口点插槽（convert/FabricConverter#convertEntrypoints）。
            Code.ENTRYPOINT_SLOT_UNKNOWN.code(),
            Code.MEMBER_NAMESPACE_UNRESOLVABLE.code(),
            Code.MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE.code(),
            Code.RENDER_THREAD_AFFINITY_UNPROVEN.code(),
            Code.RENDER_INIT_ORDER_UNPROVEN.code(),
            Code.RENDER_HOOK_ORDER_UNDECIDED.code());

    /**
     * 枚举里有、但<b>不算我方债</b>的码：判据上它们讲的是模组自己的事。
     *
     * <p>{@code MIXIN_TARGET_MEMBER_MALFORMED}（文本不成形）在这里。它当年算缺口是因为 L2 借它表达
     * 「我们认不出这个名字属于哪套拼写」；那个含义已经挪到 {@link Code#MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN}。
     *
     * <p>为什么不直接从 {@link Code} 删掉：码还会被产出（{@code JarInjectionTargetRegistry} 的畸形分支），
     * 删了就变成裸字符串。为什么不从 {@link #REGISTERED} 删掉：那样登记表与枚举不再一一对应，
     * 这条自检就失去意义了。所以「登记」照旧、「算不算债」另说，两件事分开核对。
     */
    /*
     * 两条口径（2026-11-29 L3 用真实数据定，别反过来改）：
     *
     * 1. MIXIN_TARGET_MEMBER_MALFORMED：语料 0 命中、归 MOD_DEFECT。它**不是我们的债**，
     *    所以不要「清零」——清零的动机只对「我们的债」成立。
     * 2. MIXIN_TARGET_SIGNATURE_MISMATCH 已按两档拆开：描述符没翻译成功归
     *    {@link Code#MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED}（我方债，在
     *    {@code JarInjectionTargetRegistry#untranslatedDescriptorType} 判定），翻译成功但对不上仍用
     *    MIXIN_TARGET_SIGNATURE_MISMATCH 且**已移出缺口集合**（模组缺陷）。
     *    合成一个码，报表会分不清该派给谁。
     */

    private static final Set<String> NOT_A_CAPABILITY_GAP =
            Set.of(
                    Code.MIXIN_TARGET_MEMBER_MALFORMED.code(),
                    Code.MIXIN_REQUIRED_TARGET_UNRESOLVED.code(),
                    Code.MIXIN_TARGETS_UNDECLARED.code(),
                    // 描述符已翻译成功之后才对不上：模组写错了签名，不是我们没做到。
                    Code.MIXIN_TARGET_SIGNATURE_MISMATCH.code(),
                    /**
                     * Forge / NeoForge 制品里找不到 {@code @Mod} 类。
                     *
                     * <p><b>归模组侧，但先要确认「它真是 Forge 制品」。</b>实测踩过一次：一件 Fabric 制品
                     * 带了一份 {@code neoforge.mods.toml} 桩，被按描述符选成 FORGE，于是「没有 @Mod 类」
                     * 成了它的罪名——那是我们的格式判定错，不是模组错。所以这条码只在**格式已确定**时成立。
                     */
                    Code.FORGE_ENTRYPOINT_ABSENT.code(),
                    Code.NEOFORGE_ENTRYPOINT_ABSENT.code(),
                    /**
                     * 依赖元数据读不懂：TOML 坏、必填键缺失这类。
                     *
                     * <p>与 {@link Code#DEPENDENCY_RANGE_UNPARSEABLE} 分开：那种是合法语法我们不实现（我方债），
                     * 这种是声明本身不成形（模组侧）。**两栏不许合成一个数。**
                     */
                    Code.DEPENDENCY_METADATA_INVALID.code());

    /**
     * 缺口码的家族：这笔债<b>归哪一栏修</b>。
     *
     * <p>为什么家族住在产品里而不是测试里：它曾经是 {@code CapabilityGapCodesTest} 里的一堆静态清单，
     * 于是「码表加了码、家族表没加」只能靠一条断言去撞——2026-12-05 就是这样红的（两个
     * {@code MIXIN_TARGET_*_NOT_PROVEN} 进了枚举，两份清单各自过期）。**两处各存一份名单，迟早分叉。**
     * 现在族归属只在这里定义一次：新增码若没归族，下面 {@code static} 块直接抛，测试只验结构。
     */
    public enum Family {
        ACCESS_TRANSFORMER,
        ACCESS_WIDENER,
        ARG_TRANSFORM,
        DIAGNOSTIC_SIDE,
        ENTRYPOINT_ARGUMENT,
        ENTRYPOINT_SLOT,
        HANDLER_COERCION,
        HOST_LEVEL,
        HOST_SIDE,
        INDEX_SIDE,
        INJECTION_SURFACE,
        INJECTOR,
        INJECT_LAYER,
        LANGUAGE_ADAPTER,
        LAUNCH_SIDE,
        MEMBER_NAMESPACE,
        MIXIN_PLUGIN,
        NESTED_JAR,
        RENDER_TIER,
        REQUIRE_COUNT,
        RESOURCE_SIDE,
        SELECTOR_ARBITRATION,
        SLICE_FORM,
        SLOT_RESOLUTION,
        SOURCE_LOADER,
        SOURCE_SIDE;
    }

    /** 码 → 家族。每个缺口码恰好一家；被排除的码（模组的事）不在这里。 */
    private static final Map<String, Family> FAMILIES = families();

    private static Map<String, Family> families() {
        Map<String, Family> map = new java.util.LinkedHashMap<>();
        put(
                map,
                Family.ACCESS_TRANSFORMER,
                Code.ACCESS_TRANSFORMER_SOURCE_MISSING,
                Code.ACCESS_TRANSFORMER_UNRESOLVED,
                Code.ACCESS_TRANSFORMER_TARGET_ABSENT,
                Code.ACCESS_TRANSFORMER_UNSUPPORTED);
        put(map, Family.ACCESS_WIDENER, Code.ACCESS_WIDENER_UNSUPPORTED);
        put(map, Family.ARG_TRANSFORM, Code.ARG_TRANSFORM_UNIMPLEMENTED);
        put(
                map,
                Family.DIAGNOSTIC_SIDE,
                Code.CLAUSE_REGISTRY_UNAVAILABLE,
                Code.MOD_IDENTITY_UNKNOWN,
                Code.UI_BRAND_TITLE_FAILED,
                Code.UI_BRAND_TITLE_THREAD_UNPROVEN);
        put(map, Family.ENTRYPOINT_ARGUMENT, Code.ENTRYPOINT_ARGUMENT_UNSUPPORTED);
        put(map, Family.ENTRYPOINT_SLOT, Code.ENTRYPOINT_SLOT_UNKNOWN);
        put(map, Family.HANDLER_COERCION, Code.HANDLER_COERCION_UNSUPPORTED);
        put(map, Family.HOST_LEVEL, Code.CAPABILITY_DATA_NOT_PERSISTED, Code.STATIC_MEMBER_PATCH_UNAVAILABLE);
        put(
                map,
                Family.HOST_SIDE,
                Code.CLIENT_HOOK_UNRESOLVED,
                Code.CLIENT_UNMAPPED,
                Code.ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED,
                Code.EVENT_DISPATCH_INCOMPLETE,
                Code.EVENT_LISTENER_UNRESOLVED,
                Code.EVENT_PAYLOAD_UNAVAILABLE,
                Code.EVENT_TYPE_UNSUPPORTED,
                Code.EVENT_UNMAPPED,
                Code.INJECTION_NO_PLAN,
                Code.MIXIN_CLASS_BYTES_ABSENT,
                Code.MOD_ARTIFACT_UNRESOLVED,
                Code.MOD_CLASS_UNRESOLVED,
                Code.NESTED_LIBRARY_SKIPPED,
                Code.NESTED_LIBRARY_UNISOLATED,
                Code.REGISTRY_SLOT_UNSUPPORTED,
                Code.REGISTRY_UNMAPPED,
                Code.REGISTRY_VALUE_ABSENT,
                Code.REGISTRY_VALUE_CLASS_UNSUPPORTED);
        put(map, Family.INDEX_SIDE, Code.HOST_INDEX_PROVENANCE_MISMATCH, Code.MOD_CLASS_NOT_PROJECTED);
        put(
                map,
                Family.INJECTION_SURFACE,
                Code.BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED,
                Code.CLIENT_GUI_CUSTOMIZE_UNDISPATCHED,
                Code.INTERFACE_INJECTION_REFERENCE_UNREACHED,
                Code.INTERFACE_INJECTION_SUPER_UNSUPPORTED);
        put(map, Family.INJECTOR, Code.MIXIN_INJECTOR_UNSUPPORTED);
        put(
                map,
                Family.INJECT_LAYER,
                Code.AT_ELEMENT_UNSUPPORTED,
                Code.AT_KIND_UNKNOWN,
                Code.AT_SHIFT_BY_UNSUPPORTED,
                Code.ELEMENT_UNSUPPORTED,
                Code.SELECTOR_TARGET_ARRAY_UNSUPPORTED,
                Code.SLICE_ELEMENT_UNSUPPORTED,
                Code.SLICE_SPECIFIER_UNSUPPORTED);
        put(map, Family.LANGUAGE_ADAPTER, Code.LANGUAGE_ADAPTER_UNSUPPORTED);
        put(map, Family.LAUNCH_SIDE, Code.LAUNCH_PLUGIN_UNSUPPORTED);
        put(
                map,
                Family.MEMBER_NAMESPACE,
                Code.MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE,
                Code.MEMBER_NAMESPACE_UNRESOLVABLE);
        put(
                map,
                Family.RENDER_TIER,
                Code.RENDER_HOOK_ORDER_UNDECIDED,
                Code.RENDER_INIT_ORDER_UNPROVEN,
                Code.RENDER_THREAD_AFFINITY_UNPROVEN);
        put(map, Family.MIXIN_PLUGIN, Code.MIXIN_PLUGIN_UNSUPPORTED);
        put(map, Family.NESTED_JAR, Code.NESTED_JAR_UNSUPPORTED);
        put(map, Family.REQUIRE_COUNT, Code.MIXIN_REQUIRE_COUNT_UNSUPPORTED);
        put(map, Family.RESOURCE_SIDE, Code.RESOURCE_PACK_FORMAT_INCOMPATIBLE);
        put(map, Family.SELECTOR_ARBITRATION, Code.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION, Code.INJECT_TARGET_AMBIGUOUS);
        put(map, Family.SLICE_FORM, Code.MIXIN_SLICE_FORM_UNIMPLEMENTED, Code.MIXIN_SLICE_UNSUPPORTED);
        put(
                map,
                Family.SLOT_RESOLUTION,
                Code.MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT,
                Code.MIXIN_TARGET_CLASS_UNRESOLVED,
                Code.MIXIN_TARGET_COVERAGE_UNPROVEN,
                Code.MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED,
                Code.MIXIN_TARGET_INHERITED_UNSUPPORTED,
                Code.MIXIN_TARGET_MEMBER_AMBIGUOUS,
                Code.MIXIN_TARGET_MEMBER_NOT_PROVEN,
                Code.MIXIN_TARGET_MEMBER_UNRESOLVED,
                Code.MIXIN_TARGET_NAME_NOT_PROJECTED,
                Code.MIXIN_TARGET_NOT_ACCESSIBLE,
                Code.MIXIN_TARGET_SCOPE_UNSUPPORTED,
                Code.MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN,
                Code.MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED,
                Code.MIXIN_TARGET_SIGNATURE_NOT_PROVEN,
                Code.MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED,
                Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED);
        put(map, Family.SOURCE_LOADER, Code.SOURCE_LOADER_UNSUPPORTED);
        put(
                map,
                Family.SOURCE_SIDE,
                Code.DEPENDENCY_RANGE_UNPARSEABLE,
                Code.MAPPING_NAMESPACE_COLUMN_ABSENT,
                Code.LOADER_FAMILY_AMBIGUOUS,
                Code.MC_VERSION_UNDECLARED,
                Code.METADATA_KEY_UNSUPPORTED,
                Code.MIXIN_CONFIG_PARENT_UNSUPPORTED,
                Code.MOD_MAPPINGS_ABSENT,
                Code.REFMAP_DECLARED_BUT_ABSENT,
                Code.SRG_PROJECTION_UNAVAILABLE,
                Code.UNIQUE_CLASS_LEVEL_UNSUPPORTED,
                Code.UNIQUE_MEMBER_UNSUPPORTED,
                Code.UNREGISTERED_DECLARATION_FORM);
        return Collections.unmodifiableMap(map);
    }

    private static void put(Map<String, Family> map, Family family, Code... codes) {
        for (Code code : codes) {
            Family previous = map.put(code.code(), family);
            if (previous != null) {
                throw new IllegalStateException(
                        "缺口码不许同时属于两个家族: " + code.code() + "（" + previous + " 与 " + family + "）");
            }
        }
    }

    /** 该码的家族；不是缺口码（含排除表里那些）返回空——「没有这一项」本身就是答案。 */
    public static java.util.Optional<Family> familyOf(String code) {
        return java.util.Optional.ofNullable(code == null ? null : FAMILIES.get(code));
    }

    /** 某个家族的全部码（按家族枚举顺序与码字典序无关，结果稳定）。 */
    public static Set<String> codesOf(Family family) {
        Set<String> codes = new java.util.TreeSet<>();
        FAMILIES.forEach((code, owner) -> {
            if (owner == family) {
                codes.add(code);
            }
        });
        return Collections.unmodifiableSet(codes);
    }

    /**
     * 缺口归属的两级：这一条债<b>点不点得名</b>。
     *
     * <p>为什么不并进 {@link Code}：级别是<b>行的属性</b>，不是码的属性——同一条码在归属数据接上之前
     * 产 {@code scope=host}，接上之后按模组逐条产 {@code scope=artifact}。写死在码上会让那一天变成改码表。
     *
     * <p>两级在报表里的处置不同（主导者 2026-12-01 定）：制品级进该制品的 {@code gaps}、不进通过率分子；
     * 宿主级单列一栏，<b>不动任何制品的判决</b>，但启动摘要、{@code unimute-report.json}、报表各占一行。
     */
    public enum Scope {
        /** 制品级：点得名受影响的是哪件制品。 */
        ARTIFACT,
        /** 宿主级：点不出受影响者，记 {@code mod=host}，不拿某个模组的名字替我们背债。 */
        HOST
    }

    /**
     * 码 → <b>默认</b>归属级。表里没写的码是 {@link Scope#ARTIFACT}——缺口绝大多数长在某个制品上。
     *
     * <p>「默认」两个字是实的：缺口行自带 {@code scope=} 分量时以那一行为准（见
     * {@link Code#CAPABILITY_DATA_NOT_PERSISTED}），这张表只在行里没写时兜底。
     */
    private static final Map<String, Scope> SCOPES = Map.of(
            Code.CAPABILITY_DATA_NOT_PERSISTED.code(), Scope.HOST,
            Code.STATIC_MEMBER_PATCH_UNAVAILABLE.code(), Scope.HOST);

    /**
     * 该码的默认归属级。未登记的码按 {@link Scope#ARTIFACT} 回答——它只用于兜底打印，
     * 不承担「这个码存不存在」的判定，那个问题归 {@link #isCapabilityGap(String)}。
     */
    static Scope scopeOf(String code) {
        return SCOPES.getOrDefault(code, Scope.ARTIFACT);
    }

    private static final Set<String> ALL;

    static {
        Set<String> all = new LinkedHashSet<>();
        for (Code code : Code.values()) {
            if (!all.add(code.code())) {
                throw new IllegalStateException("能力缺口码重复登记: " + code.code());
            }
        }
        if (!all.equals(new LinkedHashSet<>(REGISTERED))) {
            Set<String> missing = new LinkedHashSet<>(all);
            missing.removeAll(REGISTERED);
            Set<String> unknown = new LinkedHashSet<>(REGISTERED);
            unknown.removeAll(all);
            throw new IllegalStateException("能力缺口码登记表与枚举不一致：枚举有而未登记 " + missing
                    + "；登记了但枚举里没有 " + unknown);
        }
        Set<String> gaps = new LinkedHashSet<>(all);
        for (String excluded : NOT_A_CAPABILITY_GAP) {
            if (!all.contains(excluded)) {
                throw new IllegalStateException("排除表里的码不在枚举里，排除它就是空的: " + excluded);
            }
            gaps.remove(excluded);
        }
        // 归属级表的两个自检：键必须是真码；宿主级的债按定义是我们的，不许被排除成模组的事。
        for (String scopeKey : SCOPES.keySet()) {
            if (!all.contains(scopeKey)) {
                throw new IllegalStateException("归属级表里的码不在枚举里: " + scopeKey);
            }
        }
        for (String code : all) {
            if (scopeOf(code) == Scope.HOST && NOT_A_CAPABILITY_GAP.contains(code)) {
                throw new IllegalStateException(
                        "宿主级缺口码不许算成模组的事——那是拿模组的名字替我们背债: " + code);
            }
        }
        ALL = Collections.unmodifiableSet(gaps);
        // 家族自检：每个缺口码恰好一家；家族表里的键必须是真码，且不许把「不是缺口」的码拉进来。
        for (String code : ALL) {
            if (!FAMILIES.containsKey(code)) {
                throw new IllegalStateException("缺口码没有归族——家族表漏了它: " + code);
            }
        }
        for (String code : FAMILIES.keySet()) {
            if (!all.contains(code)) {
                throw new IllegalStateException("家族表里的码不在枚举里: " + code);
            }
            if (NOT_A_CAPABILITY_GAP.contains(code)) {
                throw new IllegalStateException("不是缺口的码不许有缺口家族（那是给模组的事编一笔债）: " + code);
            }
        }
    }

    private CapabilityGapCodes() {}

    /** 已登记的能力缺口码（插入顺序固定：枚举声明顺序）。 */
    public static Set<String> all() {
        return ALL;
    }

    /**
     * 枚举里有、但不算我方债的码（判据上说的是模组的事）。
     *
     * <p>对外暴露的理由：{@code enumAndRegisteredStringsAgree} 要能核对「枚举 = 缺口 ∪ 排除」这条不变式。
     * 少了它，那条用例只能删掉，而它正是防止「枚举加了码、判定表没跟」的那道闸。
     */
    public static Set<String> notCapabilityGaps() {
        return NOT_A_CAPABILITY_GAP;
    }

    /** 该失败码是否属于能力缺口；未知码与空值一律返回 false（不猜测）。 */
    public static boolean isCapabilityGap(String code) {
        return code != null && ALL.contains(code);
    }
}
