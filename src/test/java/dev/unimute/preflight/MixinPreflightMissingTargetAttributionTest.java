package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.unimute.failure.Attribution;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 「目标类在制品眼里没落地」这一族的归因：<b>唯一变量是证据</b>。
 *
 * <p>存在的理由是一次真实的不可达：此前这里有两个布尔各算一遍再相与（一个由码名得出、一个由
 * coverage 得出），而码名那一侧在上游被换过名，条件恒假，两个分支从上线起一条都没分过类。
 * 一条判决路径只要它能退化成常量，报表上「分类在工作」就是假的——所以这两条用例的 fixture
 * 必须逐字相同，只有 {@code canAssertAbsence} 不同。
 */
class MixinPreflightMissingTargetAttributionTest {

    private static final String ARTIFACT = "example-mod-1.0.0.jar";

    /** 两条用例共用的同一份指针：类与成员的出处。 */
    private static final List<String> POINTERS =
            List.of("assets/example.mixins.json#entry0", "class_3727#getHeldItem");

    @Test
    void completeViewLaysTheMissingTargetOnTheArtifact() {
        Attribution attribution = MixinPreflight.missingTargetAttribution(true, ARTIFACT, POINTERS);

        assertInstanceOf(
                Attribution.SingleModArtifact.class,
                attribution,
                "视野完整时我们有权说「本版本确实没有这个类」，同一个制品事实归模组");
    }

    @Test
    void incompleteViewKeepsTheSameFactAsOurDebt() {
        Attribution attribution = MixinPreflight.missingTargetAttribution(false, ARTIFACT, POINTERS);

        assertInstanceOf(
                Attribution.LoaderInternal.class,
                attribution,
                "视野不完整时我们无权说这句话，同一个制品事实归我方债");
        assertNotEquals(
                Attribution.SingleModArtifact.class,
                attribution.getClass(),
                "两档必须是不同的归因，否则这条判据是常量、等于没分过类");
    }
}
