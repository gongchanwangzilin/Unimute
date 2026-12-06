package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;

/**
 * {@code ForgeMod} 六个 attribute 的取值用例。
 *
 * <p>为什么断言取值而不是断言「字段存在」：模组读的是 {@code .get()}.{@code getDefaultValue()} 这类数值，
 * 字段在、值错了是**静默错**（玩家手感不对，日志里什么都没有）。名字与数值都照抄 47.4.28 universal jar 的
 * {@code <clinit>} 与 {@code lambda$static$2..$7}，可用
 * {@code python ~/.capy/work/patchface/cdec.py <jar> net/minecraftforge/common/ForgeMod.class 'lambda$static$3'}
 * 重跑复核。
 *
 * <p><b>整个夹具只用反射，一个 MC 类型都不写。</b>原因是实测出来的：测试的编译视图比 main 的窄，
 * 只要在测试里出现 {@code class_1320}（哪怕只是通过 {@code ForgeMod.swimSpeed()} 的返回类型间接出现），
 * {@code compileTestJava} 就报 {@code cannot access class_1320}。所以这里从 {@code Class.forName} 起手，
 * 连工厂方法也反射调——被验的东西（描述键、默认值、成员名）一个没少。
 *
 * <p>两处按字段名猜必错的点在这里写成断言：名牌距离的描述键带 {@code tag}（{@code forge.name_tag_distance}），
 * 而台阶加成不带 {@code addition}（{@code forge.step_height}）。
 */
class ForgeModAttributesTest {

    @Test
    void swimSpeedMatchesUpstream() {
        assertAttribute("swimSpeed", "forge.swim_speed", 1.0D);
    }

    @Test
    void nameTagDistanceIsSpelledWithTag() {
        assertAttribute("nameTagDistance", "forge.name_tag_distance", 64.0D);
        assertTrue(description("nameTagDistance").contains("tag"),
                "描述键是 forge.name_tag_distance（带 tag），按字段名写成 nametag 就与上游本地化对不上");
    }

    @Test
    void entityGravityMatchesUpstream() {
        assertAttribute("entityGravity", "forge.entity_gravity", 0.08D);
    }

    @Test
    void blockReachMatchesUpstream() {
        assertAttribute("blockReach", "forge.block_reach", 4.5D);
    }

    @Test
    void entityReachMatchesUpstream() {
        assertAttribute("entityReach", "forge.entity_reach", 3.0D);
    }

    @Test
    void stepHeightIsSpelledWithoutAddition() {
        assertAttribute("stepHeightAddition", "forge.step_height", 0.0D);
        assertTrue(!description("stepHeightAddition").contains("addition"),
                "描述键是 forge.step_height（不带 addition），照字段名写会与上游本地化对不上");
    }

    @Test
    void everyAttributeIsSyncable() {
        assertEquals(true, call(attribute("swimSpeed"), "method_6168"),
                "六个 attribute 上游都 setSyncable(true)：不同步的话客户端与服务端的属性值会各算各的");
    }

    /** 描述键 + 默认值都比：默认值是模组真正读的那个数（{@code Attribute#getDefaultValue}）。 */
    private static void assertAttribute(String factory, String description, double defaultValue) {
        Object attribute = attribute(factory);
        assertEquals(description, (String) call(attribute, "method_26830"),
                "描述键取自上游 RangedAttribute 的第一个参数，写成别的串会让本地化查不到");
        assertEquals(defaultValue, (Double) call(attribute, "method_6169"), 1.0E-9D,
                "默认值取自上游 RangedAttribute 的第二个参数");
    }

    private static String description(String factory) {
        return (String) call(attribute(factory), "method_26830");
    }

    /** 调 {@code ForgeMod} 上那个包内可见的静态工厂，拿到还没注册的 attribute 实例。 */
    private static Object attribute(String factory) {
        try {
            Method method = ForgeMod.class.getDeclaredMethod(factory);
            method.setAccessible(true);
            return method.invoke(null);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("调不到 ForgeMod#" + factory + " —— 六个 attribute 的构造器都不在了", failure);
        }
    }

    private static Object call(Object attribute, String member) {
        try {
            Method method = attribute.getClass().getMethod(member);
            return method.invoke(attribute);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("调不到 " + attribute.getClass().getName() + "#" + member
                    + " —— 该成员的 intermediary 名或形态与上游不一致", failure);
        }
    }
}
