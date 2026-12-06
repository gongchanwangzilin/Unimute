package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.utils.UnmodifiableConfigWrapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code getRaw} 是<b>继承来的</b>，不是我们自己写的——这条用例钉的就是继承这一步真的接上了。
 *
 * <p>上游 {@code ForgeConfigSpec extends UnmodifiableConfigWrapper<UnmodifiableConfig>}，
 * {@code getRaw(String)}（键按 {@code .} 切段）与 {@code getRaw(List)} 由父类提供。矩阵闸门查出的缺口正是这两条：
 * 我们的垫片当时没有父类，两个名字在运行期都解析不到。所以断言分三层：
 * 继承关系在（{@code UnmodifiableConfigWrapper} 是父类）、两种 {@code getRaw} 形态都能取到声明时的默认值、
 * 没有声明过的路径给 {@code null}（上游语义：缺席就是 null，不是抛）。
 */
class ForgeConfigSpecGetRawTest {

    @Test
    void specInheritsTheWrapperSoGetRawComesFromTheParent() {
        assertTrue(UnmodifiableConfigWrapper.class.isAssignableFrom(ForgeConfigSpec.class),
                "上游是 extends UnmodifiableConfigWrapper<UnmodifiableConfig>；没有父类时 getRaw 一族整族解析不到");
        assertTrue(UnmodifiableConfig.class.isAssignableFrom(ForgeConfigSpec.class),
                "spec 本身必须也是一个 UnmodifiableConfig，模组会把它当只读配置传出去");
    }

    @Test
    void bothGetRawOverloadsAnswerTheDeclaredDefault() {
        ForgeConfigSpec spec = new ForgeConfigSpec.Builder()
                .defineInRange("category.key", 7, 0, 10)
                .build();

        Object byString = spec.getRaw("category.key");
        Object byPath = spec.getRaw(List.of("category", "key"));

        assertEquals(Integer.valueOf(7), byString, "字符串形态的键按 . 切段后应取到默认值");
        assertEquals(Integer.valueOf(7), byPath, "路径形态直接取同一格");
        assertEquals(byString, byPath, "两种形态必须答同一个值——它们是同一个语义的两种入口");
    }

    @Test
    void absentPathIsNullNotAnException() {
        ForgeConfigSpec spec = new ForgeConfigSpec.Builder().defineInRange("category.key", 7, 0, 10).build();

        assertNull(spec.getRaw("category.missing"), "上游对缺席路径给 null；这里也不许改成抛异常");
        assertNull(spec.getRaw("nothing"), "连第一段都不存在时同样是 null");
    }

    @Test
    void valueContainerCountsEveryDeclaredPath() {
        ForgeConfigSpec spec = new ForgeConfigSpec.Builder()
                .defineInRange("a.one", 1, 0, 5)
                .defineInRange("b.two", 2, 0, 5)
                .build();

        assertEquals(2, spec.size(), "容器里应有两条路径");
        assertEquals(2, spec.getSpec().size(), "getSpec() 返回的就是那份容器，数目必须一致");
    }
}
