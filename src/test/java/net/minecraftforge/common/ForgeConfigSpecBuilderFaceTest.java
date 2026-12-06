package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.EnumGetMethod;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

/**
 * {@code ForgeConfigSpec$Builder} 的成员面全表 + 每条重载的可用性。
 *
 * <p>表的来源是上游字节码，不是手抄文档：
 * {@code javap -p -s 'net/minecraftforge/common/ForgeConfigSpec$Builder'} 打在
 * {@code forge-1.20.1-47.4.28-universal.jar} 上，共 <b>70</b> 个 public 成员。
 * {@link #everyUpstreamBuilderMemberExistsWithTheSameDescriptor()} 逐个按
 * 「名字 + 擦除后参数类型 + 返回类型」取 {@code getMethod}：缺一条、多一个参数类型、
 * 返回类型擦错，都会红。
 *
 * <p>行为侧的要求来自真机 r25 之后的复盘：模组在入口点构造器里逐条撞
 * {@code MOD_SHIM_MEMBER_ABSENT}，光「成员在」不够——每条重载都得
 * ①返回非 null、②{@code get()} 取回声明时的默认值、③枚举族能回答白名单。
 */
class ForgeConfigSpecBuilderFaceTest {

    private enum Mode {
        OFF,
        ON,
        AUTO
    }

    private ForgeConfigSpec.Builder newBuilder() {
        return new ForgeConfigSpec.Builder();
    }

    // ------------------------------------------------------------------ 成员面

    private static void member(String name, String returnTypeName, Class<?>... parameterTypes)
            throws NoSuchMethodException {
        Method found = ForgeConfigSpec.Builder.class.getMethod(name, parameterTypes);
        assertEquals(returnTypeName, found.getReturnType().getName(),
                "返回类型擦除后必须与上游一致：" + name + Arrays.toString(parameterTypes));
    }

    @Test
    void everyUpstreamBuilderMemberExistsWithTheSameDescriptor() throws NoSuchMethodException {
                member("define", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, Object.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, Object.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, Object.class, java.util.function.Predicate.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, Object.class, java.util.function.Predicate.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, java.util.function.Supplier.class, java.util.function.Predicate.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.util.function.Supplier.class, java.util.function.Predicate.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.util.function.Supplier.class, java.util.function.Predicate.class, Class.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, ForgeConfigSpec.ValueSpec.class, java.util.function.Supplier.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, java.lang.Comparable.class, java.lang.Comparable.class, java.lang.Comparable.class, Class.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.lang.Comparable.class, java.lang.Comparable.class, java.lang.Comparable.class, Class.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, java.util.function.Supplier.class, java.lang.Comparable.class, java.lang.Comparable.class, Class.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.util.function.Supplier.class, java.lang.Comparable.class, java.lang.Comparable.class, Class.class);
                member("defineInList", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, Object.class, java.util.Collection.class);
                member("defineInList", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, java.util.function.Supplier.class, java.util.Collection.class);
                member("defineInList", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, Object.class, java.util.Collection.class);
                member("defineInList", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.util.function.Supplier.class, java.util.Collection.class);
                member("defineList", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, java.util.List.class, java.util.function.Predicate.class);
                member("defineList", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, java.util.function.Supplier.class, java.util.function.Predicate.class);
                member("defineList", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.util.List.class, java.util.function.Predicate.class);
                member("defineList", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.util.function.Supplier.class, java.util.function.Predicate.class);
                member("defineListAllowEmpty", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, java.util.List.class, java.util.function.Predicate.class);
                member("defineListAllowEmpty", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", String.class, java.util.function.Supplier.class, java.util.function.Predicate.class);
                member("defineListAllowEmpty", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.util.List.class, java.util.function.Predicate.class);
                member("defineListAllowEmpty", "net.minecraftforge.common.ForgeConfigSpec$ConfigValue", java.util.List.class, java.util.function.Supplier.class, java.util.function.Predicate.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.lang.Enum.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.lang.Enum.class, com.electronwill.nightconfig.core.EnumGetMethod.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.lang.Enum.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.lang.Enum.class, com.electronwill.nightconfig.core.EnumGetMethod.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.lang.Enum.class, java.lang.Enum[].class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.lang.Enum.class, com.electronwill.nightconfig.core.EnumGetMethod.class, java.lang.Enum[].class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.lang.Enum.class, java.lang.Enum[].class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.lang.Enum.class, com.electronwill.nightconfig.core.EnumGetMethod.class, java.lang.Enum[].class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.lang.Enum.class, java.util.Collection.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.lang.Enum.class, com.electronwill.nightconfig.core.EnumGetMethod.class, java.util.Collection.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.lang.Enum.class, java.util.Collection.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.lang.Enum.class, com.electronwill.nightconfig.core.EnumGetMethod.class, java.util.Collection.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.lang.Enum.class, java.util.function.Predicate.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.lang.Enum.class, com.electronwill.nightconfig.core.EnumGetMethod.class, java.util.function.Predicate.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.lang.Enum.class, java.util.function.Predicate.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.lang.Enum.class, com.electronwill.nightconfig.core.EnumGetMethod.class, java.util.function.Predicate.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.util.function.Supplier.class, java.util.function.Predicate.class, Class.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", String.class, java.util.function.Supplier.class, com.electronwill.nightconfig.core.EnumGetMethod.class, java.util.function.Predicate.class, Class.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.util.function.Supplier.class, java.util.function.Predicate.class, Class.class);
                member("defineEnum", "net.minecraftforge.common.ForgeConfigSpec$EnumValue", java.util.List.class, java.util.function.Supplier.class, com.electronwill.nightconfig.core.EnumGetMethod.class, java.util.function.Predicate.class, Class.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$BooleanValue", String.class, boolean.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$BooleanValue", java.util.List.class, boolean.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$BooleanValue", String.class, java.util.function.Supplier.class);
                member("define", "net.minecraftforge.common.ForgeConfigSpec$BooleanValue", java.util.List.class, java.util.function.Supplier.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$DoubleValue", String.class, double.class, double.class, double.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$DoubleValue", java.util.List.class, double.class, double.class, double.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$DoubleValue", String.class, java.util.function.Supplier.class, double.class, double.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$DoubleValue", java.util.List.class, java.util.function.Supplier.class, double.class, double.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$IntValue", String.class, int.class, int.class, int.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$IntValue", java.util.List.class, int.class, int.class, int.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$IntValue", String.class, java.util.function.Supplier.class, int.class, int.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$IntValue", java.util.List.class, java.util.function.Supplier.class, int.class, int.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$LongValue", String.class, long.class, long.class, long.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$LongValue", java.util.List.class, long.class, long.class, long.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$LongValue", String.class, java.util.function.Supplier.class, long.class, long.class);
                member("defineInRange", "net.minecraftforge.common.ForgeConfigSpec$LongValue", java.util.List.class, java.util.function.Supplier.class, long.class, long.class);
                member("comment", "net.minecraftforge.common.ForgeConfigSpec$Builder", String.class);
                member("comment", "net.minecraftforge.common.ForgeConfigSpec$Builder", String[].class);
                member("translation", "net.minecraftforge.common.ForgeConfigSpec$Builder", String.class);
                member("worldRestart", "net.minecraftforge.common.ForgeConfigSpec$Builder");
                member("push", "net.minecraftforge.common.ForgeConfigSpec$Builder", String.class);
                member("push", "net.minecraftforge.common.ForgeConfigSpec$Builder", java.util.List.class);
                member("pop", "net.minecraftforge.common.ForgeConfigSpec$Builder");
                member("pop", "net.minecraftforge.common.ForgeConfigSpec$Builder", int.class);
                member("configure", "org.apache.commons.lang3.tuple.Pair", java.util.function.Function.class);
                member("build", "net.minecraftforge.common.ForgeConfigSpec");
    }

    // -------------------------------------------------------------- define 十二

    @Test
    void defineFamilyAllReturnTheDeclaredDefault() {
        ForgeConfigSpec.Builder builder = newBuilder();
        assertEquals(Boolean.TRUE, builder.define("b1", true).get());
        assertEquals(Boolean.FALSE, builder.define(List.of("b2"), false).get());
        assertEquals(Boolean.TRUE, builder.define("b3", () -> true).get());
        assertEquals(Boolean.FALSE, builder.define(List.of("b4"), () -> false).get());

        assertEquals(Integer.valueOf(1), builder.define("i1", 1).get());
        assertEquals(Integer.valueOf(2), builder.define(List.of("i2"), 2).get());
        assertEquals(Integer.valueOf(3), builder.define("i3", 3, value -> ((Integer) value) > 0).get());
        assertEquals(Integer.valueOf(4), builder.define(List.of("i4"), 4, value -> ((Integer) value) > 0).get());
        assertEquals(Integer.valueOf(5), builder.define("i5", () -> 5, value -> ((Integer) value) > 0).get());
        assertEquals(Integer.valueOf(6), builder.define(List.of("i6"), () -> 6, value -> ((Integer) value) > 0).get());
        assertEquals(Integer.valueOf(7),
                builder.define(List.of("i7"), () -> 7, value -> ((Integer) value) > 0, Integer.class).get());

        ForgeConfigSpec.ValueSpec spec = new ForgeConfigSpec.ValueSpec(
                () -> 8, value -> ((Integer) value) > 0, null, Integer.class, "comment", "lang.key", true);
        ForgeConfigSpec.ConfigValue<Integer> fromSpec = builder.define(List.of("i8"), spec, () -> 8);
        assertEquals(Integer.valueOf(8), fromSpec.get());
        assertSame(spec, fromSpec.getSpec(), "用现成 ValueSpec 声明时，元数据必须就是那一份");
    }

    @Test
    void defineCarriesTheDeclaredTypeAndValidator() {
        ForgeConfigSpec.ConfigValue<Integer> value =
                newBuilder().define(List.of("n"), () -> 7, value0 -> ((Integer) value0) > 0, Integer.class);
        assertEquals(Integer.class, value.getSpec().getClazz());
        assertTrue(value.getSpec().test(1));
        assertFalse(value.getSpec().test(-1));
    }

    // -------------------------------------------------------- defineInRange 十六

    @Test
    void defineInRangeFamilyAllReturnTheDeclaredDefault() {
        ForgeConfigSpec.Builder builder = newBuilder();
        assertEquals(Integer.valueOf(5), builder.defineInRange("i1", 5, 0, 10).get());
        assertEquals(Integer.valueOf(6), builder.defineInRange(List.of("i2"), 6, 0, 10).get());
        assertEquals(Integer.valueOf(7), builder.defineInRange("i3", () -> 7, 0, 10).get());
        assertEquals(Integer.valueOf(8), builder.defineInRange(List.of("i4"), () -> 8, 0, 10).get());

        assertEquals(Double.valueOf(0.5), builder.defineInRange("d1", 0.5D, 0.0D, 1.0D).get());
        assertEquals(Double.valueOf(0.6), builder.defineInRange(List.of("d2"), 0.6D, 0.0D, 1.0D).get());
        assertEquals(Double.valueOf(0.7), builder.defineInRange("d3", () -> 0.7D, 0.0D, 1.0D).get());
        assertEquals(Double.valueOf(0.8), builder.defineInRange(List.of("d4"), () -> 0.8D, 0.0D, 1.0D).get());

        assertEquals(Long.valueOf(11L), builder.defineInRange("l1", 11L, 0L, 100L).get());
        assertEquals(Long.valueOf(12L), builder.defineInRange(List.of("l2"), 12L, 0L, 100L).get());
        assertEquals(Long.valueOf(13L), builder.defineInRange("l3", () -> 13L, 0L, 100L).get());
        assertEquals(Long.valueOf(14L), builder.defineInRange(List.of("l4"), () -> 14L, 0L, 100L).get());

        assertEquals("b", builder.defineInRange("s1", "b", "a", "c", String.class).get());
        assertEquals("c", builder.defineInRange(List.of("s2"), "c", "a", "d", String.class).get());
        Supplier<String> supplier3 = () -> "a";
        Supplier<String> supplier4 = () -> "z";
        assertEquals("a", builder.defineInRange("s3", supplier3, "a", "z", String.class).get());
        assertEquals("z", builder.defineInRange(List.of("s4"), supplier4, "a", "z", String.class).get());
    }

    @Test
    void genericDefineInRangeKeepsItsRangeReadable() {
        ForgeConfigSpec.ConfigValue<String> value =
                newBuilder().defineInRange("name", "m", "a", "z", String.class);
        ForgeConfigSpec.Range<String> range = value.getSpec().getRange();
        assertNotNull(range, "泛型区间项同样要把区间存下来");
        assertEquals("a", range.getMin());
        assertEquals("z", range.getMax());
        assertEquals(String.class, value.getSpec().getClazz());
    }

    // ------------------------------------------------------- defineInList 四

    @Test
    void defineInListFamilyAllReturnTheDeclaredDefault() {
        ForgeConfigSpec.Builder builder = newBuilder();
        Collection<String> allowed = List.of("a", "b");
        assertEquals("a", builder.defineInList("s1", "a", allowed).get());
        assertEquals("b", builder.defineInList("s2", () -> "b", allowed).get());
        assertEquals("a", builder.defineInList(List.of("s3"), "a", allowed).get());
        assertEquals("b", builder.defineInList(List.of("s4"), () -> "b", allowed).get());
    }

    // ------------------------------------------------- defineList 四 + 四

    @Test
    void listFamilyAllReturnTheDeclaredDefault() {
        ForgeConfigSpec.Builder builder = newBuilder();
        List<String> defaultList = List.of("x");
        java.util.function.Predicate<Object> elementValidator = value -> value instanceof String;

        assertEquals(defaultList, builder.defineList("l1", defaultList, elementValidator).get());
        assertEquals(List.of("y"), builder.defineList("l2", () -> List.of("y"), elementValidator).get());
        assertEquals(defaultList, builder.defineList(List.of("l3"), defaultList, elementValidator).get());
        assertEquals(List.of("y"), builder.defineList(List.of("l4"), () -> List.of("y"), elementValidator).get());

        assertEquals(defaultList, builder.defineListAllowEmpty("a1", defaultList, elementValidator).get());
        assertEquals(List.of("y"), builder.defineListAllowEmpty("a2", () -> List.of("y"), elementValidator).get());
        assertEquals(defaultList, builder.defineListAllowEmpty(List.of("a3"), defaultList, elementValidator).get());
        assertEquals(List.of("y"),
                builder.defineListAllowEmpty(List.of("a4"), () -> List.of("y"), elementValidator).get());
        assertEquals(List.of(), builder.defineListAllowEmpty("a5", List.of(), elementValidator).get(),
                "空表也合法，不许被当成没声明");
    }

    @Test
    void listElementValidatorStillDecidesWhatIsAcceptable() {
        ForgeConfigSpec.ConfigValue<List<? extends String>> value =
                newBuilder().defineList("l", List.of("x"), element -> element instanceof String);
        assertTrue(value.getSpec().test(List.of("x", "y")));
        assertFalse(value.getSpec().test(List.of(1)), "元素类型不符的表必须判否");
    }

    // ------------------------------------------------------ defineEnum 二十

    @Test
    void everyDefineEnumOverloadReturnsTheDeclaredDefault() {
        ForgeConfigSpec.Builder builder = newBuilder();
        List<Mode> allowed = List.of(Mode.ON, Mode.AUTO);

        assertEquals(Mode.AUTO, builder.defineEnum("e1", Mode.AUTO).get());
        assertEquals(Mode.AUTO, builder.defineEnum(List.of("e2"), Mode.AUTO).get());
        assertEquals(Mode.AUTO, builder.defineEnum("e3", Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME).get());
        assertEquals(Mode.AUTO, builder.defineEnum(List.of("e4"), Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME).get());

        assertEquals(Mode.AUTO, builder.defineEnum("e5", Mode.AUTO, Mode.ON, Mode.AUTO).get());
        assertEquals(Mode.AUTO, builder.defineEnum(List.of("e6"), Mode.AUTO, Mode.ON, Mode.AUTO).get());
        assertEquals(Mode.AUTO,
                builder.defineEnum("e7", Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME, Mode.ON, Mode.AUTO).get());
        assertEquals(Mode.AUTO,
                builder.defineEnum(List.of("e8"), Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME,
                        Mode.ON, Mode.AUTO).get());

        assertEquals(Mode.AUTO, builder.defineEnum("e9", Mode.AUTO, allowed).get());
        assertEquals(Mode.AUTO, builder.defineEnum(List.of("e10"), Mode.AUTO, allowed).get());
        assertEquals(Mode.AUTO, builder.defineEnum("e11", Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME, allowed).get());
        assertEquals(Mode.AUTO,
                builder.defineEnum(List.of("e12"), Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME, allowed).get());

        assertEquals(Mode.AUTO, builder.defineEnum("e13", Mode.AUTO, mode -> mode != Mode.OFF).get());
        assertEquals(Mode.AUTO, builder.defineEnum(List.of("e14"), Mode.AUTO, mode -> mode != Mode.OFF).get());
        assertEquals(Mode.AUTO,
                builder.defineEnum("e15", Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME, mode -> mode != Mode.OFF).get());
        assertEquals(Mode.AUTO, builder.defineEnum(List.of("e16"), Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME,
                mode -> mode != Mode.OFF).get());

        assertEquals(Mode.AUTO, builder.defineEnum("e17", () -> Mode.AUTO, mode -> mode != Mode.OFF, Mode.class).get());
        assertEquals(Mode.AUTO,
                builder.defineEnum(List.of("e18"), () -> Mode.AUTO, mode -> mode != Mode.OFF, Mode.class).get());
        assertEquals(Mode.AUTO, builder.defineEnum("e19", () -> Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME,
                mode -> mode != Mode.OFF, Mode.class).get());
        assertEquals(Mode.AUTO, builder.defineEnum(List.of("e20"), () -> Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME,
                mode -> mode != Mode.OFF, Mode.class).get());
    }

    @Test
    void twoArgumentEnumTakesTheWholeConstantSetAsItsWhitelist() {
        ForgeConfigSpec.EnumValue<Mode> value = newBuilder().defineEnum("mode", Mode.AUTO);

        assertEquals(List.of(Mode.OFF, Mode.ON, Mode.AUTO), value.getAllowedValues(),
                "上游二参形态先把 getEnumConstants() 当白名单传下去，白名单必须读得回来");
        assertTrue(value.hasAllowedValues());
        assertEquals(EnumGetMethod.NAME_IGNORECASE, value.getConverter(),
                "上游集合族把取值方式缺省成 NAME_IGNORECASE（字节码里是 getstatic #440）");
        assertEquals(Mode.class, value.getClazz());
    }

    @Test
    void declaredWhitelistIsStoredAndUsedToJudgeRawValues() {
        ForgeConfigSpec.EnumValue<Mode> value =
                newBuilder().defineEnum("mode", Mode.ON, Mode.ON, Mode.AUTO);

        assertEquals(List.of(Mode.ON, Mode.AUTO), value.getAllowedValues(),
                "声明时说了允许哪些值，事后必须答得出来");
        assertTrue(value.hasAllowedValues());
        assertEquals(Mode.AUTO, value.resolve("AUTO"), "白名单内的原始值必须能取成枚举");
        assertEquals(Mode.ON, value.resolve(0), "NAME_IGNORECASE 之外还要认序号得靠 ORDINAL_OR_NAME，见下一条");
    }

    @Test
    void rawValueOutsideTheWhitelistThrowsWithTheRawValue() {
        ForgeConfigSpec.EnumValue<Mode> value =
                newBuilder().defineEnum("mode", Mode.ON, Mode.ON, Mode.AUTO);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> value.resolve("OFF"), "白名单外的值必须抛，不许返回 null——null 会被读成「配置里没写」");
        assertTrue(String.valueOf(thrown.getMessage()).contains("OFF"),
                "消息要带原始值，否则玩家读不出配置里写错了什么：" + thrown.getMessage());
    }

    @Test
    void unknownNameAndOutOfRangeOrdinalBothThrow() {
        ForgeConfigSpec.EnumValue<Mode> value =
                newBuilder().defineEnum("mode", Mode.ON, EnumGetMethod.ORDINAL_OR_NAME);

        assertThrows(IllegalArgumentException.class, () -> value.resolve("nope"),
                "既不是名字也不是序号：必须抛，不许当默认值放过去");
        assertThrows(IllegalArgumentException.class, () -> value.resolve(99),
                "序号越界同样必须抛");
        assertEquals(Mode.AUTO, value.resolve(2), "序号在范围内时按序号取");
        assertEquals(Mode.ON, value.resolve("ON"), "名字同样能取");
    }

    @Test
    void predicateFamilyDeclaresNoWhitelist() {
        ForgeConfigSpec.EnumValue<Mode> value =
                newBuilder().defineEnum("mode", Mode.AUTO, mode -> mode != Mode.OFF);

        assertFalse(value.hasAllowedValues(), "谓词形态没有白名单，答「有」就是编");
        assertEquals(List.of(), value.getAllowedValues());
        assertEquals(Mode.AUTO, value.resolve("AUTO"));
        assertThrows(IllegalArgumentException.class, () -> value.resolve("OFF"),
                "谓词拦下的值同样必须抛");
    }

    @Test
    void enumSetRefusesAValueOutsideTheDeclaredWhitelist() {
        ForgeConfigSpec.EnumValue<Mode> value =
                newBuilder().defineEnum("mode", Mode.ON, Mode.ON, Mode.AUTO);

        value.set(Mode.AUTO);
        assertEquals(Mode.AUTO, value.get());
        assertThrows(IllegalArgumentException.class, () -> value.set(Mode.OFF),
                "白名单外的值不许进当前值：上游会在下一次 load 时把它纠正回默认，我们在这里就拒");
    }
}
