package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code classify} 的最后一行曾经**恒真**，于是 {@code UNKNOWN} 这一档在命名空间上从来没有产出过。
 *
 * <p>形态：上一层已经保证「不含大写、含不含下划线都判过」，末尾却还写
 * {@code name.toLowerCase().equals(name) && !name.isEmpty() ? MOJMAP : UNKNOWN}——对任何走到这里的名字
 * 都成立，三元永远取 {@code MOJMAP}。后果不是少一条措辞：`foo-bar` 这类我们其实判不出的形态被静默标成
 * 「官方名」，下游拿它去查官方名索引，查不到时报「成员不存在」——把我们的判断缺口记成制品缺陷。
 *
 * <p>两条方向都要有：能解释成官方名的（小驼峰）必须判 MOJMAP，解释不了的必须判 UNKNOWN。
 * 只有一条的判据通常是从没触发过的那个方向。
 */
class MemberNamespaceClassifyTest {

    @Test
    void plainCamelCaseSelectorIsMojmap() {
        assertEquals(MemberNamespace.MOJMAP, MemberNamespace.classify("tick", List.of()));
        assertEquals(MemberNamespace.MOJMAP, MemberNamespace.classify("onInitialize", List.of()));
    }

    @Test
    void shapesWeCannotExplainAreUnknownRatherThanMojmap() {
        assertEquals(
                MemberNamespace.UNKNOWN,
                MemberNamespace.classify("foo-bar", List.of()),
                "带连字符的名字既不是官方名也不是 intermediary/SRG，判不出就必须说出来");
        assertEquals(MemberNamespace.UNKNOWN, MemberNamespace.classify("a b", List.of()), "空格不是标识符");
        assertEquals(MemberNamespace.UNKNOWN, MemberNamespace.classify(".leading-dot", List.of()));
    }

    @Test
    void knownNamespacesStillWinOverTheUnchangedFallback() {
        assertEquals(MemberNamespace.INTERMEDIARY, MemberNamespace.classify("method_12783", List.of()));
        assertEquals(MemberNamespace.SRG, MemberNamespace.classify("m_267606_", List.of()));
        assertEquals(
                MemberNamespace.MOD_OWN,
                MemberNamespace.classify("create$tick", List.of()),
                "模组自有前缀不是命名空间判不出，它有自己的桶");
    }
}
