package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.EnumGetMethod;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code ForgeConfigSpec$Builder} 的成员面全表 + 每条重载的可用性。
 *
 * <p>表的来源是上游字节码，不是手抄文档：
 * {@code javap -p -s 'net/minecraftforge/common/ForgeConfigSpec$Builder'} 打在
 * {@code forge-1.20.1-47.4.28-universal.jar} 上，共 <b>70</b> 个 public 成员。
 *
 * <p>比对方式是**字节比字节**：读我们自己编译出来的 {@code Builder.class}，把每个 public 方法的
 * 「名字 + 擦除后描述符」与上游表逐条对照。用 ASM 读字节而不是反射，是因为反射
 * {@code getMethod} 会解析整张方法表、连带解析返回类型（{@code configure} 返回
 * {@code org.apache.commons.lang3.tuple.Pair}，它在主源集可用但不在测试类路径上），
 * 于是「成员在不在」这个问题会被一个无关的类缺失搅成 {@code NoClassDefFoundError}。
 *
 * <p>行为侧的要求来自真机 r25 之后的复盘：模组在入口点构造器里逐条撞
 * {@code MOD_SHIM_MEMBER_ABSENT}，光「成员在」不够——每条重载都得
 * ①返回非 null、②{@code get()} 取回声明时的默认值、③枚举族能回答白名单。
 */
class ForgeConfigSpecBuilderFaceTest {

    /** 上游 {@code ForgeConfigSpec$Builder} 的 public 成员表，{@code 名字 描述符}，逐行照抄 {@code javap -p -s}。 */
    private static final String UPSTREAM_MEMBERS = """
            define (Ljava/lang/String;Ljava/lang/Object;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            define (Ljava/util/List;Ljava/lang/Object;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            define (Ljava/lang/String;Ljava/lang/Object;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            define (Ljava/util/List;Ljava/lang/Object;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            define (Ljava/lang/String;Ljava/util/function/Supplier;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            define (Ljava/util/List;Ljava/util/function/Supplier;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            define (Ljava/util/List;Ljava/util/function/Supplier;Ljava/util/function/Predicate;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            define (Ljava/util/List;Lnet/minecraftforge/common/ForgeConfigSpec$ValueSpec;Ljava/util/function/Supplier;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineInRange (Ljava/lang/String;Ljava/lang/Comparable;Ljava/lang/Comparable;Ljava/lang/Comparable;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineInRange (Ljava/util/List;Ljava/lang/Comparable;Ljava/lang/Comparable;Ljava/lang/Comparable;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineInRange (Ljava/lang/String;Ljava/util/function/Supplier;Ljava/lang/Comparable;Ljava/lang/Comparable;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineInRange (Ljava/util/List;Ljava/util/function/Supplier;Ljava/lang/Comparable;Ljava/lang/Comparable;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineInList (Ljava/lang/String;Ljava/lang/Object;Ljava/util/Collection;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineInList (Ljava/lang/String;Ljava/util/function/Supplier;Ljava/util/Collection;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineInList (Ljava/util/List;Ljava/lang/Object;Ljava/util/Collection;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineInList (Ljava/util/List;Ljava/util/function/Supplier;Ljava/util/Collection;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineList (Ljava/lang/String;Ljava/util/List;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineList (Ljava/lang/String;Ljava/util/function/Supplier;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineList (Ljava/util/List;Ljava/util/List;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineList (Ljava/util/List;Ljava/util/function/Supplier;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineListAllowEmpty (Ljava/lang/String;Ljava/util/List;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineListAllowEmpty (Ljava/lang/String;Ljava/util/function/Supplier;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineListAllowEmpty (Ljava/util/List;Ljava/util/List;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineListAllowEmpty (Ljava/util/List;Ljava/util/function/Supplier;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$ConfigValue;
            defineEnum (Ljava/lang/String;Ljava/lang/Enum;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/lang/Enum;Lcom/electronwill/nightconfig/core/EnumGetMethod;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/lang/Enum;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/lang/Enum;Lcom/electronwill/nightconfig/core/EnumGetMethod;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/lang/Enum;[Ljava/lang/Enum;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/lang/Enum;Lcom/electronwill/nightconfig/core/EnumGetMethod;[Ljava/lang/Enum;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/lang/Enum;[Ljava/lang/Enum;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/lang/Enum;Lcom/electronwill/nightconfig/core/EnumGetMethod;[Ljava/lang/Enum;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/lang/Enum;Ljava/util/Collection;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/lang/Enum;Lcom/electronwill/nightconfig/core/EnumGetMethod;Ljava/util/Collection;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/lang/Enum;Ljava/util/Collection;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/lang/Enum;Lcom/electronwill/nightconfig/core/EnumGetMethod;Ljava/util/Collection;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/lang/Enum;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/lang/Enum;Lcom/electronwill/nightconfig/core/EnumGetMethod;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/lang/Enum;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/lang/Enum;Lcom/electronwill/nightconfig/core/EnumGetMethod;Ljava/util/function/Predicate;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/util/function/Supplier;Ljava/util/function/Predicate;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/lang/String;Ljava/util/function/Supplier;Lcom/electronwill/nightconfig/core/EnumGetMethod;Ljava/util/function/Predicate;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/util/function/Supplier;Ljava/util/function/Predicate;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            defineEnum (Ljava/util/List;Ljava/util/function/Supplier;Lcom/electronwill/nightconfig/core/EnumGetMethod;Ljava/util/function/Predicate;Ljava/lang/Class;)Lnet/minecraftforge/common/ForgeConfigSpec$EnumValue;
            define (Ljava/lang/String;Z)Lnet/minecraftforge/common/ForgeConfigSpec$BooleanValue;
            define (Ljava/util/List;Z)Lnet/minecraftforge/common/ForgeConfigSpec$BooleanValue;
            define (Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/minecraftforge/common/ForgeConfigSpec$BooleanValue;
            define (Ljava/util/List;Ljava/util/function/Supplier;)Lnet/minecraftforge/common/ForgeConfigSpec$BooleanValue;
            defineInRange (Ljava/lang/String;DDD)Lnet/minecraftforge/common/ForgeConfigSpec$DoubleValue;
            defineInRange (Ljava/util/List;DDD)Lnet/minecraftforge/common/ForgeConfigSpec$DoubleValue;
            defineInRange (Ljava/lang/String;Ljava/util/function/Supplier;DD)Lnet/minecraftforge/common/ForgeConfigSpec$DoubleValue;
            defineInRange (Ljava/util/List;Ljava/util/function/Supplier;DD)Lnet/minecraftforge/common/ForgeConfigSpec$DoubleValue;
            defineInRange (Ljava/lang/String;III)Lnet/minecraftforge/common/ForgeConfigSpec$IntValue;
            defineInRange (Ljava/util/List;III)Lnet/minecraftforge/common/ForgeConfigSpec$IntValue;
            defineInRange (Ljava/lang/String;Ljava/util/function/Supplier;II)Lnet/minecraftforge/common/ForgeConfigSpec$IntValue;
            defineInRange (Ljava/util/List;Ljava/util/function/Supplier;II)Lnet/minecraftforge/common/ForgeConfigSpec$IntValue;
            defineInRange (Ljava/lang/String;JJJ)Lnet/minecraftforge/common/ForgeConfigSpec$LongValue;
            defineInRange (Ljava/util/List;JJJ)Lnet/minecraftforge/common/ForgeConfigSpec$LongValue;
            defineInRange (Ljava/lang/String;Ljava/util/function/Supplier;JJ)Lnet/minecraftforge/common/ForgeConfigSpec$LongValue;
            defineInRange (Ljava/util/List;Ljava/util/function/Supplier;JJ)Lnet/minecraftforge/common/ForgeConfigSpec$LongValue;
            comment (Ljava/lang/String;)Lnet/minecraftforge/common/ForgeConfigSpec$Builder;
            comment ([Ljava/lang/String;)Lnet/minecraftforge/common/ForgeConfigSpec$Builder;
            translation (Ljava/lang/String;)Lnet/minecraftforge/common/ForgeConfigSpec$Builder;
            worldRestart ()Lnet/minecraftforge/common/ForgeConfigSpec$Builder;
            push (Ljava/lang/String;)Lnet/minecraftforge/common/ForgeConfigSpec$Builder;
            push (Ljava/util/List;)Lnet/minecraftforge/common/ForgeConfigSpec$Builder;
            pop ()Lnet/minecraftforge/common/ForgeConfigSpec$Builder;
            pop (I)Lnet/minecraftforge/common/ForgeConfigSpec$Builder;
            configure (Ljava/util/function/Function;)Lorg/apache/commons/lang3/tuple/Pair;
            build ()Lnet/minecraftforge/common/ForgeConfigSpec;
            """;

    private enum Mode {
        OFF,
        ON,
        AUTO
    }

    private ForgeConfigSpec.Builder newBuilder() {
        return new ForgeConfigSpec.Builder();
    }

    // ------------------------------------------------------------------ 成员面

    private static List<String> declaredPublicMethods() throws IOException {
        List<String> declared = new ArrayList<>();
        ClassReader reader = new ClassReader(ForgeConfigSpec.Builder.class.getName());
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                if ((access & Opcodes.ACC_PUBLIC) != 0 && !name.startsWith("<")) {
                    declared.add(name + " " + descriptor);
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return declared;
    }

    @Test
    void everyUpstreamBuilderMemberExistsInOurCompiledBytecode() throws IOException {
        List<String> declared = declaredPublicMethods();
        List<String> missing = new ArrayList<>();
        for (String member : UPSTREAM_MEMBERS.strip().split("\n")) {
            String key = member.strip();
            if (!declared.contains(key)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(),
                "上游有、我们的字节码里没有（或描述符擦得不一样）：\n" + String.join("\n", missing));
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

        Supplier<String> supplier3 = () -> "a";
        Supplier<String> supplier4 = () -> "z";
        assertEquals("b", builder.defineInRange("s1", "b", "a", "c", String.class).get());
        assertEquals("c", builder.defineInRange(List.of("s2"), "c", "a", "d", String.class).get());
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
        java.util.Collection<String> allowed = List.of("a", "b");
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
        assertEquals(Mode.ON, value.resolve("on"), "缺省取值方式是 NAME_IGNORECASE，大小写不算差异");
        assertThrows(IllegalArgumentException.class, () -> value.resolve(0),
                "NAME_IGNORECASE 不认序号；要按序号取必须显式声明 ORDINAL_OR_NAME");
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
