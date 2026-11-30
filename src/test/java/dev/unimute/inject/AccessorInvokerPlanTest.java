package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Accessor} / {@code @Invoker} 的解析：目标名怎么来、描述符从哪儿取、哪种形状按上游算非法。
 *
 * <p>每条用例只钉一个上游判据（出处写在用例名或断言旁边），并且都走 {@link InjectionPlanParser}
 * 的默认解析器集合——测试验的那条路就是产品走的那条，不另建镜像入口。
 */
class AccessorInvokerPlanTest {

    private static final String HOST = "bench.Host";
    private static final String MIXIN = "com.example.mixin.AccessorMixin";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";

    private static MixinFixture mixin() {
        return MixinFixture.of(MIXIN).targets(HOST);
    }

    private static InjectionPlanResult parse(MixinFixture fixture) {
        return new InjectionPlanParser()
                .parse(fixture.build(), TargetMethodInventory.of(Map.of(HOST, Set.of("tick()V"))));
    }

    private static List<InjectionPlan> plans(InjectionPlanResult result) {
        assertTrue(result instanceof InjectionPlanResult.Accepted, String.valueOf(result));
        return ((InjectionPlanResult.Accepted) result).plans();
    }

    private static List<InjectionRejectionCode> codes(InjectionPlanResult result) {
        List<InjectionRejection> rejections = result instanceof InjectionPlanResult.Accepted accepted
                ? accepted.rejections()
                : ((InjectionPlanResult.Rejected) result).rejections();
        return rejections.stream().map(InjectionRejection::code).collect(Collectors.toList());
    }

    @Test
    void getterWithoutExplicitNameInflectsTheFieldFromItsPrefix() {
        // 上游 AccessorInfo.AccessorName：getMouseX -> mouseX。
        InjectionPlan plan = plans(parse(mixin()
                .handler("getMouseX", "()D", MixinFixture.ACCESSOR, elements -> {}))).get(0);

        assertEquals(InjectionKind.ACCESSOR, plan.kind());
        assertEquals("mouseX", plan.targetMethod());
        assertEquals("D", plan.targetDescriptor());
        assertEquals("mouseX:D", plan.targetSelector(), "字段选择器写成 name:descriptor，与 HostMembers 的字段键一致");
    }

    @Test
    void setterWithoutExplicitNameInflectsTheFieldFromItsPrefix() {
        InjectionPlan plan = plans(parse(mixin()
                .handler("setVisible", "(Z)V", MixinFixture.ACCESSOR, elements -> {}))).get(0);

        assertEquals("visible", plan.targetMethod());
        assertEquals("Z", plan.targetDescriptor(), "setter 的字段描述符取唯一参数类型");
    }

    @Test
    void singleArgumentWithReturnValueIsRejectedAsUpstreamDoes() {
        // 上游：有返回值即判 getter，getter 必须 0 个参数 -> InvalidAccessorException。
        // 我们不许静默选一个方向，也不许按参数选 setter。
        InjectionPlanResult result =
                parse(mixin().handler("mouseX", "(D)D", MixinFixture.ACCESSOR, elements -> elements.value("mouseX")));

        assertEquals(List.of(InjectionRejectionCode.ACCESSOR_SHAPE_UNSUPPORTED), codes(result));
        assertTrue(result instanceof InjectionPlanResult.Rejected);
    }

    @Test
    void invokerTargetNameAndDescriptorComeFromTheHandlerItself() {
        // 上游 InvokerInfo.initTarget：new MemberInfo(name, null, this.method.desc)。
        InjectionPlan plan = plans(parse(mixin()
                .handler("callConsume", "(I)Ljava/lang/String;", INVOKER, elements -> {}))).get(0);

        assertEquals(InjectionKind.INVOKER, plan.kind());
        assertEquals("consume", plan.targetMethod());
        assertEquals("(I)Ljava/lang/String;", plan.targetDescriptor());
        assertTrue(plan.at().isEmpty(), "生成式成员没有注入点");
    }

    @Test
    void invokerWithoutNameAndWithoutInflectablePrefixIsRejected() {
        InjectionPlanResult result =
                parse(mixin().handler("consume", "(I)Ljava/lang/String;", INVOKER, elements -> {}));

        assertEquals(List.of(InjectionRejectionCode.INVOKER_TARGET_NAME_MISSING), codes(result));
    }

    @Test
    void invokerOnConstructorTargetsTheConstructorWithVoidReturn() {
        // 上游 InvokerInfo.initType：名字是目标类简单名 -> OBJECT_FACTORY；目标描述符把返回类型换成 V。
        InjectionPlan plan = plans(parse(mixin().handler("createHost", "()Lbench/Host;",
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, INVOKER, elements -> {}))).get(0);

        assertEquals(InjectionKind.INVOKER, plan.kind());
        assertEquals("<init>", plan.targetMethod());
        assertEquals("()V", plan.targetDescriptor());
    }
}
