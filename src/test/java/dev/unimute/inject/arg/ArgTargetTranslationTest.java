package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.TargetNameTranslation;
import org.junit.jupiter.api.Test;

/**
 * {@code @Mixin(targets=...)} 的类名进字节查找前要换到宿主命名空间，而**两种失败不许落同一个码**：
 *
 * <ul>
 *   <li>{@code NotInVersion}——那个命名空间的索引是完整的，确实没有这个类：归模组缺陷；</li>
 *   <li>{@code NotIndexed}——我们没覆盖这个命名空间：归我方债（{@code TARGET_NOT_INDEXED}）。</li>
 * </ul>
 *
 * <p>两条用例缺一不可。只留「不存在」那一条，把 {@code NotIndexed} 也折进拒绝码就没人发现；
 * 只留「未覆盖」那一条，反过来把模组写错的名字记成我们的账同样没人发现。合成一个码，就是拿不完整的视野
 * 去判模组有罪——这是本项目最贵的一类错。
 */
class ArgTargetTranslationTest {

    private static final String HOST = "com.example.host.RenderBridge";
    private static final String SINK = "com/example/host/Sink";

    private static byte[] mixin() {
        return ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                        .selectors("call()I")
                        .at("INVOKE", "Lcom/example/host/Sink;mix(I)I", 0))
                .build();
    }

    @Test
    void translatedTargetIsUsedInsteadOfTheNameTheModWrote() {
        ArgParseResult result = new ArgInjectionParser().parse(
                mixin(), null, requested -> new TargetNameTranslation.Outcome.Translated("com/example/host/Translated"));

        ArgPlan plan = assertInstanceOf(ArgParseResult.Accepted.class, result).plans().get(0);
        assertEquals("com/example/host/Translated", plan.targetClass(),
                "计划里的目标类必须是宿主命名空间里的那个名字，否则后面的字节查找一定落空");
    }

    @Test
    void atTargetMemberIsAlsoTranslated() {
        // @At(target=...) 指名的是被调用的那个成员：类名与成员名都得翻，否则注入点一处都定位不到。
        TargetNameTranslation translation = new TargetNameTranslation() {
            @Override
            public TargetNameTranslation.Outcome translate(String requestedInternalName) {
                return new TargetNameTranslation.Outcome.Translated(requestedInternalName.equals("com/example/host/Sink")
                        ? "com/example/host/TranslatedSink"
                        : requestedInternalName);
            }

            @Override
            public java.util.Optional<String> translateMemberName(
                    String mixinClassInternal, String translatedClassInternal, String name, String descriptor) {
                return "mix".equals(name) ? java.util.Optional.of("mixRenamed") : java.util.Optional.empty();
            }
        };

        ArgParseResult result = new ArgInjectionParser().parse(mixin(), null, translation);
        ArgPlan plan = assertInstanceOf(ArgParseResult.Accepted.class, result).plans().get(0);
        MemberRef target = plan.at().target().orElseThrow();

        assertEquals("com/example/host/TranslatedSink", target.owner().orElseThrow(),
                "被调用类的类名要翻到宿主命名空间");
        assertEquals("mixRenamed", target.name().orElseThrow(),
                "被调用成员的名字同样要翻——只翻类名等于让它永远匹配制品命名空间里的那串字面量");
    }

    @Test
    void nameThatDoesNotExistInACompleteNamespaceIsAModDefect() {
        ArgParseResult result = new ArgInjectionParser().parse(
                mixin(),
                null,
                requested -> new TargetNameTranslation.Outcome.NotInVersion(requested, "索引完整，共 33446 个类"));

        ArgParseResult.Rejected rejected = assertInstanceOf(ArgParseResult.Rejected.class, result);
        assertEquals(
                ArgRefusalCode.TARGET_CLASS_ABSENT,
                rejected.refusals().get(0).code(),
                "确有证据说明这个类不存在，就是模组写错了名字");
    }

    @Test
    void namespaceWeDoNotCoverIsOurOwnDebtNotTheMods() {
        ArgParseResult result = new ArgInjectionParser().parse(
                mixin(),
                null,
                requested -> new TargetNameTranslation.Outcome.NotIndexed(requested, "只建了 intermediary 命名空间的索引"));

        ArgParseResult.Accepted accepted = assertInstanceOf(
                ArgParseResult.Accepted.class, result,
                "我们没覆盖这个命名空间时不许拒绝整类——那是把我们的视野缺口判成模组的错");
        assertTrue(
                accepted.gaps().stream().anyMatch(gap -> gap.code() == ArgGapCode.TARGET_NOT_INDEXED),
                "必须留一条可见的缺口，码是 TARGET_NOT_INDEXED："
                        + accepted.gaps().stream().map(gap -> gap.code().name()).toList());
    }
}
