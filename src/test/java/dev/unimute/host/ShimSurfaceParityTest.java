package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.security.CodeSource;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * 夹具看到的 {@code @Mixin}/{@code @Inject}/{@code @Overwrite} **必须是产品那一份垫片**。
 *
 * <p><b>为什么需要这条。</b>{@code src/test/java} 下曾有三份同名影子（{@code org/spongepowered/asm/mixin/**}）
 * 与一份 {@code net/fabricmc/api/ModInitializer}，各自声明自己的元素面：影子 {@code @Inject} 是
 * {@code String[] method()}，产品垫片是 {@code String method()}，影子没有 {@code cancellable()}。
 * 于是夹具编得过、产品那条形状却编不过——L4 的 {@code RetMixins} 就撞在这上面（四处
 * {@code cannot find symbol: method cancellable()}）。同 FQN 两份声明，测试验的是一条产品不存在的形状，
 * 与「测试走 A、产品走 B」是同一族缺陷。
 *
 * <p><b>处置是退役影子，不是把影子补齐。</b>补齐只是让两份继续分叉（下一次谁改一边就又错开），
 * 而且注解的元素形制是**字节码形状**的一部分：夹具用 {@code String[]} 写、产品按 {@code String} 读，
 * 假绿就是这么来的。产品垫片已在测试编译路径上，夹具直接用，分叉面归零。
 *
 * <p>本类做的两件事：①证明解析得到的不是影子（与产品类同一个 code source）；②把产品垫片的元素面钉住，
 * 后来者要加元素就在这里加一行——夹具作者照着它写，不会再撞第二堵墙。
 */
class ShimSurfaceParityTest {

    /** 类与其声明的方法名 → 返回类型（数组记成 {@code Type[]}）。注解元素只靠名字与类型定形。 */
    private static Map<String, String> elementsOf(Class<?> annotation) {
        Map<String, String> elements = new TreeMap<>();
        for (Method method : annotation.getDeclaredMethods()) {
            elements.put(method.getName(),
                    method.getReturnType().isArray()
                            ? method.getReturnType().getComponentType().getSimpleName() + "[]"
                            : method.getReturnType().getSimpleName());
        }
        return elements;
    }

    private static Map<String, String> expected(String... nameAndTypePairs) {
        Map<String, String> elements = new LinkedHashMap<>();
        for (int i = 0; i < nameAndTypePairs.length; i += 2) {
            elements.put(nameAndTypePairs[i], nameAndTypePairs[i + 1]);
        }
        return new TreeMap<>(elements);
    }

    @Test
    void mixinAnnotationsResolveToTheProductShimNotATestShadow() {
        // 产品侧一个只在 main 存在的类：拿它的 code source 当「产品那一份」的锚。
        CodeSource product = InjectionWiring.class.getProtectionDomain().getCodeSource();
        for (Class<?> shim : new Class<?>[] {Mixin.class, Overwrite.class, Inject.class, At.class}) {
            CodeSource actual = shim.getProtectionDomain().getCodeSource();
            assertEquals(product.getLocation(), actual.getLocation(),
                    () -> shim.getName() + " 解析到了 " + actual.getLocation()
                            + "，而产品垫片在 " + product.getLocation()
                            + "：src/test 下又出现了同名影子，夹具验的将是一条产品不存在的形状");
        }
    }

    @Test
    void injectShimDeclaresTheShapeFixturesWrite() {
        assertEquals(expected(
                        "method", "String[]",
                        "at", "At",
                        "cancellable", "boolean"),
                elementsOf(Inject.class),
                "@Inject 的元素面变了：method 必须是 **String[]**（上游 mixin 0.8.5 是 ()[Ljava/lang/String;）；写成单体 String 会让 @Inject(method={\"a\",\"b\"}) 的多目标在运行期全丢，cancellable 必须在"
                        + "——模组的处理器要靠它调 ci.cancel()，夹具写不出这个元素就只能验半条路");
    }

    @Test
    void overwriteAndMixinKeepTheirUpstreamElementSurface() {
        assertEquals(expected(
                        "constraints", "String",
                        "aliases", "String[]",
                        "remap", "boolean"),
                elementsOf(Overwrite.class), "@Overwrite 的元素面必须与上游 0.8.5 一致");
        assertEquals(expected(
                        "value", "Class[]",
                        "targets", "String[]"),
                elementsOf(Mixin.class), "@Mixin 的元素面必须与上游 0.8.5 一致");
        assertTrue(Arrays.stream(Inject.class.getDeclaredMethods()).anyMatch(m -> "at".equals(m.getName())),
                "@Inject 的 at 元素缺了，夹具就没法表达「注入点零匹配」这类形态");
    }
}
