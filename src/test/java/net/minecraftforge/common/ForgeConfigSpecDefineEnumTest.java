package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.EnumGetMethod;

import org.junit.jupiter.api.Test;

/**
 * 真机 r25 的卡点：女仆的 INIT 构造器调
 * {@code ForgeConfigSpec$Builder#defineEnum(String, Enum, EnumGetMethod)}，我们缺这条成员。
 *
 * <p>这里证明三件事：①这条重载能被模组那样调到并返回 {@code EnumValue}；
 * ②**返回的对象能取回枚举值**（Captain 要求的用例）；③声明时传入的取值方式能被读回，
 * 且 {@link EnumGetMethod} 这个运行期类型是真能用的（不是只有签名）。
 */
class ForgeConfigSpecDefineEnumTest {

    private enum Mode {
        OFF,
        ON,
        AUTO
    }

    private ForgeConfigSpec.Builder newBuilder() {
        return new ForgeConfigSpec.Builder();
    }

    @Test
    void threeArgOverloadReturnsAValueThatCarriesTheDeclaredDefault() {
        ForgeConfigSpec.EnumValue<Mode> value =
                newBuilder().defineEnum("mode", Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME);

        assertNotNull(value, "defineEnum 必须返回 EnumValue，模组的赋值语句就依赖它");
        assertEquals(Mode.AUTO, value.get(), "取值路径必须返回声明时的默认值");
        assertEquals(Mode.AUTO, value.getDefault());
    }

    @Test
    void declaredConverterAndTypeAreReadableBack() {
        ForgeConfigSpec.EnumValue<Mode> value =
                newBuilder().defineEnum("mode", Mode.ON, EnumGetMethod.NAME_IGNORECASE);

        assertEquals(EnumGetMethod.NAME_IGNORECASE, value.getConverter(),
                "声明时给了取值方式，读回必须一致（不许存了不读成 null）");
        assertEquals(Mode.class, value.getClazz());
    }

    @Test
    void twoArgOverloadDefaultsToNameIgnoreCaseLookup() {
        ForgeConfigSpec.EnumValue<Mode> value = newBuilder().defineEnum("mode", Mode.OFF);
        // 依据上游字节码：minecraftforge-universal-1.20.1-47.4.28.jar 的
        // ForgeConfigSpec$Builder#defineEnum(String, Enum) 把白名单交给集合重载，
        // 而集合重载把 converter 缺省成 NAME_IGNORECASE（不是 NAME）。断言原先钉的是旧口径。
        assertEquals(EnumGetMethod.NAME_IGNORECASE, value.getConverter());
        assertEquals(Mode.OFF, value.get());
    }

    @Test
    void enumGetMethodResolvesNamesAndOrdinalsPerItsSpec() {
        assertEquals(Mode.ON, EnumGetMethod.NAME.get("ON", Mode.class));
        assertEquals(Mode.ON, EnumGetMethod.NAME_IGNORECASE.get("on", Mode.class));
        assertEquals(Mode.AUTO, EnumGetMethod.ORDINAL_OR_NAME.get(2, Mode.class));
        assertEquals(Mode.ON, EnumGetMethod.ORDINAL_OR_NAME.get("1", Mode.class));
        assertTrue(EnumGetMethod.NAME.validate("OFF", Mode.class));
        assertTrue(!EnumGetMethod.NAME.validate("off", Mode.class), "NAME 区分大小写");
        assertTrue(!EnumGetMethod.NAME.validate(99, Mode.class), "NAME 不接受序号");
    }

    @Test
    void unknownValueThrowsInsteadOfReturningNull() {
        IllegalArgumentException thrown =
                assertThrows(IllegalArgumentException.class, () -> EnumGetMethod.NAME.get("nope", Mode.class));
        assertTrue(String.valueOf(thrown.getMessage()).contains("nope"),
                "消息要带原始值，否则玩家读不出配置里写错了什么：" + thrown.getMessage());
    }
}
