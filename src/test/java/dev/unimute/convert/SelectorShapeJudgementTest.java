package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.CapabilityGapCodes;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 转换期必须能把「成员解析不到」拆成两件事，而不是一律记成「成员不存在」。
 *
 * <p>实测（45 件语料，6 件逐件贴过原文）：「目标真的不存在」一次都没出现过，其余全落在
 * <b>索引缺接口/抽象父类成员视图</b>（{@code access=1025} 的成员声明在接口或抽象父类上、注入落在实现类上，
 * Mixin 合法）与<b>我们的选择器判据认不出形态</b>这两种我方情形里。把这两类并成一个「不存在」，
 * 就是把我们的账记到模组头上。
 *
 * <p>所以判据写在这里：{@link MemberNamespace#unrecognizedShape} 只认「MC 类 + 命名空间成员名 +
 * 不是通配/构造器」，命中就出 {@code mixinSelector.named-without-refmap} 缺口（我方债）；
 * intermediary 形一律不在转换期记账——那是索引的事，转换期无权断言它在不在。
 */
class SelectorShapeJudgementTest {

    private static final String CONFIG = "example.mixins.json";

    /** MC 类 + 官方名成员 + refmap 无条目：`e4f5fcfa3` 之后按承载处理，不再记我们的债。 */
    @Test
    void namedSelectorOnMinecraftClassWithoutRefmapEntryIsOurDebt(@TempDir Path directory) throws IOException {
        Path jar = mixinJar("named-selector.jar", directory, "NamedSelectorShapeMixin");

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar),
                "认不出形态是能力缺口，不是制品缺陷：不许拒绝");

        // 预检注册表实测能把 MC 类上的官方名解析到真实声明（AbstractArrow#tick()V 等 27/27），
        // 所以这里不再是「形态认不出」，而是承载：缺口清单必须干净，且命名空间要写进 IR。
        assertTrue(
                converted.gaps().stream()
                        .noneMatch(gap -> gap.declaration().startsWith("mixinSelector.named-without-refmap")),
                "官方名落点已判为承载，不许再记我们的债：" + converted.gaps());
        assertEquals(
                dev.unimute.ir.UmIr.MemberNamespace.MOJMAP,
                converted.ir().mixins().get(0).mixins().get(0).injectionTargets().get(0).memberNamespace(),
                "承载的证据要落在 IR 的命名空间列上，而不是「没有缺口」这一件事");
    }

    /**
     * 反例方向：选择器**不是**官方名形（这里是模组自己的名字写在 MC 类上），
     * 也不是 intermediary/SRG——这种形态我们确实认不出，必须照旧出码，不许跟着上一条一起放开。
     */
    @Test
    void selectorWeStillCannotRecognizeKeepsItsCodedGap(@TempDir Path directory) throws IOException {
        Path jar = mixinJar("unrecognized-selector.jar", directory, "UnrecognizedSelectorShapeMixin");

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<CapabilityGap> shapeGaps = converted.gaps().stream()
                .filter(gap -> gap.declaration().startsWith("mixinSelector.named-without-refmap"))
                .toList();
        assertEquals(1, shapeGaps.size(), "认不出的形态必须留一条缺口：" + converted.gaps());
        assertEquals(CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN.code(), shapeGaps.get(0).code());
    }

    /** intermediary 形：转换期不记账。查得到查不到都是索引的事，转换期无权断言它在不在。 */
    @Test
    void intermediarySelectorIsLeftToTheIndexEitherWay(@TempDir Path directory) throws IOException {
        Path jar = mixinJar("intermediary-selector.jar", directory, "IntermediarySelectorShapeMixin");

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        assertTrue(
                converted.gaps().stream()
                        .noneMatch(gap -> gap.declaration().startsWith("mixinSelector.named-without-refmap")),
                "intermediary 形不是形态问题，不该在这里出缺口：" + converted.gaps());
        assertTrue(
                converted.ir().mixins().get(0).mixins().get(0).injectionTargets().get(0).member().startsWith("method_1234"),
                "选择器原样交给预检：名字不许在转换期被改写，实际 "
                        + converted.ir().mixins().get(0).mixins().get(0).injectionTargets().get(0).member());
    }

    /** 模组自有类上的命名空间成员名：本来就不重映射，这是正确形态，一条缺口都不该有。 */
    @Test
    void namedSelectorOnTheModsOwnClassIsTheCorrectShape(@TempDir Path directory) throws IOException {
        Path jar = mixinJar("own-class-selector.jar", directory, "OwnClassSelectorShapeMixin");

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        String targetClass = converted.ir().mixins().get(0).mixins().get(0).injectionTargets().get(0).targetClass();
        assertTrue(targetClass.startsWith("com.example."), "目标是模组自己的类，实际 " + targetClass);
        assertFalse(
                converted.gaps().stream().anyMatch(gap -> gap.declaration().startsWith("mixinSelector")),
                "模组自有类写命名名是对的，不许记我们的债：" + converted.gaps());
    }

    /** 判据本身的五个方向：只有「MC 类 + 命名名」进这一桶。 */
    @Test
    void unrecognizedShapeOnlyCoversTheThirdBucket() {
        assertTrue(
                MemberNamespace.unrecognizedShape("net.minecraft.class_310", "render(Lnet/minecraft/class_332;)V", "com.example"),
                "MC 类 + 命名名 = 第三桶");
        assertFalse(
                MemberNamespace.unrecognizedShape("net.minecraft.class_310", "method_1234()V", "com.example"),
                "intermediary 形不是形态问题，出处是索引");
        assertFalse(
                MemberNamespace.unrecognizedShape("net.minecraft.class_310", "setupAnim*", "com.example"),
                "前缀通配另有缺口码，不并进这一桶");
        assertFalse(
                MemberNamespace.unrecognizedShape("net.minecraft.class_310", "<init>()V", "com.example"),
                "构造器一定存在，不记缺口");
        assertFalse(
                MemberNamespace.unrecognizedShape("com.example.Helper", "render", "com.example"),
                "模组自有类写命名名是正确的");
    }

    /**
     * 归属限定选择器 {@code Lowner;member(desc)ret} 是 Mixin 的合法语法（iris 全件都用它），
     * 不解析就会把整串当成员名去查——那是我们没实现这种形态，不是成员不存在。
     */
    @Test
    void ownerQualifiedSelectorIsParsedIntoOwnerAndMember() {
        var parsed = MemberNamespace.parseQualified(
                "Lnet/minecraft/class_761;method_22710(Lnet/minecraft/class_4587;F)V");
        assertTrue(parsed.isPresent(), "L…;member 是合法形态");
        assertEquals("net.minecraft.class_761", parsed.get().owner(), "owner 是声明这个成员的那个类");
        assertEquals("method_22710(Lnet/minecraft/class_4587;F)V", parsed.get().member(), "去掉归属前缀后是普通成员选择器");

        assertTrue(MemberNamespace.parseQualified("method_22710()V").isEmpty(), "普通选择器不归这一形态");
        assertTrue(MemberNamespace.parseQualified("Lnet/minecraft/class_761;").isEmpty(), "只有 owner 没有成员，不算");
    }

    private static Path mixinJar(String fileName, Path directory, String mixinClass) throws IOException {
        return FabricFixtures.mod(fileName, """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "mixins": ["%s"]
                }
                """.formatted(CONFIG))
                .json(CONFIG, """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["%s"]
                        }
                        """.formatted(mixinClass))
                .classEntry("com.example.mixin." + mixinClass)
                .write(directory);
    }
}
