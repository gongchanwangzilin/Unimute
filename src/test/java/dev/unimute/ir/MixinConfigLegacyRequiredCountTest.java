package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 便捷构造的计数要求必须等于上游缺省 0。
 *
 * <p>七参构造（不带 {@code requiredCount}）原先写死 {@code 1}，而它表达的是「这个配置<b>没</b>声明计数要求」。
 * 上游 {@code MixinConfig#defaultRequireValue} 的字面初值是 {@code 0}，{@code @Inject} 的 javadoc 也把
 * 「找不到注入点」列为不算错误的软失败。写成 1，零匹配的正常模组就会被当成「至少匹配一处」而整件拒绝。
 *
 * <p>这个构造在产品里没有调用点（三个转换器都走十参、显式带 {@code requiredCount}），所以修正它不改变
 * 产品语义，只让「不声明」这件事在中间表示里真的等于上游缺省。
 */
class MixinConfigLegacyRequiredCountTest {

    private static final UmIr.Origin ORIGIN = new UmIr.Origin("fabric", "mixins.example.json", "mixins[0]");

    @Test
    void bareConstructorTakesZeroInsteadOfOne() {
        UmIr.MixinConfig bare = new UmIr.MixinConfig(
                "a.json", "a.json", "pkg", true, List.of(), List.of(), ORIGIN);

        assertEquals(0, UmIr.MixinConfig.DEFAULT_REQUIRED_COUNT, "上游 defaultRequireValue 的缺省是 0");
        assertEquals(
                UmIr.MixinConfig.DEFAULT_REQUIRED_COUNT,
                bare.requiredCount(),
                "没声明计数要求 = 0：把它折成 1 会把零匹配的正常模组判死");
        assertEquals(UmIr.MixinConfig.DEFAULT_PRIORITY, bare.priority(), "优先级仍取上游缺省");
        assertEquals(UmIr.MixinConfig.DEFAULT_PRIORITY, bare.mixinPriority(), "两个优先级都取上游缺省");
    }

    @Test
    void explicitlyDeclaredCountIsNotNormalised() {
        UmIr.MixinConfig declared = new UmIr.MixinConfig(
                "a.json", "a.json", "pkg", true, 1, List.of(), List.of(), ORIGIN);

        assertEquals(1, declared.requiredCount(), "显式声明的 1 是独立语义，不许被默认值抹平");
    }
}
