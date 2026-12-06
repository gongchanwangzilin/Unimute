package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code getRaw} 是<b>继承来的</b>，不是我们自己写的——这条用例钉的就是继承这一步真的接上了。
 *
 * <p>上游 {@code ForgeConfigSpec extends UnmodifiableConfigWrapper<UnmodifiableConfig>}，
 * {@code getRaw(String)}（键按 {@code .} 切段）与 {@code getRaw(List)} 由父类提供。矩阵闸门查出的缺口正是这两条：
 * 我们的垫片当时没有父类，两个名字在运行期都解析不到。
 *
 * <p><b>为什么全走反射</b>：{@code src/test} 的 classpath 里没有 nightconfig（它是主源的 {@code compileOnly}），
 * 直接写 {@code UnmodifiableConfigWrapper}/{@code UnmodifiableConfig} 这两类在上面编译不过。
 * 反射在这里不是回避——被测的恰恰是「运行期这些名字解析得到」，用反射调它们与模组字节码调用是同一个解析路径。
 */
class ForgeConfigSpecGetRawTest {

    private static Object call(Object target, String name, Class<?> parameter, Object argument) throws Exception {
        Method method = ForgeConfigSpec.class.getMethod(name, parameter);
        return method.invoke(target, argument);
    }

    @Test
    void specInheritsTheWrapperSoGetRawComesFromTheParent() {
        assertEquals("com.electronwill.nightconfig.core.utils.UnmodifiableConfigWrapper",
                ForgeConfigSpec.class.getSuperclass().getName(),
                "上游是 extends UnmodifiableConfigWrapper<UnmodifiableConfig>；没有父类时 getRaw 一族整族解析不到");
    }

    @Test
    void bothGetRawOverloadsAnswerTheDeclaredDefault() throws Exception {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.defineInRange("category.key", 7, 0, 10);
        ForgeConfigSpec spec = builder.build();

        Object byString = call(spec, "getRaw", String.class, "category.key");
        Object byPath = call(spec, "getRaw", List.class, List.of("category", "key"));

        assertEquals(7, ((Number) byString).intValue(), "字符串形态的键按 . 切段后应取到默认值");
        assertEquals(7, ((Number) byPath).intValue(), "路径形态直接取同一格");
        assertEquals(byString, byPath, "两种形态必须答同一个值——它们是同一个语义的两种入口");
    }

    @Test
    void absentPathIsNullNotAnException() throws Exception {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.defineInRange("category.key", 7, 0, 10);
        ForgeConfigSpec spec = builder.build();

        assertNull(call(spec, "getRaw", String.class, "category.missing"),
                "上游对缺席路径给 null；这里也不许改成抛异常");
        assertNull(call(spec, "getRaw", String.class, "nothing"), "连第一段都不存在时同样是 null");
    }

    @Test
    void valueContainerCountsEveryDeclaredPath() throws Exception {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.defineInRange("a.one", 1, 0, 5);
        builder.defineInRange("b.two", 2, 0, 5);
        ForgeConfigSpec spec = builder.build();

        assertEquals(2, spec.size(), "容器里应有两条路径");

        Object values = ForgeConfigSpec.class.getMethod("getSpec").invoke(spec);
        Object containerSize = values.getClass().getMethod("size").invoke(values);
        assertEquals(2, ((Number) containerSize).intValue(), "getSpec() 返回的就是那份容器，数目必须一致");
    }
}
