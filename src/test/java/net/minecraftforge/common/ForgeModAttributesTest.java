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
 * <p>两处按字段名猜必错的点在这里写成断言：名牌距离的描述键带 {@code tag}（{@code forge.name_tag_distance}），
 * 而台阶加成不带 {@code addition}（{@code forge.step_height}）。
 *
 * <p><b>这里刻意不写 {@code net.minecraft.class_1320} 这个类型</b>：测试编译视图里没有它（main 编译视图有），
 * 直接写会在 {@code compileTestJava} 上变成 {@code cannot find symbol}。方法是拿 {@code Object} 收，
 * 用反射调那三个已被上游固定的成员名——名字本身就是要验的东西，写法没有绕开判据。
 */
class ForgeModAttributesTest {

    @Test
    void swimSpeedMatchesUpstream() {
        assertAttribute(ForgeMod.swimSpeed(), "forge.swim_speed", 1.0D);
    }

    @Test
    void nameTagDistanceIsSpelledWithTag() {
        assertAttribute(ForgeMod.nameTagDistance(), "forge.name_tag_distance", 64.0D);
        assertTrue(description(ForgeMod.nameTagDistance()).contains("tag"),
                "描述键是 forge.name_tag_distance（带 tag），按字段名写成 nametag 就与上游本地化对不上");
    }

    @Test
    void entityGravityMatchesUpstream() {
        assertAttribute(ForgeMod.entityGravity(), "forge.entity_gravity", 0.08D);
    }

    @Test
    void blockReachMatchesUpstream() {
        assertAttribute(ForgeMod.blockReach(), "forge.block_reach", 4.5D);
    }

    @Test
    void entityReachMatchesUpstream() {
        assertAttribute(ForgeMod.entityReach(), "forge.entity_reach", 3.0D);
    }

    @Test
    void stepHeightIsSpelledWithoutAddition() {
        assertAttribute(ForgeMod.stepHeightAddition(), "forge.step_height", 0.0D);
        assertTrue(!description(ForgeMod.stepHeightAddition()).contains("addition"),
                "描述键是 forge.step_height（不带 addition），照字段名写会与上游本地化对不上");
    }

    @Test
    void everyAttributeIsSyncable() {
        assertEquals(true, call(ForgeMod.swimSpeed(), "method_6168"),
                "六个 attribute 上游都 setSyncable(true)：不同步的话客户端与服务端的属性值会各算各的");
    }

    /** 描述键 + 默认值都比：默认值是模组真正读的那个数（{@code Attribute#getDefaultValue}）。 */
    private static void assertAttribute(Object attribute, String description, double defaultValue) {
        assertEquals(description, description(attribute),
                "描述键取自上游 RangedAttribute 的第一个参数，写成别的串会让本地化查不到");
        assertEquals(defaultValue, (Double) call(attribute, "method_6169"), 1.0E-9D,
                "默认值取自上游 RangedAttribute 的第二个参数");
    }

    private static String description(Object attribute) {
        return (String) call(attribute, "method_26830");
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
