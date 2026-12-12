package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code translation} / {@code worldRestart} / {@code pop(int)} / {@code push(List)} 四条的落点。
 *
 * <p>这四条与「上游还有 18 个 {@code defineEnum} 重载我们没实现」不是同一性质：语料里
 * {@code translation(String)} 被引用 6 次、{@code worldRestart()} 2 次、{@code pop(int)} 2 次，
 * 而我们一条都没有——模组调到就是 {@code NoSuchMethodError}，不是少功能。
 *
 * <p>每条都断言「声明完之后还能读回来」：把声明转一下就丢的字段，等于没声明。
 */
class ForgeConfigSpecBuilderContextTest {

    private ForgeConfigSpec.Builder newBuilder() {
        return new ForgeConfigSpec.Builder();
    }

    @Test
    void translationKeyIsRememberedOnTheDeclaredValue() {
        ForgeConfigSpec.BooleanValue value = newBuilder()
                .translation("example.config.enabled")
                .define("enabled", true);

        assertEquals("example.config.enabled", value.getSpec().getTranslationKey(),
                "翻译键是模组语言文件找这条配置显示名的唯一线索，声明完必须能读回");
    }

    @Test
    void worldRestartIsRememberedOnTheDeclaredValue() {
        ForgeConfigSpec.BooleanValue value = newBuilder().worldRestart().define("hard", false);

        assertTrue(value.getSpec().needsWorldRestart(),
                "声明了「改它要重启世界」，事后读回 false 就是撒谎");
    }

    @Test
    void contextAppliesToTheFollowingDeclarationOnly() {
        ForgeConfigSpec.Builder builder = newBuilder()
                .comment("first")
                .translation("example.config.first")
                .worldRestart();
        ForgeConfigSpec.BooleanValue first = builder.define("first", true);
        ForgeConfigSpec.BooleanValue second = builder.define("second", true);

        assertEquals("first", first.getSpec().getComment());
        assertNull(second.getSpec().getComment(), "注释只对下一个声明生效，否则玩家看到的是错位的配置文件");
        assertNull(second.getSpec().getTranslationKey(), "翻译键同样只对下一个声明生效");
        assertFalse(second.getSpec().needsWorldRestart(), "重启标记同样只对下一个声明生效");
    }

    @Test
    void popIntUnwindsSeveralSections() {
        ForgeConfigSpec.ConfigValue<Integer> value = newBuilder()
                .push("outer")
                .push("inner")
                .pop(2)
                .define("plain", 7);

        assertEquals(List.of("plain"), value.getPath(), "pop(2) 必须退两节，键回到根下");
    }

    @Test
    void popIntBeyondDepthIsRejected() {
        ForgeConfigSpec.Builder builder = newBuilder().push("only");
        assertThrows(IllegalArgumentException.class, () -> builder.pop(2),
                "退得比进得多会让整棵树错位；上游 pop(int) 先比深度再抛 IllegalArgumentException");
    }

    @Test
    void dottedKeyIsSplitIntoPathSegments() {
        ForgeConfigSpec.ConfigValue<Integer> value = newBuilder().define("category.key", 1);
        assertEquals(List.of("category", "key"), value.getPath(),
                "上游每个 define(String, …) 的第一步都是 split(.)：点号在配置文件里是真的分层");
    }

    @Test
    void dottedSectionIsSplitToo() {
        ForgeConfigSpec.ConfigValue<Integer> value = newBuilder().push("a.b").define("k", 1);
        assertEquals(List.of("a", "b", "k"), value.getPath());
    }

    @Test
    void pushListEntersNestedPath() {
        ForgeConfigSpec.ConfigValue<Integer> value = newBuilder()
                .push(List.of("a", "b"))
                .define("k", 1);

        assertEquals(List.of("a", "b", "k"), value.getPath());
    }

    @Test
    void declaredRangeIsReadableBackOnTheValue() {
        ForgeConfigSpec.IntValue value = newBuilder().defineInRange("count", 5, 0, 10);
        ForgeConfigSpec.Range<Integer> range = value.getSpec().getRange();

        assertNotNull(range, "区间是声明时给的，事后必须能读回");
        assertEquals(Integer.valueOf(0), range.getMin());
        assertEquals(Integer.valueOf(10), range.getMax());
        assertEquals(Integer.valueOf(5), value.getDefault());
        assertTrue(range.test(5));
        assertFalse(range.test(11), "越界的值必须判否，否则区间声明没有意义");
    }

    @Test
    void defaultOutsideTheDeclaredRangeIsKeptAsDeclared() {
        // 上游 define(List, ValueSpec, Supplier) 的字节码里没有校验默认值的调用，读取器 load 时才由
        // Range#correct 拉回边界。我们提前拒绝，就等于把上游能加载的模组判死——误杀比缺口贵得多。
        ForgeConfigSpec.IntValue value = newBuilder().defineInRange("count", 99, 0, 10);
        assertEquals(Integer.valueOf(99), value.get(), "没有读取器时 get() 原样返回声明的默认值");
    }

    @Test
    void invertedRangeIsRejectedAtDeclaration() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> newBuilder().defineInRange("count", 5, 10, 0));
        assertTrue(String.valueOf(thrown.getMessage()).contains("10"), thrown.getMessage());
    }

    @Test
    void defaultInsideTheDeclaredRangeIsAccepted() {
        ForgeConfigSpec.IntValue value = newBuilder().defineInRange("count", 10, 0, 10);
        assertEquals(Integer.valueOf(10), value.get(), "边界值属于区间内，不许误拒");
    }
}
