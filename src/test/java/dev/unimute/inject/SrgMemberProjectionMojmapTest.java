package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.HostNameMappings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 成员级投影的 mojmap 那一半：制品写官方名、宿主索引是 intermediary 名时，成员必须按「名字 + 描述符」一起翻。
 *
 * <p>三条判据各配正反例，因为它们对应三种不同结局，混成一个就分不出来：
 *
 * <ol>
 *   <li><b>换了名</b>（{@code renderables} → {@code field_22786}）：命中的是映射行；</li>
 *   <li><b>同名</b>（identity）：名字本来就叫这个、或这个类的成员行一条都没有——<b>是成功，不是缺席</b>。
 *       把它折进缺席，正常成员会被判成「不存在」，方向与要修的错误正好相反；</li>
 *   <li><b>真的没有</b>：类在表里、成员行也有，就是没有这个名字——这才叫缺席。</li>
 * </ol>
 *
 * <p>描述符里的类名同样要翻：真实制品的注解里存在「成员名已是 intermediary、描述符里的类名还是 mojmap」
 * 的混合形态（loom 只重映射成员名），只换名字的话成员明明在也会被判不存在。
 */
class SrgMemberProjectionMojmapTest {

    @Test
    void mojmapFieldIsProjectedByNameAndDescriptor(@TempDir Path dir) throws IOException {
        TargetNameTranslation translation = projection(dir);

        assertEquals(
                Optional.of("field_22786"),
                translation.translateMemberName("example.mixin.Accessor", "net/minecraft/class_437",
                        "renderables", "Ljava/util/List;"),
                "官方名 + 官方描述符要按名字+描述符翻到宿主名");
        assertEquals(
                Optional.of("field_22787"),
                translation.translateMemberName("example.mixin.Accessor", "net/minecraft/class_437",
                        "textRenderer", "Lcom/example/Font;"),
                "描述符里的类名不受影响时，名字照样要翻");
    }

    @Test
    void mojmapMethodSelectorAlsoProjectsDescriptorTypes(@TempDir Path dir) throws IOException {
        TargetNameTranslation translation = projection(dir);

        assertEquals(
                Optional.of("method_51446(ILnet/minecraft/class_327;)V"),
                translation.translateMember("example.mixin.Gui", "net/minecraft/class_437",
                        "renderTooltip(ILcom/example/Font;)V"),
                "整个选择器：名字翻、描述符里的类名也翻——只翻一半会落到一个不存在的描述符上");
    }

    @Test
    void mixedSelectorKeepsTheNameItAlreadyHas(@TempDir Path dir) throws IOException {
        TargetNameTranslation translation = projection(dir);

        assertEquals(
                Optional.of("method_51446(ILnet/minecraft/class_327;)V"),
                translation.translateMember("example.mixin.Gui", "net/minecraft/class_437",
                        "method_51446(ILcom/example/Font;)V"),
                "名字已经是宿主名（loom 只重映射成员名）：同名是 identity，只换描述符里的类名");
    }

    @Test
    void identityClassWithoutMemberRowsIsNotMistakenForAbsence(@TempDir Path dir) throws IOException {
        TargetNameTranslation translation = projection(dir);

        assertEquals(
                Optional.of("run"),
                translation.translateMemberName("example.mixin.Bare", "net/minecraft/class_999", "run", "()V"),
                "这个类的成员行在表里一条都没有 = 上游没改过它们，同名即成功");
    }

    @Test
    void aMemberTheMappingHasNeverHeardOfIsAbsent(@TempDir Path dir) throws IOException {
        TargetNameTranslation translation = projection(dir);

        assertTrue(
                translation.translateMemberName("example.mixin.Accessor", "net/minecraft/class_437",
                                "noSuchField", "I")
                        .isEmpty(),
                "类在表里、成员行也有，但没有这个名字——这才是真的没有，不许拿别的名字顶上");
    }

    @Test
    void overloadsWithTheSameNameStayDistinguishable(@TempDir Path dir) throws IOException {
        TargetNameTranslation translation = projection(dir);

        assertEquals(
                Optional.of("a"),
                translation.translateMemberName("example.mixin.Gui", "net/minecraft/class_437", "renderFoo", "(I)V"),
                "同名不同描述符的两条映射必须各归各的");
        assertEquals(
                Optional.of("b"),
                translation.translateMemberName("example.mixin.Gui", "net/minecraft/class_437", "renderFoo", "(J)V"),
                "另一条重载翻到另一个宿主名，不许按名字命中同一个");
    }

    /**
     * 声明在父类上的成员：映射行挂在**真实声明者**那一行（{@code Minecraft#resizeDisplay} 的行在
     * {@code WindowEventHandler}），而选择器给的是子类。只在请求类自己那行里找，「声明在父类」就会被判成
     * 「成员不存在」——切片端点那条误杀就是这个形状。
     */
    @Test
    void aMemberDeclaredOnAParentClassStillProjects(@TempDir Path dir) throws IOException {
        TargetNameTranslation translation = projection(dir);

        assertEquals(
                Optional.of("field_999"),
                translation.translateMemberName("example.mixin.Child", "net/minecraft/class_100",
                        "resizeDisplay", "Lnet/minecraft/class_200;"),
                "子类自己那行里没有这个字段，但全表按名字+描述符只有一个对照，那就是它");
    }

    /** 同一名字同一描述符在不同类上指向不同宿主名时不猜：多候选一律交回「没这一条」。 */
    @Test
    void anAmbiguousNameAcrossClassesIsNotGuessed(@TempDir Path dir) throws IOException {
        TargetNameTranslation translation = projection(dir);

        assertTrue(
                translation.translateMemberName("example.mixin.Child", "net/minecraft/class_100", "counter", "I")
                        .isEmpty(),
                "两处 counter:I 各翻成不同名字：挑一个就是把注入挪到别人的成员上");
    }

    /** 一张最小表：mojmap → intermediary，类行 + 成员行（含同名类与零成员行的类）。 */
    static TargetNameTranslation projection(Path dir) throws IOException {
        Path tiny = dir.resolve("mojmap-intermediary.tiny");
        Files.writeString(tiny, String.join("\n",
                "tiny\t2\t0\tmojmap\tintermediary",
                "c\tcom/example/Screen\tnet/minecraft/class_437",
                "\tf\tLjava/util/List;\trenderables\tfield_22786",
                "\tf\tLcom/example/Font;\ttextRenderer\tfield_22787",
                "\tm\t(ILcom/example/Font;)V\trenderTooltip\tmethod_51446",
                "\tm\t(I)V\trenderFoo\ta",
                "\tm\t(J)V\trenderFoo\tb",
                "c\tcom/example/Font\tnet/minecraft/class_327",
                "c\tcom/mojang/blaze3d/Bare\tnet/minecraft/class_999",
                "c\tcom/example/Child\tnet/minecraft/class_100",
                "\tf\tI\town\tfield_1",
                "c\tcom/example/Widget\tnet/minecraft/class_200",
                "\tf\tLcom/example/Widget;\tresizeDisplay\tfield_999",
                "c\tcom/example/WidgetB\tnet/minecraft/class_201",
                "\tf\tI\tcounter\tfield_111",
                "c\tcom/example/WidgetC\tnet/minecraft/class_202",
                "\tf\tI\tcounter\tfield_222",
                ""), StandardCharsets.UTF_8);
        return SrgMemberProjection.ofMemberTables(
                List.of(HostNameMappings.fromTinyV2("intermediary", tiny)));
    }
}
