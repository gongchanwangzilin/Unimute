package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 注入计划骨架的单元用例：每类注解各一条正例与一条反例，外加目标缺失、注入点不支持、未映射注解
 * 与"整类要么全成要么拒绝"四条跨类型行为。用例只断言计划字段与拒绝码，不涉及字节码变换。
 */
class InjectionPlanParserTest {

    private static final String HOST = "net.minecraft.client.MinecraftClient";
    private static final String INVOKE_TICK = "Lnet/minecraft/client/MinecraftClient;tick()V";

    private static final TargetMethodInventory INVENTORY =
            TargetMethodInventory.of(Map.of(HOST, Set.of("tick()V", "getMouseX()D")));

    private static InjectionPlanResult parse(MixinFixture fixture) {
        return new InjectionPlanParser().parse(fixture.build(), INVENTORY);
    }

    private static List<InjectionPlan> plans(InjectionPlanResult result) {
        return assertInstanceOf(InjectionPlanResult.Accepted.class, result).plans();
    }

    private static List<InjectionRejection> rejections(InjectionPlanResult result) {
        return assertInstanceOf(InjectionPlanResult.Rejected.class, result).rejections();
    }

    private static List<InjectionRejectionCode> codes(InjectionPlanResult result) {
        return rejections(result).stream().map(InjectionRejection::code).toList();
    }

    private static MixinFixture tickMixin() {
        return MixinFixture.of("com.example.mixin.TickMixin").targets(HOST);
    }

    @Test
    void injectHeadProducesPlanWithTargetMethodDescriptorAndAt() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD"))))
                .get(0);

        assertEquals(HOST, plan.targetClass());
        assertEquals("tick", plan.targetMethod());
        assertEquals("()V", plan.targetDescriptor());
        assertEquals(InjectionKind.INJECT, plan.kind());
        assertEquals("onTick()V", plan.handler());
        assertEquals("HEAD", plan.at().orElseThrow().describe());
        assertEquals("com.example.mixin.TickMixin", plan.sourceRef().mixinClass());
        assertEquals("@Inject", plan.sourceRef().annotation());
    }

    @Test
    void injectBareNameSelectorExpandsToEveryOverload() {
        TargetMethodInventory overloads = TargetMethodInventory.of(Map.of(HOST, Set.of("tick()V", "tick(I)V")));
        InjectionPlanResult result = new InjectionPlanParser().parse(
                tickMixin()
                        .handler("onTick", "()V", MixinFixture.INJECT,
                                elements -> elements.selectors("tick").at("HEAD"))
                        .build(),
                overloads);

        List<InjectionPlan> plans = plans(result);
        assertEquals(List.of("()V", "(I)V"), plans.stream().map(InjectionPlan::targetDescriptor).toList(),
                "上游对不带描述符的选择器按名字匹配全部重载（MemberInfo.parse + Configure.SELECT_MEMBER），"
                        + "只挑一个就是替模组少注入");
        assertEquals(List.of("tick", "tick"), plans.stream().map(InjectionPlan::selector).toList(),
                "计划里的 selector 保留制品原文，落点写展开出来的重载");
        assertEquals(2, plans.size(), "展开条数必须等于重载数");
    }

    @Test
    void bareNameWithNoOverloadIsAModFault() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("myTick").at("HEAD")));

        assertEquals(List.of(InjectionRejectionCode.TARGET_METHOD_ABSENT), codes(result),
                "类在成员表里、全表都没有这个名字：归模组（成员真的不存在），不是我们的缺口——"
                        + "我们的类表看不全时走的是 TARGET_CLASS_ABSENT 那一档");
        assertTrue(rejections(result).get(0).reason().contains("2 条方法"),
                "拒绝理由要写出我们查过多少条方法，读的人才复核得了：" + rejections(result).get(0).reason());
    }

    @Test
    void injectTargetMethodAbsentIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("unticked()V").at("HEAD")));

        assertEquals(List.of(InjectionRejectionCode.TARGET_METHOD_ABSENT), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("unticked()V"), rejections(result).get(0).reason());
    }

    @Test
    void injectTargetClassAbsentIsRejected() {
        InjectionPlanResult result = new InjectionPlanParser().parse(
                MixinFixture.of("com.example.mixin.TickMixin")
                        .targets("net.minecraft.client.Missing")
                        .handler("onTick", "()V", MixinFixture.INJECT,
                                elements -> elements.selectors("tick()V").at("HEAD"))
                        .build(),
                INVENTORY);

        assertEquals(List.of(InjectionRejectionCode.TARGET_CLASS_ABSENT), codes(result));
    }

    @Test
    void atKindUnsupportedByThisAnnotationIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.REDIRECT,
                        elements -> elements.selectors("tick()V").at("TAIL")));

        assertEquals(List.of(InjectionRejectionCode.AT_KIND_UNSUPPORTED), codes(result),
                "TAIL 是内置注入点，@Redirect 只承担 INVOKE/FIELD/NEW：种类已知、这个注解不支持，"
                        + "不能判成未知种类，也不能收下");
    }

    @Test
    void injectUnknownAtLiteralIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("NOPE")));

        assertEquals(List.of(InjectionRejectionCode.AT_KIND_UNKNOWN), codes(result));
    }

    @Test
    void injectJumpProducesJumpPlan() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("JUMP"))))
                .get(0);

        assertEquals(AtKind.JUMP, plan.at().orElseThrow().kind(),
                "JUMP 是内置注入点（上游 JumpInsnPoint），计划里必须原样带着它：判成未知种类等于把能力丢掉");
    }

    @Test
    void injectAtShiftIsReadIntoTheInjectionPoint() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT,
                        elements -> elements.selectors("tick()V").atWithShift("HEAD", "AFTER"))))
                .get(0);

        assertEquals(AtShift.AFTER, plan.at().orElseThrow().shift().orElseThrow(),
                "shift=AFTER 必须被读进注入点：读丢了会把注入打在调用之前，模组行为变了而日志里一切正常");
    }

    @Test
    void atShiftOutsideTheVocabularyIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT,
                        elements -> elements.selectors("tick()V").atWithShift("HEAD", "SIDEWAYS")));

        assertEquals(List.of(InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED), codes(result),
                "词表外的 shift 值读不懂就必须拒，不许当成没写");
    }

    @Test
    void redirectInvokeProducesPlanWithAtTarget() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.REDIRECT,
                        elements -> elements.selectors("tick()V").at("INVOKE", INVOKE_TICK))))
                .get(0);

        assertEquals(InjectionKind.REDIRECT, plan.kind());
        assertEquals(AtKind.INVOKE, plan.at().orElseThrow().kind());
        assertEquals(INVOKE_TICK, plan.at().orElseThrow().target().orElseThrow());
    }

    @Test
    void redirectInvokeWithoutTargetIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.REDIRECT, elements -> elements.selectors("tick()V").at("INVOKE")));

        assertEquals(List.of(InjectionRejectionCode.AT_TARGET_MISSING), codes(result));
    }

    @Test
    void overwriteUsesHandlerMethodAsTarget() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("tick", "()V", MixinFixture.OVERWRITE, elements -> {})))
                .get(0);

        assertEquals(InjectionKind.OVERWRITE, plan.kind());
        assertEquals("tick", plan.targetMethod());
        assertEquals("()V", plan.targetDescriptor());
        assertEquals("tick()V", plan.handler());
        assertTrue(plan.at().isEmpty(), "OVERWRITE 没有注入点，at 必须为空");
    }

    @Test
    void overwriteTargetMethodAbsentIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("unticked", "()V", MixinFixture.OVERWRITE, elements -> {}));

        assertEquals(List.of(InjectionRejectionCode.TARGET_METHOD_ABSENT), codes(result));
    }

    @Test
    void modifyArgInvokeKeepsAtOrdinal() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "(F)F", MixinFixture.MODIFY_ARG,
                        elements -> elements.selectors("tick()V").at("INVOKE", INVOKE_TICK, 1))))
                .get(0);

        assertEquals(InjectionKind.MODIFY_ARG, plan.kind());
        assertEquals(AtKind.INVOKE, plan.at().orElseThrow().kind());
        assertEquals(OptionalInt.of(1), plan.at().orElseThrow().ordinal());
    }

    @Test
    void modifyArgIndexElementIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "(F)F", MixinFixture.MODIFY_ARG,
                        elements -> elements.selectors("tick()V").at("INVOKE", INVOKE_TICK).number("index", 0)));

        InjectionPlanResult.Accepted accepted = assertInstanceOf(InjectionPlanResult.Accepted.class, result);
        assertEquals(
                List.of(InjectionRejectionCode.ELEMENT_UNSUPPORTED),
                accepted.rejections().stream().map(InjectionRejection::code).toList(),
                "元素 index 是上游合法写法、我们还没实现：按缺口记进台账，不动整件制品的判决");
        assertTrue(
                accepted.rejections().get(0).reason().contains("index"),
                accepted.rejections().get(0).reason());
    }

    @Test
    void modifyVariableStoreProducesPlan() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "(F)F", MixinFixture.MODIFY_VARIABLE,
                        elements -> elements.selectors("tick()V").at("STORE"))))
                .get(0);

        assertEquals(InjectionKind.MODIFY_VARIABLE, plan.kind());
        assertEquals(AtKind.STORE, plan.at().orElseThrow().kind());
    }

    @Test
    void modifyVariableIndexSelectorIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "(F)F", MixinFixture.MODIFY_VARIABLE,
                        elements -> elements.selectors("tick()V").at("HEAD").number("index", 3)));

        InjectionPlanResult.Accepted accepted = assertInstanceOf(InjectionPlanResult.Accepted.class, result);
        assertEquals(
                List.of(InjectionRejectionCode.ELEMENT_UNSUPPORTED),
                accepted.rejections().stream().map(InjectionRejection::code).toList(),
                "元素 index 是上游合法写法、我们还没实现：按缺口记进台账，不动整件制品的判决");
        assertTrue(
                accepted.rejections().get(0).reason().contains("index"),
                accepted.rejections().get(0).reason());
    }

    @Test
    void accessorGetterProducesFieldPlan() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("getMouseX", "()D", MixinFixture.ACCESSOR, elements -> elements.value("mouseX"))))
                .get(0);

        assertEquals(InjectionKind.ACCESSOR, plan.kind());
        assertEquals("mouseX", plan.targetMethod());
        assertEquals("D", plan.targetDescriptor());
        assertTrue(plan.at().isEmpty(), "ACCESSOR 没有注入点，at 必须为空");
    }

    @Test
    void accessorHandlerShapeThatIsNeitherGetterNorSetterIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("toggle", "()V", MixinFixture.ACCESSOR, elements -> elements.value("flag")));

        assertEquals(List.of(InjectionRejectionCode.ACCESSOR_SHAPE_UNSUPPORTED), codes(result));
    }

    /**
     * 不写 {@code value} 时按方法名前缀推定目标名——这是上游语义，不是容忍。
     *
     * <p>此前这里断言的是「不写 value 就必须报 {@code ACCESSOR_FIELD_MISSING}」。那条规格是按旧骨架
     * （解析器只认显式 value）写的，与上游 {@code AccessorInfo.locate} 的实际行为冲突：上游在
     * {@code AccessorName} 里按前缀表（{@code get|is|set}）从方法名推出目标成员，
     * {@code getMouseX} → {@code mouseX}。照旧骨架判，真实制品里 729 条 {@code @Accessor} 全部被拒，
     * 而它们在 Fabric 上都能跑——所以改的是规格，不是断言强度：下面两条分别钉住「推得出」与「推不出」。
     */
    @Test
    void accessorWithoutExplicitFieldNameIsDerivedFromTheMethodPrefix() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("getMouseX", "()D", MixinFixture.ACCESSOR, elements -> {})))
                .get(0);

        assertEquals(InjectionKind.ACCESSOR, plan.kind());
        assertEquals("mouseX", plan.targetMethod(), "getMouseX 的上游推定结果是 mouseX");
        assertEquals("D", plan.targetDescriptor(), "字段描述符取 getter 的返回类型");
    }

    /** 推不出来时仍然拒绝：前缀之后不是大写字母，我们不去猜一个自己编出来的字段名。 */
    @Test
    void accessorWithoutExplicitFieldNameAndWithoutAUsablePrefixIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("mouseX", "()D", MixinFixture.ACCESSOR, elements -> {}));

        assertEquals(List.of(InjectionRejectionCode.ACCESSOR_FIELD_MISSING), codes(result));
    }

    @Test
    void mixinWithoutTargetsIsRejected() {
        InjectionPlanResult result = parse(MixinFixture.of("com.example.mixin.TickMixin")
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD")));

        assertEquals(List.of(InjectionRejectionCode.MIXIN_TARGETS_MISSING), codes(result));
    }

    @Test
    void classWithoutMixinAnnotationIsRejected() {
        InjectionPlanResult result = parse(MixinFixture.of("com.example.mixin.TickMixin")
                .withoutMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD")));

        assertTrue(codes(result).contains(InjectionRejectionCode.MIXIN_ANNOTATION_MISSING), codes(result).toString());
    }

    @Test
    void injectWithoutAtDefaultsToHead() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V"))))
                .get(0);

        assertEquals("HEAD", plan.at().orElseThrow().describe(),
                "@Inject 缺省 at 时按 Mixin 语义取 HEAD，不是拒绝也不是别的注入点");
    }

    @Test
    void injectRemapElementIsInert() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT,
                        elements -> elements.selectors("tick()V").at("HEAD").number("remap", 0))))
                .get(0);

        assertEquals("HEAD", plan.at().orElseThrow().describe(),
                "remap 只影响 refmap 重映射，宿主名按字面量解析时对计划无意义");
    }

    @Test
    void declarationAnnotationIsNotTreatedAsInjection() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("shadowed", "()I", MixinFixture.SHADOW, elements -> {})
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD"))))
                .get(0);

        assertEquals("onTick()V", plan.handler(), "@Shadow 是声明不是注入，不能让它把整类拦下");
    }

    @Test
    void injectSliceIsCarriedIntoThePlan() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements
                        .selectors("tick()V")
                        .at("INVOKE", INVOKE_TICK)
                        .slice("HEAD", null, "INVOKE", INVOKE_TICK))))
                .get(0);

        String slice = plan.slice().orElseThrow().describe();
        assertTrue(slice.contains("HEAD"), slice);
        assertTrue(slice.contains("INVOKE"), slice);
        assertTrue(slice.contains("tick()V"), slice);
    }

    @Test
    void injectWithoutSliceCarriesNoWindow() {
        InjectionPlan plan = plans(parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD"))))
                .get(0);

        assertTrue(plan.slice().isEmpty(), "没写 slice 就没有区间，不能凭空造一个");
    }

    @Test
    void sliceEndpointWithUnsupportedKindIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements
                        .selectors("tick()V")
                        .at("INVOKE", INVOKE_TICK)
                        .slice("JUMP", null, "TAIL", null)));

        InjectionPlanResult.Accepted accepted = assertInstanceOf(InjectionPlanResult.Accepted.class, result,
                "JUMP 是已知的注入点种类（只是不适用于切片端点）：判成未知种类会把「我们的端点没实现」"
                        + "写成「模组写了不存在的种类」");
        assertEquals(
                List.of(InjectionRejectionCode.MIXIN_SLICE_FORM_UNIMPLEMENTED),
                accepted.rejections().stream().map(InjectionRejection::code).toList(),
                "端点种类合法、我们没把 JUMP 做成区间边界：这一档是我方债，记缺口而不是整件拒绝");
        assertTrue(
                dev.unimute.failure.CapabilityGapCodes.isCapabilityGap(
                        accepted.rejections().get(0).code().name()),
                "MIXIN_SLICE_FORM_UNIMPLEMENTED 必须登记为能力缺口，否则它会掉进加载器缺陷桶");
    }

    @Test
    void unmappedMethodAnnotationIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onWrapped", "(I)I",
                        "Lorg/spongepowered/asm/mixin/injection/WrapOperation;",
                        elements -> elements.selectors("tick()V").at("INVOKE", INVOKE_TICK)));

        assertEquals(List.of(InjectionRejectionCode.UNMAPPED_ANNOTATION), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("WrapOperation"), rejections(result).get(0).reason());
    }

    @Test
    void modifyConstantWithNonConstantAtKindIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onConstant", "(I)I",
                        "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
                        elements -> elements.selectors("tick()V").at("INVOKE", INVOKE_TICK)));

        assertTrue(codes(result).contains(InjectionRejectionCode.AT_KIND_UNSUPPORTED),
                "@ModifyConstant 已映射，它的注入点只有 CONSTANT；写 INVOKE 必须带码拒绝，不许收下当没看见："
                        + codes(result));
    }

    @Test
    void oneRejectedHandlerDoesNotDiscardTheOthers() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD"))
                .handler("onBroken", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("FIELD")));

        InjectionPlanResult.Accepted accepted = assertInstanceOf(InjectionPlanResult.Accepted.class, result);
        assertEquals(1, accepted.plans().size(),
                "另一条合法计划照常成立：整类连坐会把同一次加载里十几条本来能落地的注入一起丢掉");
        assertEquals(List.of(InjectionRejectionCode.AT_TARGET_MISSING),
                accepted.rejections().stream().map(InjectionRejection::code).toList(),
                "坏掉的那条仍然逐条进台账（FIELD 缺 target），不是被忽略");
    }

    @Test
    void plansAreSortedByTargetClassRegardlessOfDeclarationOrder() {
        TargetMethodInventory both = TargetMethodInventory.of(Map.of(
                HOST, Set.of("tick()V"),
                "net.minecraft.client.Mouse", Set.of("tick()V")));
        List<InjectionPlan> sorted = assertInstanceOf(
                        InjectionPlanResult.Accepted.class,
                        new InjectionPlanParser().parse(
                                MixinFixture.of("com.example.mixin.TwoTargetMixin")
                                        .targets("net.minecraft.client.Mouse", HOST)
                                        .handler("onTick", "()V", MixinFixture.INJECT,
                                                elements -> elements.selectors("tick()V").at("HEAD"))
                                        .build(),
                                both))
                .plans();

        assertEquals(
                List.of("net.minecraft.client.MinecraftClient", "net.minecraft.client.Mouse"),
                sorted.stream().map(InjectionPlan::targetClass).toList(),
                "计划按 targetClass 升序，与 @Mixin 声明顺序无关");
    }
}
