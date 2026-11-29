package dev.unimute.inject.upstream;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.inject.injectAt.TransformFixtures;
import dev.unimute.inject.upstream.ConformanceCase.Delta;
import dev.unimute.inject.upstream.ConformanceCase.Fixture;
import dev.unimute.inject.upstream.ConformanceCase.Upstream;
import dev.unimute.inject.upstream.ConformanceCase.Watch;
import java.util.List;
import java.util.function.Supplier;
import org.objectweb.asm.Opcodes;

/**
 * 矩阵的形态清单：先做数据，后做断言。
 *
 * <p>每条记录都照「上游形态是什么 → 上游会怎么处置 → 我们怎么跑 → 我们哪一行判的」写，注解原文按上游元素名
 * 逐个元素写出，不加仓里没有的元素。上游结局的出处统一走 {@link UpstreamFacts}，不在用例里贴实现片段。
 *
 * <p>覆盖范围（第一版全有）：{@code @At} 全词表（含我们不支持的 {@code STORE/LOAD/JUMP/CONSTANT/INVOKE_ASSIGN}）、
 * {@code ordinal} 缺省与取值、{@code require/expect/required=false}、{@code @Slice} 端点边界、
 * 处理器签名违规族、{@code @Redirect} 的五种目标、{@code @ModifyArg/@ModifyArgs/@ModifyVariable}、
 * {@code @Overwrite} 与 {@code @Shadow}、优先级次序、{@code @LocalCapture} 成功与失败。
 */
final class ConformanceCases {

    private static final int STATIC = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC;
    private static final int INSTANCE = Opcodes.ACC_PUBLIC;

    private ConformanceCases() {}

    static List<ConformanceCase> all() {
        return List.of(
                // ---------- A：@Inject × @At 词表 ----------
                injectCase("A01", "A @Inject × @At 词表", "@Inject 在 HEAD：方法首条指令",
                        "@Inject(method = \"tick()V\", at = @At(\"HEAD\"))",
                        Upstream.applied(1, "MethodHead 把首条指令交给注入器"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.HeadMixin", Hosts.TARGET, "onTick", "()V",
                                MixinBytes.Ann.inject().methods("tick()V").at(MixinBytes.AtSpec.of("HEAD"))),
                        "tick()V", "onTick", "()V",
                        "InjectParser.java:45-46（词表含 HEAD）；injectAt/InjectTransform.java:332-334",
                        UpstreamFacts.points("MethodHead.java", 62)),

                injectCase("A02", "A @Inject × @At 词表", "@Inject 在 RETURN：两条 return 都要命中",
                        "@Inject(method = \"choose()I\", at = @At(\"RETURN\"))",
                        Upstream.applied(2, "BeforeReturn 返回每一个 RETURN 操作码"),
                        Hosts.target("choose()I", Hosts.TWO_RETURNS),
                        staticMixin("bench.mixins.ReturnMixin", Hosts.TARGET, "onReturn", "()V",
                                MixinBytes.Ann.inject().methods("choose()I").at(MixinBytes.AtSpec.of("RETURN"))),
                        "choose()I", "onReturn", "()V",
                        "injectAt/InjectTransform.java:347-355（RETURN 收集全部 return 指令）",
                        UpstreamFacts.points("BeforeReturn.java", 94)),

                injectCase("A03", "A @Inject × @At 词表", "@Inject 在 TAIL：只命中最后一处 return",
                        "@Inject(method = \"choose()I\", at = @At(\"TAIL\"))",
                        Upstream.applied(1, "BeforeFinalReturn 只取最后一个 RETURN"),
                        Hosts.target("choose()I", Hosts.TWO_RETURNS),
                        staticMixin("bench.mixins.TailMixin", Hosts.TARGET, "onTail", "()V",
                                MixinBytes.Ann.inject().methods("choose()I").at(MixinBytes.AtSpec.of("TAIL"))),
                        "choose()I", "onTail", "()V",
                        "injectAt/InjectTransform.java:334-345（TAIL 取最后一条 return）",
                        UpstreamFacts.points("BeforeFinalReturn.java", 81)),

                injectCase("A04", "A @Inject × @At 词表", "@Inject 在 INVOKE：三条相同调用全部命中",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"))",
                        Upstream.applied(3, "BeforeInvoke 的 ordinal 缺省 -1 表示全部匹配"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.InvokeMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V"))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InjectTransform.java:356-367（INVOKE 按 target 键逐条收集）",
                        UpstreamFacts.points("BeforeInvoke.java", 167)),

                injectCase("A05", "A @Inject × @At 词表", "@Inject 在 FIELD：读静态字段",
                        "@Inject(method = \"fieldRead()V\", at = @At(value = \"FIELD\", target = \"Lbench/Target;value:I\"))",
                        Upstream.applied(1, "BeforeFieldAccess 匹配字段访问指令"),
                        Hosts.target("fieldRead()V", Hosts.FIELD_READ),
                        staticMixin("bench.mixins.FieldReadMixin", Hosts.TARGET, "onField", "()V",
                                MixinBytes.Ann.inject().methods("fieldRead()V")
                                        .at(MixinBytes.AtSpec.of("FIELD").target("Lbench/Target;value:I"))),
                        "fieldRead()V", "onField", "()V",
                        "injectAt/InjectTransform.java:423-431（FIELD 用 Lowner;name:desc 匹配键）",
                        UpstreamFacts.points("BeforeFieldAccess.java", 100)),

                injectCase("A06", "A @Inject × @At 词表", "@Inject 在 FIELD：opcode=179 只命中写",
                        "@Inject(method = \"fieldWrite(I)V\", at = @At(value = \"FIELD\", target = \"Lbench/Target;value:I\", opcode = 179))",
                        Upstream.applied(1, "BeforeFieldAccess 用 opcode 收窄到 PUTSTATIC"),
                        Hosts.target("fieldWrite(I)V", Hosts.FIELD_WRITE),
                        staticMixin("bench.mixins.FieldWriteMixin", Hosts.TARGET, "onField", "()V",
                                MixinBytes.Ann.inject().methods("fieldWrite(I)V")
                                        .at(MixinBytes.AtSpec.of("FIELD").target("Lbench/Target;value:I").opcode(179))),
                        "fieldWrite(I)V", "onField", "()V",
                        "AtReader.java:100-112（opcode 只对 INVOKE/FIELD/LOAD/STORE 生效）；InjectTransform.java:455-457",
                        UpstreamFacts.inj("At.java", 193)),

                injectCase("A07", "A @Inject × @At 词表", "@Inject 在 NEW：对象构造点",
                        "@Inject(method = \"make()V\", at = @At(value = \"NEW\", target = \"Lbench/Widget;\"))",
                        Upstream.applied(1, "BeforeNew 匹配 NEW 指令"),
                        Hosts.target("make()V", Hosts.NEW_WIDGET),
                        staticMixin("bench.mixins.NewMixin", Hosts.TARGET, "onNew", "()V",
                                MixinBytes.Ann.inject().methods("make()V")
                                        .at(MixinBytes.AtSpec.of("NEW").target("Lbench/Widget;"))),
                        "make()V", "onNew", "()V",
                        "injectAt/InjectTransform.java:432-440（NEW 匹配类型键）",
                        UpstreamFacts.points("BeforeNew.java", 133)),

                injectCase("A08", "A @Inject × @At 词表", "@Inject 在 STORE：局部变量写回点",
                        "@Inject(method = \"store(I)V\", at = @At(value = \"STORE\", ordinal = 0))",
                        Upstream.applied(1, "AfterStoreLocal 匹配第 0 个 ISTORE"),
                        Hosts.target("store(I)V", Hosts.STORE_LOCAL),
                        staticMixin("bench.mixins.StoreMixin", Hosts.TARGET, "onStore", "()V",
                                MixinBytes.Ann.inject().methods("store(I)V")
                                        .at(MixinBytes.AtSpec.of("STORE").ordinal(0))),
                        "store(I)V", "onStore", "()V",
                        "AtKind.java:16-23 登记了 STORE，但 InjectParser.java:45-46 的 supportedKinds 不含它",
                        UpstreamFacts.modify("AfterStoreLocal.java", 71)),

                injectCase("A09", "A @Inject × @At 词表", "@Inject 在 LOAD：局部变量读取点",
                        "@Inject(method = \"load(I)V\", at = @At(value = \"LOAD\", ordinal = 0))",
                        Upstream.applied(1, "BeforeLoadLocal 匹配第 0 个 ILOAD"),
                        Hosts.target("load(I)V", Hosts.LOAD_LOCAL),
                        staticMixin("bench.mixins.LoadMixin", Hosts.TARGET, "onLoad", "()V",
                                MixinBytes.Ann.inject().methods("load(I)V")
                                        .at(MixinBytes.AtSpec.of("LOAD").ordinal(0))),
                        "load(I)V", "onLoad", "()V",
                        "AtKind.java:16-23 登记了 LOAD，但 InjectParser.java:45-46 的 supportedKinds 不含它",
                        UpstreamFacts.modify("BeforeLoadLocal.java", 78)),

                injectCase("A10", "A @Inject × @At 词表", "@Inject 在 JUMP：条件跳转指令",
                        "@Inject(method = \"jump(I)V\", at = @At(value = \"JUMP\", opcode = 153))",
                        Upstream.applied(1, "JumpInsnPoint 匹配 IFEQ，opcode 收窄跳转种类"),
                        Hosts.target("jump(I)V", Hosts.JUMP),
                        staticMixin("bench.mixins.JumpMixin", Hosts.TARGET, "onJump", "()V",
                                MixinBytes.Ann.inject().methods("jump(I)V")
                                        .at(MixinBytes.AtSpec.of("JUMP").opcode(153))),
                        "jump(I)V", "onJump", "()V",
                        "AtKind.java:16-23 没有 JUMP → AtReader.java:54-58 记 AT_KIND_UNKNOWN",
                        UpstreamFacts.points("JumpInsnPoint.java", 70)),

                injectCase("A11", "A @Inject × @At 词表", "@Inject 在 CONSTANT：常量装载点",
                        "@Inject(method = \"constant()V\", at = @At(\"CONSTANT\"))",
                        Upstream.applied(1, "BeforeConstant 匹配 LDC 常量"),
                        Hosts.target("constant()V", Hosts.CONSTANT),
                        staticMixin("bench.mixins.ConstantMixin", Hosts.TARGET, "onConstant", "()V",
                                MixinBytes.Ann.inject().methods("constant()V").at(MixinBytes.AtSpec.of("CONSTANT"))),
                        "constant()V", "onConstant", "()V",
                        "AtKind.java:16-23 没有 CONSTANT → AtReader.java:54-58 记 AT_KIND_UNKNOWN",
                        UpstreamFacts.points("BeforeConstant.java", 226)),

                injectCase("A12", "A @Inject × @At 词表", "@Inject 在 INVOKE_ASSIGN：调用结果写回点",
                        "@Inject(method = \"assign()V\", at = @At(value = \"INVOKE_ASSIGN\", target = \"Lbench/Sink;num()I\"))",
                        Upstream.applied(1, "AfterInvoke 匹配「调用后紧跟写回」"),
                        Hosts.target("assign()V", Hosts.INVOKE_ASSIGN),
                        staticMixin("bench.mixins.InvokeAssignMixin", Hosts.TARGET, "onAssign", "()V",
                                MixinBytes.Ann.inject().methods("assign()V")
                                        .at(MixinBytes.AtSpec.of("INVOKE_ASSIGN").target("Lbench/Sink;num()I"))),
                        "assign()V", "onAssign", "()V",
                        "AtKind.java:16-23 没有 INVOKE_ASSIGN → AtReader.java:54-58 记 AT_KIND_UNKNOWN",
                        UpstreamFacts.points("AfterInvoke.java", 70)),

                // ---------- B：ordinal ----------
                injectCase("B01", "B ordinal", "ordinal=1：只取第二条匹配",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\", ordinal = 1))",
                        Upstream.applied(1, "ordinal 从 0 起算，取第 2 条"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.OrdinalMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V").ordinal(1))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InjectTransform.java:472-483（ordinal≥0 只取命中列表第 N 条）",
                        UpstreamFacts.inj("At.java", 185)),

                injectCase("B02", "B ordinal", "ordinal=-1 显式写出：上游语义是「全部匹配」",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\", ordinal = -1))",
                        Upstream.applied(3, "At.ordinal 的 javadoc：-1 不改变行为，返回全部匹配"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.NegativeOrdinalMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V").ordinal(-1))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InjectTransform.java:581-596（ordinal=-1 与不写等价、返回全部匹配）",
                        UpstreamFacts.inj("At.java", 175)),

                injectCase("B03", "B ordinal", "ordinal=5 超出 3 处命中：这一轮没找到目标，按 require/expect 收场",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\", ordinal = 5))",
                        Upstream.passes("ordinal 是该注入点自己的匹配集合里的序号（At.java:174-185），越界 = 这一轮没有目标；"
                                + "没写 require 时按 defaultRequire=0（MixinConfig.java:87）安静跳过，不拒绝、也不挪到相邻指令"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.OrdinalOutOfRangeMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V").ordinal(5))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InjectTransform.java:596-602（越界 → AT_TARGET_ABSENT_IN_METHOD，「这一轮没有目标」）+ InjectionEngine.java:889（要求数 0 → SKIPPED）",
                        UpstreamFacts.points("AfterInvoke.java", 55)),

                // ---------- C：require / expect / required=false ----------
                injectCase("C01", "C require/expect", "require=0 且零匹配：上游不报错",
                        "@Inject(method = \"tick()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;absent()V\"), require = 0)",
                        Upstream.passes("require=0 使 requiredCallbackCount=0，零注入不失败"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.RequireZeroMixin", Hosts.TARGET, "onTick", "()V",
                                MixinBytes.Ann.inject().methods("tick()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;absent()V")).require(0)),
                        "tick()V", "onTick", "()V",
                        "injectAt/InjectTransform.java:158-163（注入点零候选）+ InjectionEngine.java:873-885（要求数为 0 时落 SKIPPED 台账行，不是拒绝）",
                        UpstreamFacts.struct("InjectionInfo.java", 401)),

                injectCase("C07", "C require/expect", "require=1 且恰好命中一处：上游正常注入",
                        "@Inject(method = \"call()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), require = 1)",
                        Upstream.applied(1, "注入 1 处 ≥ require 1，正常落地"),
                        Hosts.target("call()V", Hosts.ONE_CALL),
                        staticMixin("bench.mixins.RequireOneMatchedMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("call()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")).require(1)),
                        "call()V", "onCall", "()V",
                        "InjectParser.java:36（require 进元素白名单）+ InjectionEngine.java:921-935（要求数取 require，缺省 defaultRequire）",
                        UpstreamFacts.struct("InjectionInfo.java", 401)),

                injectCase("C08", "C require/expect", "未声明 require 且零匹配：上游按 defaultRequire=0 放行",
                        "@Inject(method = \"tick()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;absent()V\"))",
                        Upstream.passes("不写 require 时 requiredCallbackCount 取 defaultRequire=0，零匹配不失败"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.DefaultRequireMixin", Hosts.TARGET, "onTick", "()V",
                                MixinBytes.Ann.inject().methods("tick()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;absent()V"))),
                        "tick()V", "onTick", "()V",
                        "InjectionEngine.java:76（DEFAULT_REQUIRE=0）+ 921-935（不写 require 时要求数为 0）+ 873-885（零匹配落 SKIPPED）",
                        UpstreamFacts.struct("InjectionInfo.java", 404)),

                injectCase("C02", "C require/expect", "require=1 且零匹配：上游硬失败",
                        "@Inject(method = \"tick()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;absent()V\"), require = 1)",
                        Upstream.fails("注入 0 处 < require 1 → Critical injection failure"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.RequireOneMixin", Hosts.TARGET, "onTick", "()V",
                                MixinBytes.Ann.inject().methods("tick()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;absent()V")).require(1)),
                        "tick()V", "onTick", "()V",
                        "injectAt/InjectTransform.java:217-222（AT_TARGET_ABSENT_IN_METHOD）",
                        UpstreamFacts.struct("InjectionInfo.java", 529)),

                injectCase("C03", "C require/expect", "require=2 只有 1 处匹配：上游硬失败",
                        "@Inject(method = \"call()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), require = 2)",
                        Upstream.fails("注入 1 处 < require 2 → Critical injection failure"),
                        Hosts.target("call()V", Hosts.ONE_CALL),
                        staticMixin("bench.mixins.RequireTwoMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("call()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")).require(2)),
                        "call()V", "onCall", "()V",
                        "InjectionEngine.java:849-877（只用 requiredCount 参数，plan.require() 未参与）",
                        UpstreamFacts.struct("InjectionInfo.java", 529)),

                injectCase("C04", "C require/expect", "expect=1 而实际 3 处：默认配置下上游不报错",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), expect = 1)",
                        Upstream.passes("expect 只在 DEBUG_INJECTORS 选项打开时才核对"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.ExpectMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")).expect(1)),
                        "calls()V", "onCall", "()V",
                        "SelectorParser.java:69,75-79（expect 进计划）；InjectTransform 不核对它",
                        UpstreamFacts.struct("InjectionInfo.java", 397)),

                injectCase("C05", "C require/expect", "required=false 的配置 + 目标类不存在：上游整份配置跳过",
                        "mixins.json: \"required\": false；@Mixin(targets = \"bench.Missing\")",
                        Upstream.passes("required=false 的配置在目标环境缺席时整体跳过，不报错"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        MixinBytes.Mixin.of("bench.mixins.OptionalTargetMixin").targets("bench.Missing")
                                .method("onTick", "()V", STATIC, null,
                                        MixinBytes.Ann.inject().methods("tick()V").at(MixinBytes.AtSpec.of("HEAD")))
                                .source(),
                        "tick()V", "onTick", "()V",
                        "InjectionEngine.java:1026-1031（只有 @Pseudo 才算可选；配置层 required 无对应实现）",
                        UpstreamFacts.transform("MixinConfig.java", 417)),

                injectCase("C06", "C require/expect", "@Pseudo + 目标类不存在：上游按可选目标跳过",
                        "@Mixin(targets = \"bench.Missing\") + @Pseudo",
                        Upstream.passes("Pseudo 声明目标可以不存在，缺席不报错"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        MixinBytes.Mixin.of("bench.mixins.PseudoMixin").targets("bench.Missing").pseudo()
                                .method("onTick", "()V", STATIC, null,
                                        MixinBytes.Ann.inject().methods("tick()V").at(MixinBytes.AtSpec.of("HEAD")))
                                .source(),
                        "tick()V", "onTick", "()V",
                        "InjectionEngine.java:1059-1069 + 1018-1023（SKIPPED_OPTIONAL_TARGET）",
                        UpstreamFacts.api("Pseudo.java", 39)),

                injectCase("C09", "C require/expect", "require=-1 显式写：上游当作「用配置缺省」，零匹配不报错",
                        "@Inject(method = \"tick()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;absent()V\"), require = -1)",
                        Upstream.passes("InjectionInfo.java:387-390：require 只有 > -1 才覆盖配置值，-1 保留 defaultRequire=0；"
                                + ":466 只在 injected < required 时硬失败"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.RequireNegativeMixin", Hosts.TARGET, "onTick", "()V",
                                MixinBytes.Ann.inject().methods("tick()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;absent()V")).require(-1)),
                        "tick()V", "onTick", "()V",
                        "本树 SelectorParser.java:77-80：require < 0 记 ELEMENT_UNSUPPORTED 并丢掉整条注解"
                                + "（return new AnnotationParse(List.of(), rejections)）；上游 InjectionInfo.java:387-390 把 -1 折成 defaultRequire",
                        UpstreamFacts.struct("InjectionInfo.java", 389)),

                injectCase("C10", "C require/expect", "expect=3 而实际 1 处：上游默认不核对、不失败",
                        "@Inject(method = \"call()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), expect = 3)",
                        Upstream.passes("InjectionInfo.java:381-383 读 expect；:461-464 只在 DEBUG_INJECTORS 打开且 injected < expected 时才报"),
                        Hosts.target("call()V", Hosts.ONE_CALL),
                        staticMixin("bench.mixins.ExpectTooManyMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("call()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")).expect(3)),
                        "call()V", "onCall", "()V",
                        "整合树 InjectParser.java:31（白名单无 expect）；分支与本树 InjectParser.java:36 收 expect + InjectionEngine.java:721/758 只透传进计划，"
                                + "全仓没有按 expect 失败的判据（默认不核对，与上游同向）",
                        UpstreamFacts.struct("InjectionInfo.java", 462)),

                injectCase("C11", "C require/expect", "allow=2：上游只把它当「最多接受几处」的上限",
                        "@Inject(method = \"call()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), allow = 2)",
                        Upstream.applied(1, "InjectionInfo.java:393-395：maxCallbackCount = max(max(required,1), allow)，"
                                + "是上限不是要求 → 命中 1 处照样落地"),
                        Hosts.target("call()V", Hosts.ONE_CALL),
                        staticMixin("bench.mixins.AllowMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("call()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")).allow(2)),
                        "call()V", "onCall", "()V",
                        "本树 InjectParser.java:36 的 element 白名单没有 allow → SelectorParser 记 ELEMENT_UNSUPPORTED，"
                                + "其余元素照常落地（台账同时有 APPLIED 与 REFUSED）；--strict 下整条拒",
                        UpstreamFacts.struct("InjectionInfo.java", 394)),

                // ---------- D：@Slice 端点边界 ----------
                injectCase("D01", "D @Slice 端点", "from=INVOKE#0 to=INVOKE#1：闭区间的上界指令也在区间内",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), slice = @Slice(from = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\", ordinal = 0), to = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\", ordinal = 1)))",
                        Upstream.applied(2, "MethodSlice 的 from/to 都是闭端点"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.SliceWindowMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V"))
                                        .slice(MixinBytes.SliceSpec.of(
                                                MixinBytes.AtSpec.to("Lbench/Sink;step()V").ordinal(0),
                                                MixinBytes.AtSpec.to("Lbench/Sink;step()V").ordinal(1)))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InstructionRange.java:15-25（闭区间）+ 121-140",
                        UpstreamFacts.inj("code/MethodSlice.java", 317)),

                injectCase("D02", "D @Slice 端点", "from=INVOKE#1 to=INVOKE#1：两端相同仍是一处",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), slice = @Slice(from = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\", ordinal = 1), to = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\", ordinal = 1)))",
                        Upstream.applied(1, "两端落在同一条指令时区间含该条指令"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.SliceSingleMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V"))
                                        .slice(MixinBytes.SliceSpec.of(
                                                MixinBytes.AtSpec.to("Lbench/Sink;step()V").ordinal(1),
                                                MixinBytes.AtSpec.to("Lbench/Sink;step()V").ordinal(1)))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InstructionRange.java:20-21（端点本身属于区间）",
                        UpstreamFacts.inj("code/MethodSlice.java", 322)),

                injectCase("D03", "D @Slice 端点", "from/to 都用 :LAST 说明符",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), slice = @Slice(from = @At(value = \"INVOKE:LAST\", target = \"Lbench/Sink;step()V\"), to = @At(value = \"INVOKE:LAST\", target = \"Lbench/Sink;step()V\")))",
                        Upstream.applied(1, "说明符 LAST 收敛到最后一处匹配"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.SliceLastMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V"))
                                        .slice(MixinBytes.SliceSpec.of(
                                                MixinBytes.AtSpec.of("INVOKE:LAST").target("Lbench/Sink;step()V"),
                                                MixinBytes.AtSpec.of("INVOKE:LAST").target("Lbench/Sink;step()V")))),
                        "calls()V", "onCall", "()V",
                        "SliceReader.java:169-177（FIRST/LAST/ONE）+ InstructionRange 端点收敛",
                        UpstreamFacts.inj("Slice.java", 129)),

                injectCase("D04", "D @Slice 端点", "from=RETURN to=HEAD：区间反向",
                        "@Inject(method = \"call()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), slice = @Slice(from = @At(\"RETURN\"), to = @At(\"HEAD\")))",
                        Upstream.fails("区间上下界反转 → 区间为空 → 匹配 0 处 → 注入失败"),
                        Hosts.target("call()V", Hosts.ONE_CALL),
                        staticMixin("bench.mixins.SliceReversedMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("call()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V"))
                                        .slice(MixinBytes.SliceSpec.of(
                                                MixinBytes.AtSpec.of("RETURN"), MixinBytes.AtSpec.of("HEAD")))),
                        "call()V", "onCall", "()V",
                        "injectAt/InstructionRange.java:63-64（REVERSED → SLICE_REVERSED）",
                        UpstreamFacts.inj("code/MethodSlice.java", 374)),

                injectCase("D06", "D @Slice 端点", "端点一条都匹配不到：整个注入点必须失效",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), slice = @Slice(from = @At(value = \"INVOKE\", target = \"Lbench/Sink;absent()V\")))",
                        Upstream.fails("端点 find 返回 failValue，区间为空 → 注入点匹配 0 处 → 注入失败"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.SliceUnmatchedMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V"))
                                        .slice(MixinBytes.SliceSpec.fromOnly(
                                                MixinBytes.AtSpec.to("Lbench/Sink;absent()V")))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InstructionRange.java:96-107（ENDPOINT_UNMATCHED → SLICE_ENDPOINT_UNMATCHED）",
                        UpstreamFacts.inj("code/MethodSlice.java", 421)),

                injectCase("D07", "D @Slice 端点", "端点匹配到三条且没给 ordinal/说明符：上游取第一条",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), slice = @Slice(from = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\")))",
                        Upstream.applied(3, "端点说明符缺省 FIRST，取第一条匹配并继续"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.SliceAmbiguousMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V"))
                                        .slice(MixinBytes.SliceSpec.fromOnly(
                                                MixinBytes.AtSpec.to("Lbench/Sink;step()V")))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InstructionRange.java:102-107（端点不收敛即 ENDPOINT_NOT_UNIQUE，不取 FIRST）",
                        UpstreamFacts.inj("code/MethodSlice.java", 405)),

                injectCase("D08", "D @Slice 端点", "端点用 :ONE 说明符但匹配到三条：两方都失败",
                        "@Inject(method = \"calls()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\"), slice = @Slice(from = @At(value = \"INVOKE:ONE\", target = \"Lbench/Sink;step()V\")))",
                        Upstream.fails("MethodSlice：ONE 说明符要求恰好一条匹配，实际三条 → InvalidSliceException"),
                        Hosts.target("calls()V", Hosts.THREE_CALLS),
                        staticMixin("bench.mixins.SliceOneMixin", Hosts.TARGET, "onCall", "()V",
                                MixinBytes.Ann.inject().methods("calls()V")
                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V"))
                                        .slice(MixinBytes.SliceSpec.fromOnly(
                                                MixinBytes.AtSpec.of("INVOKE:ONE").target("Lbench/Sink;step()V")))),
                        "calls()V", "onCall", "()V",
                        "injectAt/InstructionRange.java:202-212（唯一说明符不收敛 → ENDPOINT_NOT_UNIQUE）",
                        UpstreamFacts.inj("code/MethodSlice.java", 408)),

                injectCase("D05", "D @Slice 端点", "端点用 STORE：上游支持，我们不支持",
                        "@Inject(method = \"store(I)V\", at = @At(\"HEAD\"), slice = @Slice(from = @At(value = \"STORE\", ordinal = 0), to = @At(\"TAIL\")))",
                        Upstream.applied(1, "STORE 是已注册的注入点，可以当区间端点"),
                        Hosts.target("store(I)V", Hosts.STORE_LOCAL),
                        staticMixin("bench.mixins.SliceStoreEndpointMixin", Hosts.TARGET, "onStore", "()V",
                                MixinBytes.Ann.inject().methods("store(I)V").at(MixinBytes.AtSpec.of("HEAD"))
                                        .slice(MixinBytes.SliceSpec.fromOnly(
                                                MixinBytes.AtSpec.of("STORE").ordinal(0)))),
                        "store(I)V", "onStore", "()V",
                        "SliceReader.java:29-30,108-112（ENDPOINT_KINDS 不含 STORE → MIXIN_SLICE_UNSUPPORTED）",
                        UpstreamFacts.modify("AfterStoreLocal.java", 71)),

                // ---------- E：处理器签名 ----------
                injectCase("E01", "E 处理器签名", "一个形参都不收也不收 CallbackInfo（()V）",
                        "@Inject(method = \"tick(I)V\", at = @At(\"HEAD\")) 处理器 onTick()V",
                        Upstream.fails("checkDescriptor 要求末位 CallbackInfo；()V 既不是整份描述符也不是 simple 描述符"),
                        Hosts.target("tick(I)V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.FewerParamsMixin", Hosts.TARGET, "onTick", "()V",
                                MixinBytes.Ann.inject().methods("tick(I)V").at(MixinBytes.AtSpec.of("HEAD"))),
                        "tick(I)V", "onTick", "()V",
                        "injectAt/InjectTransform.java:288-300（未捕获时不比对目标形参）",
                        UpstreamFacts.callback("CallbackInjector.java", 277)),

                injectCase("E02", "E 处理器签名", "多一个非 CallbackInfo 形参",
                        "@Inject(method = \"tick()V\", at = @At(\"HEAD\")) 处理器 onTick(I)V",
                        Upstream.fails("Invalid descriptor on @Inject! Expected ()V but found (I)V"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.ExtraParamsMixin", Hosts.TARGET, "onTick", "(I)V",
                                MixinBytes.Ann.inject().methods("tick()V").at(MixinBytes.AtSpec.of("HEAD"))),
                        "tick()V", "onTick", "(I)V",
                        "injectAt/InjectTransform.java:283-287（末参不是 CallbackInfo → INJECT_HANDLER_SHAPE_UNSUPPORTED）",
                        UpstreamFacts.callback("CallbackInjector.java", 517)),

                injectCase("E03", "E 处理器签名", "返回类型不是 void",
                        "@Inject(method = \"tick()V\", at = @At(\"HEAD\")) 处理器 onTick()I",
                        Upstream.fails("Invalid descriptor on @Inject! Expected ()V but found ()I"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.WrongReturnMixin", Hosts.TARGET, "onTick", "()I",
                                MixinBytes.Ann.inject().methods("tick()V").at(MixinBytes.AtSpec.of("HEAD"))),
                        "tick()V", "onTick", "()I",
                        "injectAt/InjectTransform.java:277-282（返回值必须 void）",
                        UpstreamFacts.callback("CallbackInjector.java", 546)),

                injectCase("E04", "E 处理器签名", "实例处理器打在静态目标方法上",
                        "@Inject(method = \"tick()V\", at = @At(\"HEAD\")) 处理器为非 static",
                        Upstream.fails("non-static callback method ... targets a static method which is not supported"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        MixinBytes.Mixin.of("bench.mixins.InstanceHandlerMixin").targets(Hosts.TARGET)
                                .method("onTick", "()V", INSTANCE, null,
                                        MixinBytes.Ann.inject().methods("tick()V").at(MixinBytes.AtSpec.of("HEAD")))
                                .source(),
                        "tick()V", "onTick", "()V",
                        "injectAt/InjectTransform.java:162-167（MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD）",
                        "SpongePowered/Mixin@4053421 src/main/java/org/spongepowered/asm/mixin/injection/code/Injector.java:350"),

                injectCase("E05", "E 处理器签名", "前缀子集（只捕获第一个目标形参 + CallbackInfo）",
                        "@Inject(method = \"mixCall()V\" 的目标 mix(II)V, at = @At(\"HEAD\")) 处理器 (I, CallbackInfo)V",
                        Upstream.fails("checkDescriptor 的形参个数必须相等 → 前缀子集不成立"),
                        Hosts.target("twice(II)V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.PrefixParamsMixin", Hosts.TARGET, "onMix",
                                "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                                MixinBytes.Ann.inject().methods("twice(II)V").at(MixinBytes.AtSpec.of("HEAD"))),
                        "twice(II)V", "onMix",
                        "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                        "injectAt/InjectTransform.java:302-307（捕获数必须等于目标形参数 → INJECT_HANDLER_PARAMETERS_MISMATCH）",
                        UpstreamFacts.callback("CallbackInjector.java", 285)),

                new ConformanceCase("E06", "E 处理器签名", "@Coerce：处理器声明 Z，目标形参是 I",
                        "@Inject(method = \"tick(I)V\", at = @At(\"HEAD\")) 处理器 (Z, CallbackInfo)V 且 @Coerce 打在第一个形参上",
                        Upstream.applied(1, "canCoerce(Z, I) 成立 → 逐位比对放宽并插入类型转换"),
                        () -> Fixture.of(Hosts.with(Hosts.target("tick(I)V", TransformFixtures.EMPTY_VOID)),
                                Watch.of("tick(I)V", "onTick",
                                        "(ZLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V"),
                                MixinBytes.Mixin.of("bench.mixins.CoerceMixin").targets(Hosts.TARGET)
                                        .methodCoerce("onTick",
                                                "(ZLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                                                STATIC, null, List.of(0),
                                                MixinBytes.Ann.inject().methods("tick(I)V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source()),
                        "injectAt/InjectTransform.java:333,360-385（@Coerce + canCoerce：supertype / int 三态 / 数组逐维）",
                        "SpongePowered/Mixin@4053421 src/main/java/org/spongepowered/asm/mixin/injection/code/Injector.java:714"),

                injectCase("E07", "E 处理器签名", "只收 CallbackInfo（不捕获任何目标形参）",
                        "@Inject(method = \"mixCall()V\" 的目标 mix(II)V, at = @At(\"HEAD\")) 处理器 (CallbackInfo)V",
                        Upstream.applied(1, "simple callback descriptor + 不捕获局部变量时接受"),
                        Hosts.target("twice(II)V", TransformFixtures.EMPTY_VOID),
                        staticMixin("bench.mixins.OnlyCallbackInfoMixin", Hosts.TARGET, "onMix",
                                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                                MixinBytes.Ann.inject().methods("twice(II)V").at(MixinBytes.AtSpec.of("HEAD"))),
                        "twice(II)V", "onMix",
                        "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                        "injectAt/InjectTransform.java:288-300（末参是 CallbackInfo 且未捕获形参）",
                        UpstreamFacts.callback("CallbackInjector.java", 279)),

                // ---------- F：@Redirect ----------
                redirectCase("F01", "F @Redirect", "实例方法调用：接收者成为处理器第一个形参",
                        "@Redirect(method = \"pingCall(Lbench/Sink;)V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;ping(I)I\")) 处理器 (Lbench/Sink;I)I",
                        Upstream.applied(1, "RedirectInjector 支持 INVOKE，接收者作为首位形参"),
                        Hosts.target("pingCall(Lbench/Sink;)V", Hosts.PING_CALL),
                        "pingCall(Lbench/Sink;)V", "redirectPing", "(Lbench/Sink;I)I",
                        "Lbench/Sink;ping(I)I",
                        "redirect/RedirectTransform.java:30-45（实例调用的接收者即首位形参）",
                        UpstreamFacts.invoke("RedirectInjector.java", 260)),

                redirectCase("F02", "F @Redirect", "静态方法调用",
                        "@Redirect(method = \"tick()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\")) 处理器 ()V",
                        Upstream.applied(1, "静态调用就地替换为静态处理器"),
                        Hosts.target("tick()V", Hosts.ONE_CALL),
                        "tick()V", "redirectStep", "()V",
                        "Lbench/Sink;step()V",
                        "redirect/RedirectTransform.java:30-45",
                        UpstreamFacts.invoke("RedirectInjector.java", 275)),

                redirectCase("F03", "F @Redirect", "字段读",
                        "@Redirect(method = \"fieldRead()V\", at = @At(value = \"FIELD\", target = \"Lbench/Target;value:I\")) 处理器 ()I",
                        Upstream.applied(1, "RedirectInjector 支持字段读改写"),
                        Hosts.target("fieldRead()V", Hosts.FIELD_READ),
                        "fieldRead()V", "redirectField", "()I",
                        null,
                        "RedirectParser.java:24 收下 FIELD；redirect/RedirectTransform.java:266-286（replaceField 真正改写字段访问）",
                        UpstreamFacts.invoke("RedirectInjector.java", 410)),

                redirectCase("F04", "F @Redirect", "字段写",
                        "@Redirect(method = \"fieldWrite(I)V\", at = @At(value = \"FIELD\", target = \"Lbench/Target;value:I\", opcode = 179)) 处理器 (I)V",
                        Upstream.applied(1, "RedirectInjector 支持字段写改写"),
                        Hosts.target("fieldWrite(I)V", Hosts.FIELD_WRITE),
                        "fieldWrite(I)V", "redirectField", "(I)V",
                        null,
                        "redirect/RedirectTransform.java:266-286（replaceField）+ 320-331（读写描述符）",
                        UpstreamFacts.invoke("RedirectInjector.java", 428)),

                redirectCase("F05", "F @Redirect", "对象构造 NEW",
                        "@Redirect(method = \"make()V\", at = @At(value = \"NEW\", target = \"Lbench/Widget;\")) 处理器 ()Lbench/Widget;",
                        Upstream.applied(1, "RedirectInjector 支持 NEW（构造点）"),
                        Hosts.target("make()V", Hosts.NEW_WIDGET),
                        "make()V", "redirectNew", "()Lbench/Widget;",
                        null,
                        "redirect/RedirectTransform.java:113-118（REDIRECT_AT_KIND_UNSUPPORTED）",
                        UpstreamFacts.invoke("RedirectInjector.java", 295)),

                redirectCase("F06", "F @Redirect", "primitive/boxed 不匹配：()I 换成 ()Ljava/lang/Integer;",
                        "@Redirect(method = \"numCall()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;num()I\")) 处理器 ()Ljava/lang/Integer;",
                        Upstream.fails("处理器描述符与被替换调用不等价 → 描述符不匹配错误"),
                        Hosts.target("numCall()V", Hosts.INVOKE_ASSIGN),
                        "numCall()V", "redirectNum", "()Ljava/lang/Integer;",
                        "Lbench/Sink;num()I",
                        "redirect/RedirectTransform.java:47-50（REDIRECT_HANDLER_DESCRIPTOR_MISMATCH）",
                        UpstreamFacts.invoke("RedirectInjector.java", 337)),

                new ConformanceCase("F07", "F @Redirect",
                        "同一个 INVOKE 上既有 @Inject 又有 @Redirect：两条都要落地；**先后由我们自定**（0.8.5 只按声明顺序）",
                        "@Inject(at = @At(value = \"INVOKE\", target = \"Lbench/Sink;step()V\")) 处理器 onBefore()V"
                                + " + @Redirect(同一 at) 处理器 redirectStep()V",
                        Upstream.applied(2,
                                "0.8.5 无分相：`MixinTargetContext:1346,1353` 就按 `this.injectors` 的列表顺序逐个注入，"
                                        + "次序由声明顺序决定、与注解类型无关（0.8.5 的 InjectionInfo 根本没有 order 成员）。"
                                        + "本例两条都落地，但**跨类型的先后不由上游规定**"),
                        () -> Fixture.of(Hosts.with(Hosts.target("call()V", Hosts.ONE_CALL)),
                                Watch.of("call()V", List.of(
                                        new Watch.Handler("onBefore", "()V"),
                                        new Watch.Handler("redirectStep", "()V"))),
                                MixinBytes.Mixin.of("bench.mixins.InjectAndRedirectMixin").targets(Hosts.TARGET)
                                        .method("onBefore", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("call()V")
                                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")))
                                        .method("redirectStep", "()V", STATIC, null,
                                                MixinBytes.Ann.redirect().methods("call()V")
                                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")))
                                        .source()),
                        "InjectionEngine.java:724-731,777-782（段内按 kind().name() 字母序，INJECT 排在 REDIRECT 之前）——"
                                + "这是**本项目自定的稳定次序**，不是照上游来的：0.8.5 按声明顺序，我们按注解类型名",
                        UpstreamFacts.v085("MixinTargetContext.java", 1353)),

                new ConformanceCase("F08", "F @Redirect",
                        "两条 @Redirect 打同一格：上游按 priority 仲裁，低优先级那条 warn+跳过",
                        "@Mixin(priority = 1500) 的 @Redirect 与 @Mixin(priority = 500) 的 @Redirect，at 完全相同（INVOKE Lbench/Sink;step()V）",
                        Upstream.appliedInOrder(1, "redirectHigh",
                                "invoke/RedirectInjector.java:270：后到者 other.priority >= this.priority → warn 并跳过，"
                                        + "所以字节码里只留高优先级那条（:355-362 落替换前再核一次同一判据）"),
                        () -> Fixture.of(Hosts.with(Hosts.target("call()V", Hosts.ONE_CALL)),
                                Watch.of("call()V", List.of(
                                        new Watch.Handler("redirectHigh", "()V"),
                                        new Watch.Handler("redirectLow", "()V"))),
                                MixinBytes.Mixin.of("bench.mixins.AaaLowMixin").targets(Hosts.TARGET)
                                        .priority(500)
                                        .method("redirectLow", "()V", STATIC, null,
                                                MixinBytes.Ann.redirect().methods("call()V")
                                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")))
                                        .source(),
                                MixinBytes.Mixin.of("bench.mixins.ZzzHighMixin").targets(Hosts.TARGET)
                                        .priority(1500)
                                        .method("redirectHigh", "()V", STATIC, null,
                                                MixinBytes.Ann.redirect().methods("call()V")
                                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")))
                                        .source()),
                        "inject 全包 grep priority 只有 InjectionEngine.java:865 的一句注释「不做按 priority 挑一个继续的软化」——"
                                + "**仲裁本身零实现**；Mixin 的应用次序是 byMixin 的 TreeMap（类名字母序）",
                        UpstreamFacts.invoke("RedirectInjector.java", 270)),

                new ConformanceCase("F09", "F @Redirect",
                        "同格两条 @Redirect、其中一条带 @Final：上游读 @Final，我们完全不读",
                        "@Final 打在 priority = 1000 的 @Redirect 上，另一条 priority = 1000 的 @Redirect 打同一格",
                        Upstream.applied(1,
                                "invoke/RedirectInjector.java:270-277：同优先级后到者 warn+跳过；"
                                        + "若先到的那条带 @Final 且后到者优先级严格更高则抛。两条分支都不允许两个 @Redirect 同时写进同一格；"
                                        + "这里同优先级走 warn 分支，只留一条（留哪条取决于应用顺序，本行不判）"),
                        () -> Fixture.of(Hosts.with(Hosts.target("call()V", Hosts.ONE_CALL)),
                                Watch.of("call()V", List.of(
                                        new Watch.Handler("redirectFinal", "()V"),
                                        new Watch.Handler("redirectPlain", "()V"))),
                                MixinBytes.Mixin.of("bench.mixins.FinalRedirectMixin").targets(Hosts.TARGET)
                                        .priority(1000)
                                        .method("redirectFinal", "()V", STATIC, null,
                                                MixinBytes.Ann.redirect().methods("call()V")
                                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")),
                                                MixinBytes.Ann.of(MixinBytes.FINAL))
                                        .source(),
                                MixinBytes.Mixin.of("bench.mixins.PlainRedirectMixin").targets(Hosts.TARGET)
                                        .priority(1000)
                                        .method("redirectPlain", "()V", STATIC, null,
                                                MixinBytes.Ann.redirect().methods("call()V")
                                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")))
                                        .source()),
                        "inject 全包对 @Final 零处理（AnnotationElements 不读它）；同格仲裁同样为零——"
                                + "InjectionEngine.java:865 只有一句「不做按 priority 挑一个继续」的注释，没有判据",
                        UpstreamFacts.invoke("RedirectInjector.java", 274)),

                new ConformanceCase("F10", "F @Redirect",
                        "同格两条 @Redirect、优先级低的那条处理器名字母序在前：上游保高优先级，我们保名字在前的",
                        "@Mixin(priority = 1500) 的处理器 redirectZebra + @Mixin(priority = 500) 的处理器 redirectAlpha，"
                                + "at 完全相同（INVOKE Lbench/Sink;step()V）",
                        Upstream.appliedInOrder(1, "redirectZebra",
                                "invoke/RedirectInjector.java:270：后到者（500）不高于已有者（1500）→ warn+跳过，"
                                        + "字节码只剩 redirectZebra；与 F08/F09 只差处理器名字，优先级一模一样"),
                        () -> Fixture.of(Hosts.with(Hosts.target("call()V", Hosts.ONE_CALL)),
                                Watch.of("call()V", List.of(
                                        new Watch.Handler("redirectZebra", "()V"),
                                        new Watch.Handler("redirectAlpha", "()V"))),
                                MixinBytes.Mixin.of("bench.mixins.HighPriorityMixin").targets(Hosts.TARGET)
                                        .priority(1500)
                                        .method("redirectZebra", "()V", STATIC, null,
                                                MixinBytes.Ann.redirect().methods("call()V")
                                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")))
                                        .source(),
                                MixinBytes.Mixin.of("bench.mixins.LowPriorityMixin").targets(Hosts.TARGET)
                                        .priority(500)
                                        .method("redirectAlpha", "()V", STATIC, null,
                                                MixinBytes.Ann.redirect().methods("call()V")
                                                        .at(MixinBytes.AtSpec.to("Lbench/Sink;step()V")))
                                        .source()),
                        "inject 全仓零 priority 判据（InjectionEngine.java:865 只有一句注释）；同格两条 @Redirect "
                                + "谁落地由处理器名字母序决定——本行与 F08/F09 只改名字，赢家就跟着名字换",
                        UpstreamFacts.invoke("RedirectInjector.java", 270)),

                // ---------- G：@ModifyArg / @ModifyArgs / @ModifyVariable ----------
                modifyArgCase("G01", "G 实参族", "@ModifyArg index=0：改第一个实参",
                        "@ModifyArg(method = \"mixCall()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;mix(II)V\"), index = 0) 处理器 (I)I",
                        Upstream.applied(1, "index 指定被改的实参位"),
                        Hosts.target("mixCall()V", Hosts.MIX_CALL),
                        "mixCall()V", "onArg", "(I)I", "Lbench/Sink;mix(II)V", 0,
                        "arg/ArgInjectionParser.java:158-175 + arg/ArgTransform.java:121",
                        UpstreamFacts.invoke("ModifyArgInjector.java", 155)),

                modifyArgCase("G02", "G 实参族", "@ModifyArg index=-1 且两个同类型实参：上游要求显式 index",
                        "@ModifyArg(method = \"mixCall()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;mix(II)V\")) 处理器 (I)I",
                        Upstream.fails("Found duplicate args ... Please specify index of desired arg"),
                        Hosts.target("mixCall()V", Hosts.MIX_CALL),
                        "mixCall()V", "onArg", "(I)I", "Lbench/Sink;mix(II)V", null,
                        "arg/ArgPointResolver.java:407（ARG_INDEX_AMBIGUOUS：index=-1 自动模式要求唯一）",
                        UpstreamFacts.invoke("ModifyArgInjector.java", 170)),

                modifyArgCase("G03", "G 实参族", "@ModifyArg 打在 HEAD 上：上游要求注入点是调用",
                        "@ModifyArg(method = \"tick()V\", at = @At(\"HEAD\")) 处理器 (I)I",
                        Upstream.fails("注入点不是方法调用指令 → 注入器拒绝"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        "tick()V", "onArg", "(I)I", null, 0,
                        "arg/ArgInjectionParser.java:49,232-239（ModifyArg 只接受 INVOKE → AT_KIND_UNSUPPORTED）",
                        UpstreamFacts.invoke("InvokeInjector.java", 77)),

                modifyArgsCase("G04", "G 实参族", "@ModifyArgs：一次拿到整组实参",
                        "@ModifyArgs(method = \"mixCall()V\", at = @At(value = \"INVOKE\", target = \"Lbench/Sink;mix(II)V\")) 处理器 (Lorg/spongepowered/asm/mixin/injection/invoke/arg/Args;)V",
                        Upstream.applied(1, "Args 对象承载整组实参"),
                        Hosts.target("mixCall()V", Hosts.MIX_CALL),
                        "mixCall()V", "onArgs",
                        "(Lorg/spongepowered/asm/mixin/injection/invoke/arg/Args;)V",
                        "Lbench/Sink;mix(II)V",
                        "arg/ArgInjectionParser.java:44-47 + arg/ArgTransform.java（MODIFY_ARGS 路径）",
                        UpstreamFacts.invoke("ModifyArgsInjector.java", 79)),

                modifyVariableCase("G05", "G 实参族", "@ModifyVariable index=0（形参槽）",
                        "@ModifyVariable(method = \"tick(I)V\", at = @At(\"HEAD\"), index = 0) 处理器 (I)I",
                        Upstream.applied(1, "index 指向方法的第 0 个形参槽"),
                        Hosts.targetWithLocals("tick(I)V",
                                List.of(new Hosts.Local("x", "I", 0)), TransformFixtures.EMPTY_VOID),
                        "tick(I)V", "onVar", "(I)I", 0, null, null,
                        "arg/ArgInjectionParser.java:44 + arg/ArgTransform.java:121（MODIFY_VARIABLE 路径）",
                        UpstreamFacts.inj("ModifyVariable.java", 167)),

                modifyVariableCase("G06", "G 实参族", "@ModifyVariable ordinal=0（有 LocalVariableTable）",
                        "@ModifyVariable(method = \"store(I)V\", at = @At(\"STORE\"), ordinal = 0) 处理器 (I)I",
                        Upstream.applied(1, "ordinal 在同类型局部变量里取第 0 个"),
                        Hosts.targetWithLocals("store(I)V",
                                List.of(new Hosts.Local("x", "I", 0), new Hosts.Local("y", "I", 1)),
                                Hosts.STORE_PARAM),
                        "store(I)V", "onVar", "(I)I", null, 0, null,
                        "arg/ArgPointResolver.java（ordinal 判别器）+ ArgInjectionParser.java:175",
                        UpstreamFacts.inj("ModifyVariable.java", 158)),

                modifyVariableCase("G07", "G 实参族", "@ModifyVariable ordinal=0 但目标方法没有 LocalVariableTable",
                        "@ModifyVariable(method = \"store(I)V\", at = @At(\"STORE\"), ordinal = 0) 处理器 (I)I",
                        Upstream.fails("没有局部变量表 → 无法用 ordinal 判别是哪个变量"),
                        Hosts.target("store(I)V", Hosts.STORE_LOCAL),
                        "store(I)V", "onVar", "(I)I", null, 0, null,
                        "arg/ArgPointResolver.java:465（VARIABLE_ORDINAL_WITHOUT_LVT）",
                        UpstreamFacts.modify("ModifyVariableInjector.java", 132)),

                modifyVariableCase("G08", "G 实参族", "@ModifyVariable 在 STORE 上（index=1）",
                        "@ModifyVariable(method = \"store(I)V\", at = @At(\"STORE\"), index = 1) 处理器 (I)I",
                        Upstream.applied(1, "STORE 注入点上改写被写回的局部变量"),
                        Hosts.targetWithLocals("store(I)V",
                                List.of(new Hosts.Local("x", "I", 0), new Hosts.Local("y", "I", 1)),
                                Hosts.STORE_LOCAL),
                        "store(I)V", "onVar", "(I)I", 1, null, null,
                        "arg/ArgInjectionParser.java:50-52（VARIABLE_POINTS 含 STORE）",
                        UpstreamFacts.modify("AfterStoreLocal.java", 71)),

                modifyVariableCase("G09", "G 实参族", "@ModifyVariable argsOnly=true：只匹配方法形参",
                        "@ModifyVariable(method = \"store(I)V\", at = @At(\"STORE\"), argsOnly = true) 处理器 (I)I",
                        Upstream.applied(1, "argsOnly 把判别范围收窄到方法形参"),
                        Hosts.targetWithLocals("store(I)V",
                                List.of(new Hosts.Local("x", "I", 0), new Hosts.Local("y", "I", 1)),
                                Hosts.STORE_PARAM),
                        "store(I)V", "onVar", "(I)I", null, null, true,
                        "arg/ArgInjectionParser.java:192（读 argsOnly 进计划）",
                        UpstreamFacts.inj("ModifyVariable.java", 188)),

                // ---------- H：@Overwrite / @Shadow / priority ----------
                overwriteCase("H01", "H Overwrite/Shadow", "@Overwrite 替换目标方法",
                        "@Overwrite 处理器 tick()V",
                        Upstream.applied(0, "整方法被替换，不再有回调插入"),
                        Hosts.instanceTarget("tick()V", TransformFixtures.EMPTY_VOID),
                        "tick()V", "tick", "()V",
                        "overwrite/OverwriteTransform.java + InjectionEngine.java:820-826",
                        UpstreamFacts.transform("MixinApplicatorStandard.java", 553)),

                overwriteCase("H02", "H Overwrite/Shadow", "@Overwrite 目标方法不存在",
                        "@Overwrite 处理器 absent()V",
                        Upstream.fails("Overwrite target was not located in target class"),
                        Hosts.target("tick()V", TransformFixtures.EMPTY_VOID),
                        "absent()V", "absent", "()V",
                        "SelectorParser.java:206-211（TARGET_METHOD_ABSENT）",
                        UpstreamFacts.transform("MixinApplicatorStandard.java", 577)),

                new ConformanceCase("H03", "H Overwrite/Shadow", "@Shadow 字段在宿主里不存在（处理器没引用它）",
                        "@Shadow private int missing;",
                        Upstream.fails("@Shadow field missing was not located in the target class"),
                        () -> Fixture.of(Hosts.with(Hosts.target("tick()V", TransformFixtures.EMPTY_VOID)),
                                Watch.of("tick()V", "onTick", "()V"),
                                MixinBytes.Mixin.of("bench.mixins.ShadowLooseMixin").targets(Hosts.TARGET)
                                        .shadowField("missing", "I")
                                        .method("onTick", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source()),
                        "injectAt/MixinMerge.java:211-221（整条继承链上声明的全部 @Shadow 逐条核对，不再只看被引用的）",
                        UpstreamFacts.transform("MixinPreProcessorStandard.java", 629)),

                new ConformanceCase("H04", "H Overwrite/Shadow", "@Shadow 字段不存在且处理器读了它",
                        "@Shadow private int missing; 处理器体 GETFIELD missing",
                        Upstream.fails("@Shadow field missing was not located in the target class"),
                        () -> Fixture.of(Hosts.with(Hosts.target("tick()V", TransformFixtures.EMPTY_VOID)),
                                Watch.of("tick()V", "onTick", "()V"),
                                MixinBytes.Mixin.of("bench.mixins.ShadowUseMixin").targets(Hosts.TARGET)
                                        .shadowField("missing", "I")
                                        .method("onTick", "()V", INSTANCE, readShadow("bench/mixins/ShadowUseMixin"),
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source()),
                        "injectAt/MixinMerge.java:225,235（MERGE_SHADOW_MEMBER_ABSENT）",
                        UpstreamFacts.transform("MixinPreProcessorStandard.java", 629)),

                new ConformanceCase("H05", "H Overwrite/Shadow", "两个 Mixin 打同一 HEAD：priority 500 vs 1500 的注入次序",
                        "@Mixin(priority = 1500) / @Mixin(priority = 500)，各一条 @Inject(at = @At(\"HEAD\"))",
                        Upstream.applied(2, "priority 决定 Mixin 的应用次序（本行只验敏感性，不替上游断定字节码次序）"),
                        () -> Fixture.of(Hosts.with(Hosts.target("tick()V", TransformFixtures.EMPTY_VOID)),
                                Watch.of("tick()V", List.of(
                                        new Watch.Handler("onHigh", "()V"),
                                        new Watch.Handler("onLow", "()V"))),
                                MixinBytes.Mixin.of("bench.mixins.HighPriorityMixin").targets(Hosts.TARGET)
                                        .priority(1500)
                                        .method("onHigh", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source(),
                                MixinBytes.Mixin.of("bench.mixins.LowPriorityMixin").targets(Hosts.TARGET)
                                        .priority(500)
                                        .method("onLow", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source()),
                        "InjectionEngine.java:741-751（按 kind/target/handler 排序，priority 未参与）+ 811-816（byMixin 是 TreeMap，按 Mixin 类名排序）",
                        UpstreamFacts.api("Mixin.java", 96)),

                new ConformanceCase("H06", "H Overwrite/Shadow", "同一对 Mixin，priority 取值对调（500/1500）",
                        "@Mixin(priority = 500) / @Mixin(priority = 1500)，各一条 @Inject(at = @At(\"HEAD\"))",
                        Upstream.applied(2, "次序应与 H05 相反：priority 决定 Mixin 的应用次序"),
                        () -> Fixture.of(Hosts.with(Hosts.target("tick()V", TransformFixtures.EMPTY_VOID)),
                                Watch.of("tick()V", List.of(
                                        new Watch.Handler("onHigh", "()V"),
                                        new Watch.Handler("onLow", "()V"))),
                                MixinBytes.Mixin.of("bench.mixins.HighPriorityMixin").targets(Hosts.TARGET)
                                        .priority(500)
                                        .method("onHigh", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source(),
                                MixinBytes.Mixin.of("bench.mixins.LowPriorityMixin").targets(Hosts.TARGET)
                                        .priority(1500)
                                        .method("onLow", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source()),
                        "InjectionEngine.java:741-751（排序键里没有 priority）+ 811-816（byMixin 是 TreeMap）",
                        UpstreamFacts.api("Mixin.java", 86)),

                new ConformanceCase("H07", "H Overwrite/Shadow",
                        "同一目标方法既有 @Overwrite 又有 @Inject(at = HEAD)：应用次序决定回调整块还在不在",
                        "@Overwrite 方法体 tick()V（体里调 Sink.num） + @Inject(method = \"tick()V\", at = @At(\"HEAD\"))"
                                + " 处理器 onHead()V；宿主原方法体调 Sink.step",
                        Upstream.appliedInOrder(2, "onHead,num",
                                "0.8.5：合并先于注入——`MixinApplicatorStandard:384` 在 MAIN 轮里 applyMethods 完成"
                                        + "（含 @Overwrite 的方法体替换），`:396-400` 到 INJECT 轮才 applyInjections，"
                                        + "所以 HEAD 回调落在替换后的方法体上（onHead 在 num 之前）；次序反过来则 onHead 会被"
                                        + "替换体整个冲掉，只剩 num 一条"),
                        () -> Fixture.of(Hosts.with(Hosts.target("tick()V", Hosts.ONE_CALL)),
                                Watch.of("tick()V", List.of(
                                        new Watch.Handler("onHead", "()V"),
                                        new Watch.Handler("num", "()I"))),
                                MixinBytes.Mixin.of("bench.mixins.OverwriteThenInjectMixin").targets(Hosts.TARGET)
                                        .method("onHead", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .method("tick", "()V", STATIC, Hosts.NUM_CALL,
                                                MixinBytes.Ann.overwrite())
                                        .source()),
                        "InjectionEngine.java:724-731（passRank：@Overwrite=0、其余=1）+ 777-782（两段排序）",
                        UpstreamFacts.v085("MixinApplicatorStandard.java", 400)),

                new ConformanceCase("H08", "H Overwrite/Shadow", "@Shadow 方法在宿主里不存在（处理器没引用它）",
                        "@Shadow private void missing()V;",
                        Upstream.fails("@Shadow method missing was not located in the target class"),
                        () -> Fixture.of(Hosts.with(Hosts.target("tick()V", TransformFixtures.EMPTY_VOID)),
                                Watch.of("tick()V", "onTick", "()V"),
                                MixinBytes.Mixin.of("bench.mixins.ShadowMethodLooseMixin").targets(Hosts.TARGET)
                                        .method("missing", "()V", Opcodes.ACC_PRIVATE, null, MixinBytes.Ann.shadow())
                                        .method("onTick", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source()),
                        "injectAt/MixinMerge.java:211-221（declaredShadows 取整条继承链上声明的全部 @Shadow，方法族与字段族同一判据）",
                        UpstreamFacts.transform("MixinPreProcessorStandard.java", 442)),

                new ConformanceCase("H09", "H Overwrite/Shadow",
                        "往别的 mixin 合并过的方法里注入：上游要求优先级严格大于合并者，否则抛",
                        "@Mixin(priority = 1000) 的 @Overwrite tick()V + @Mixin(priority = 500) 的 @Inject(at = HEAD) 打同一个 tick()V",
                        Upstream.fails("code/Injector.java:301-306 + InjectionPoint.java:341-343（checkPriority: targetPriority < mixinPriority）："
                                + "500 不大于 1000 → InvalidInjectionException「cannot inject into … merged by … with priority …」"),
                        () -> Fixture.of(Hosts.with(Hosts.target("tick()V", Hosts.ONE_CALL)),
                                Watch.of("tick()V", List.of(
                                        new Watch.Handler("onHead", "()V"),
                                        new Watch.Handler("num", "()I"))),
                                MixinBytes.Mixin.of("bench.mixins.MergeOwnerMixin").targets(Hosts.TARGET)
                                        .priority(1000)
                                        .method("tick", "()V", STATIC, Hosts.NUM_CALL, MixinBytes.Ann.overwrite())
                                        .source(),
                                MixinBytes.Mixin.of("bench.mixins.LowPriorityInjectorMixin").targets(Hosts.TARGET)
                                        .priority(500)
                                        .method("onHead", "()V", STATIC, null,
                                                MixinBytes.Ann.inject().methods("tick()V")
                                                        .at(MixinBytes.AtSpec.of("HEAD")))
                                        .source()),
                        "inject 全包零 priority 判据（唯一命中是 InjectionEngine.java:865 的注释）；合并与注入之间没有门槛检查",
                        UpstreamFacts.v085("injection/code/Injector.java", 306)),

                // ---------- I：LocalCapture ----------
                localCaptureCase("I01", "I LocalCapture", "LOCAL_CAPTURE 成功：处理器捕获到的就是形参",
                        "@Inject(method = \"tick(I)V\", at = @At(\"HEAD\"), locals = CAPTURE_FAILHARD) 处理器 (I, CallbackInfo)V",
                        Upstream.applied(1, "捕获表与目标方法形参逐位相等，硬捕获成功"),
                        Hosts.targetWithLocals("tick(I)V", List.of(new Hosts.Local("x", "I", 0)),
                                TransformFixtures.EMPTY_VOID),
                        "tick(I)V", "onTick",
                        "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                        "InjectParser.java:36（locals 进元素白名单）+ InjectionEngine.java:721（locals 进计划）；捕获面照旧只认目标形参",
                        UpstreamFacts.inj("Inject.java", 209)),

                localCaptureCase("I02", "I LocalCapture", "LOCAL_CAPTURE 失败：处理器多要一个不存在于形参的局部变量",
                        "@Inject(method = \"tick(I)V\", at = @At(\"HEAD\"), locals = CAPTURE_FAILHARD) 处理器 (I, I, CallbackInfo)V",
                        Upstream.fails("Critical injection failure: LVT 与捕获表对不上"),
                        Hosts.target("tick(I)V", TransformFixtures.EMPTY_VOID),
                        "tick(I)V", "onTick",
                        "(IILorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V",
                        "InjectParser.java:41-44（elements 白名单不含 locals）+ InjectTransform.java:302-307（INJECT_HANDLER_PARAMETERS_MISMATCH）",
                        UpstreamFacts.callback("CallbackInjector.java", 494)));
    }

    private static InjectionEngine.MixinSource staticMixin(
            String mixinClass, String targetClass, String handler, String descriptor, MixinBytes.Ann annotation) {
        return MixinBytes.Mixin.of(mixinClass).targets(targetClass)
                .method(handler, descriptor, STATIC, null, annotation)
                .source();
    }

    private static TransformFixtures.Body readShadow(String mixinInternal) {
        return visitor -> {
            visitor.visitVarInsn(Opcodes.ALOAD, 0);
            visitor.visitFieldInsn(Opcodes.GETFIELD, mixinInternal, "missing", "I");
            visitor.visitInsn(Opcodes.POP);
            visitor.visitInsn(Opcodes.RETURN);
        };
    }

    private static ConformanceCase injectCase(String id, String family, String shape, String annotation,
            Upstream upstream, byte[] target, InjectionEngine.MixinSource mixin, String targetMember,
            String handler, String handlerDescriptor, String ourSite, String evidence) {
        return new ConformanceCase(id, family, shape, annotation, upstream,
                () -> Fixture.of(Hosts.with(target), Watch.of(targetMember, handler, handlerDescriptor), mixin),
                ourSite, evidence);
    }

    private static ConformanceCase redirectCase(String id, String family, String shape, String annotation,
            Upstream upstream, byte[] target, String targetMember, String handler, String handlerDescriptor,
            String atTarget, String ourSite, String evidence) {
        MixinBytes.AtSpec spec;
        String at;
        if (shape.contains("NEW")) {
            spec = MixinBytes.AtSpec.of("NEW").target("Lbench/Widget;");
            at = "@At(value = \"NEW\", target = \"Lbench/Widget;\")";
        } else if (shape.contains("字段读")) {
            spec = MixinBytes.AtSpec.of("FIELD").target("Lbench/Target;value:I");
            at = "@At(value = \"FIELD\", target = \"Lbench/Target;value:I\")";
        } else if (shape.contains("字段写")) {
            spec = MixinBytes.AtSpec.of("FIELD").target("Lbench/Target;value:I").opcode(179);
            at = "@At(value = \"FIELD\", target = \"Lbench/Target;value:I\", opcode = 179)";
        } else {
            spec = MixinBytes.AtSpec.to(atTarget);
            at = "@At(value = \"INVOKE\", target = \"" + atTarget + "\")";
        }
        MixinBytes.Ann annotationValue = MixinBytes.Ann.redirect().methods(targetMember);
        annotationValue.at(spec);
        InjectionEngine.MixinSource mixin = MixinBytes.Mixin.of("bench.mixins." + id + "Mixin")
                .targets(Hosts.TARGET)
                .method(handler, handlerDescriptor, STATIC, null, annotationValue)
                .source();
        return new ConformanceCase(id, family, shape, annotation + " [" + at + "]", upstream,
                () -> Fixture.of(Hosts.with(target), Watch.of(targetMember, handler, handlerDescriptor), mixin),
                ourSite, evidence);
    }

    private static ConformanceCase modifyArgCase(String id, String family, String shape, String annotation,
            Upstream upstream, byte[] target, String targetMember, String handler, String handlerDescriptor,
            String atTarget, Integer index, String ourSite, String evidence) {
        MixinBytes.Ann value = MixinBytes.Ann.modifyArg().methods(targetMember);
        value.at(atTarget == null ? MixinBytes.AtSpec.of("HEAD") : MixinBytes.AtSpec.to(atTarget));
        if (index != null) {
            value.index(index);
        }
        InjectionEngine.MixinSource mixin = MixinBytes.Mixin.of("bench.mixins." + id + "Mixin")
                .targets(Hosts.TARGET)
                .method(handler, handlerDescriptor, STATIC, null, value)
                .source();
        return new ConformanceCase(id, family, shape, annotation, upstream,
                () -> Fixture.of(Hosts.with(target), Watch.of(targetMember, handler, handlerDescriptor), mixin),
                ourSite, evidence);
    }

    private static ConformanceCase modifyArgsCase(String id, String family, String shape, String annotation,
            Upstream upstream, byte[] target, String targetMember, String handler, String handlerDescriptor,
            String atTarget, String ourSite, String evidence) {
        MixinBytes.Ann value = MixinBytes.Ann.modifyArgs().methods(targetMember)
                .at(MixinBytes.AtSpec.to(atTarget));
        InjectionEngine.MixinSource mixin = MixinBytes.Mixin.of("bench.mixins." + id + "Mixin")
                .targets(Hosts.TARGET)
                .method(handler, handlerDescriptor, STATIC, null, value)
                .source();
        return new ConformanceCase(id, family, shape, annotation, upstream,
                () -> Fixture.of(Hosts.with(target), Watch.of(targetMember, handler, handlerDescriptor), mixin),
                ourSite, evidence);
    }

    private static ConformanceCase modifyVariableCase(String id, String family, String shape, String annotation,
            Upstream upstream, byte[] target, String targetMember, String handler, String handlerDescriptor,
            Integer index, Integer ordinal, Boolean argsOnly, String ourSite, String evidence) {
        MixinBytes.Ann value = MixinBytes.Ann.modifyVariable().methods(targetMember)
                .at(MixinBytes.AtSpec.of(targetMember.equals("tick(I)V") ? "HEAD" : "STORE"));
        if (index != null) {
            value.index(index);
        }
        if (ordinal != null) {
            value.ordinal(ordinal);
        }
        if (argsOnly != null) {
            value.argsOnly(argsOnly);
        }
        InjectionEngine.MixinSource mixin = MixinBytes.Mixin.of("bench.mixins." + id + "Mixin")
                .targets(Hosts.TARGET)
                .method(handler, handlerDescriptor, STATIC, null, value)
                .source();
        return new ConformanceCase(id, family, shape, annotation, upstream,
                () -> Fixture.of(Hosts.with(target), Watch.of(targetMember, handler, handlerDescriptor), mixin),
                ourSite, evidence);
    }

    private static ConformanceCase overwriteCase(String id, String family, String shape, String annotation,
            Upstream upstream, byte[] target, String targetMember, String handler, String descriptor,
            String ourSite, String evidence) {
        InjectionEngine.MixinSource mixin = MixinBytes.Mixin.of("bench.mixins." + id + "Mixin")
                .targets(Hosts.TARGET)
                .method(handler, descriptor, Opcodes.ACC_PUBLIC, null, MixinBytes.Ann.overwrite())
                .source();
        return new ConformanceCase(id, family, shape, annotation, upstream,
                () -> Fixture.of(Hosts.with(target), Watch.of(targetMember, handler, descriptor), mixin),
                ourSite, evidence);
    }

    private static ConformanceCase localCaptureCase(String id, String family, String shape, String annotation,
            Upstream upstream, byte[] target, String targetMember, String handler, String handlerDescriptor,
            String ourSite, String evidence) {
        MixinBytes.Ann inject = MixinBytes.Ann.inject().methods(targetMember)
                .at(MixinBytes.AtSpec.of("HEAD"))
                .locals("CAPTURE_FAILHARD");
        InjectionEngine.MixinSource mixin = MixinBytes.Mixin.of("bench.mixins." + id + "Mixin")
                .targets(Hosts.TARGET)
                .method(handler, handlerDescriptor, STATIC, null, inject)
                .source();
        return new ConformanceCase(id, family, shape, annotation, upstream,
                () -> Fixture.of(Hosts.with(target), Watch.of(targetMember, handler, handlerDescriptor), mixin),
                ourSite, evidence);
    }

    /** 只用于把 {@link Delta} 三档名字写进编译期检查：类别标签只有这三个。 */
    static {
        if (Delta.values().length != 3) {
            throw new IllegalStateException("Delta 只允许 缺/偏/对齐 三档");
        }
    }
}
