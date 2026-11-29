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
    void injectSelectorWithoutDescriptorIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick").at("HEAD")));

        assertEquals(List.of(InjectionRejectionCode.SELECTOR_WITHOUT_DESCRIPTOR), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("缺少方法描述符"), rejections(result).get(0).reason());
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
    void injectKnownButUnsupportedAtKindIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("FIELD")));

        assertEquals(List.of(InjectionRejectionCode.AT_KIND_UNSUPPORTED), codes(result));
    }

    @Test
    void injectUnknownAtLiteralIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("JUMP")));

        assertEquals(List.of(InjectionRejectionCode.AT_KIND_UNKNOWN), codes(result));
    }

    @Test
    void injectAtShiftIsRejectedInsteadOfIgnored() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").atWithShift("HEAD", "AFTER")));

        assertEquals(List.of(InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED), codes(result));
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

        assertEquals(List.of(InjectionRejectionCode.ELEMENT_UNSUPPORTED), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("index"), rejections(result).get(0).reason());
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

        assertEquals(List.of(InjectionRejectionCode.ELEMENT_UNSUPPORTED), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("index"), rejections(result).get(0).reason());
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
    void sliceEndpointWithUnknownKindIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements
                        .selectors("tick()V")
                        .at("INVOKE", INVOKE_TICK)
                        .slice("JUMP", null, "TAIL", null)));

        assertEquals(List.of(InjectionRejectionCode.AT_KIND_UNKNOWN), codes(result));
    }

    @Test
    void unmappedMethodAnnotationIsRejected() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onConstant", "(I)I",
                        "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
                        elements -> elements.selectors("tick()V").at("INVOKE", INVOKE_TICK)));

        assertEquals(List.of(InjectionRejectionCode.UNMAPPED_ANNOTATION), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("ModifyConstant"), rejections(result).get(0).reason());
    }

    @Test
    void oneRejectedHandlerDiscardsEveryPlanOfTheClass() {
        InjectionPlanResult result = parse(tickMixin()
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD"))
                .handler("onBroken", "()V", MixinFixture.INJECT, elements -> elements.selectors("tick").at("HEAD")));

        assertInstanceOf(InjectionPlanResult.Rejected.class, result);
        assertEquals(List.of(InjectionRejectionCode.SELECTOR_WITHOUT_DESCRIPTOR), codes(result));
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
