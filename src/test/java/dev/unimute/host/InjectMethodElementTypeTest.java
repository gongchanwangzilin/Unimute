package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * 垫片 {@code @Inject#method} 的元素类型必须是 {@code String[]}。
 *
 * <p>为什么钉这个类型而不是「能编译就行」：上游 mixin 0.8.5 的原文是
 * {@code method ()[Ljava/lang/String;}。模组用多目标写法 {@code @Inject(method = {"a","b"})} 时，
 * 注解值在字节里是**数组**；我们声明成单体 {@code String} 的话，类型与值对不上——
 * 这正是审计 D 抓到的那条 HIGH（编译期成立、链接期不成立）。
 *
 * <p>单体写法 {@code @Inject(method = "a")} 在数组类型下依然合法（单元素数组），
 * 所以这条改完不需要保留两套声明，下面的默认值断言也顺带说明「不写 method」是空数组而不是空串。
 */
class InjectMethodElementTypeTest {

    @Test
    void theMethodElementIsAStringArray() throws NoSuchMethodException {
        Method element = Inject.class.getDeclaredMethod("method");

        assertEquals(
                String[].class,
                element.getReturnType(),
                "上游是 method ()[Ljava/lang/String;——改成单体 String 就与多目标写法对不上，"
                        + "而症状是运行期「一个目标都没注入」，不是编译错");
    }

    @Test
    void theDefaultIsAnEmptyArrayNotAnEmptyString() throws NoSuchMethodException {
        Object fallback = Inject.class.getDeclaredMethod("method").getDefaultValue();

        assertArrayEquals(
                new String[0],
                (String[]) fallback,
                "不写 method 时应当是空数组：下游按「有几个目标」判断，空串会被当成一个空名字的目标");
    }
}
