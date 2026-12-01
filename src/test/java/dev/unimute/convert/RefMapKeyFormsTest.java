package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.unimute.preflight.host.MappingProfile;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * refmap 的<b>键形态</b>：裸名、名字带描述符、冒号分隔三种都要认。
 *
 * <p>键与调用方的选择器未必同形——模组在 {@code @Inject(method = "initWidgets")} 里写裸名，而 refmap
 * 可能写成 {@code "initWidgets()V"}；反过来也一样。任何一侧不归一，命中就变成「查不到」，
 * 而「查不到」在下游会被读成「这个成员不存在」——矛盾的是成员就在宿主里。
 */
class RefMapKeyFormsTest {

    private static final String MIXIN = "com/example/mixin/KeyFormsMixin";

    private static RefMap refMap(String keys) throws Exception {
        String json = """
                { "mappings": { "%s": { %s } } }
                """.formatted(MIXIN, keys);
        return RefMap.parse(json.getBytes(StandardCharsets.UTF_8), SrgMapping.shared(), MappingProfile.minecraft1201());
    }

    @Test
    void bareNameKeyResolves() throws Exception {
        RefMap map = refMap("\"initWidgets\": \"Lnet/minecraft/class_433;method_20543()V\"");

        RefMap.Resolved resolved = map.resolve(MIXIN, "initWidgets");

        assertNotNull(resolved, "裸名键必须命中");
        assertEquals("method_20543()V", resolved.member());
    }

    @Test
    void descriptorKeyResolvesFromABareSelector() throws Exception {
        RefMap map = refMap("\"initWidgets()V\": \"Lnet/minecraft/class_433;method_20543()V\"");

        RefMap.Resolved resolved = map.resolve(MIXIN, "initWidgets");

        assertNotNull(resolved, "键带描述符、选择器是裸名，也要归一后命中");
        assertEquals("method_20543()V", resolved.member());
    }

    @Test
    void colonDescriptorKeyResolvesFromABareSelector() throws Exception {
        RefMap map = refMap("\"initWidgets:()V\": \"Lnet/minecraft/class_433;method_20543()V\"");

        RefMap.Resolved resolved = map.resolve(MIXIN, "initWidgets");

        assertNotNull(resolved, "冒号形态的键同样是真实写法");
        assertEquals("method_20543()V", resolved.member());
    }

    @Test
    void aBareSelectorAlsoResolvesWhenTheCallerWritesTheDescriptor() throws Exception {
        RefMap map = refMap("\"initWidgets\": \"Lnet/minecraft/class_433;method_20543()V\"");

        assertEquals(
                "method_20543()V",
                map.resolve(MIXIN, "initWidgets()V").member(),
                "反方向也要归一：选择器带描述符、键是裸名");
    }

    @Test
    void aColonInANameIsNotTreatedAsADescriptorSeparator() throws Exception {
        RefMap map = refMap("\"weird:name\": \"Lnet/minecraft/class_433;method_20543()V\"");

        assertNotNull(map.resolve(MIXIN, "weird:name"), "冒号右边不是描述符时不许腰斩名字");
        assertNull(map.resolve(MIXIN, "weird ONLY"), "查不到就是查不到，绝不编一个");
    }

    @Test
    void anEntryWeDoNotHaveReturnsNullSoTheCallerFallsBackToTheProjectionTable() throws Exception {
        RefMap map = refMap("\"initWidgets\": \"Lnet/minecraft/class_433;method_20543()V\"");

        assertNull(
                map.resolve(MIXIN, "createPauseMenu"),
                "refmap 只覆盖它声明过的成员，未覆盖不等于目标不存在——返回 null 让调用方继续走投影表");
        assertNull(map.resolve("com/example/OtherMixin", "initWidgets"), "别的混合类没有这份表");
    }
}
