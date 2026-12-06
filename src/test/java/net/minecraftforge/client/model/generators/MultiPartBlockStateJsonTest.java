package net.minecraftforge.client.model.generators;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collection;
import java.util.List;
import net.minecraft.class_2248;
import net.minecraft.class_2689;
import net.minecraft.class_2769;
import net.minecraft.class_2960;
import org.junit.jupiter.api.Test;

/**
 * {@code MultiPartBlockStateBuilder#toJson()} 的两种输出形态：{@code useOr} 决定同一批条件是 AND 还是
 * {@code OR}，以及值与模型名的**来源**。
 *
 * <p>为什么这两条必须分开钉：{@code useOr} 此前只写不读，于是「调它」与「不调」产出相同——那是静默错的
 * 判据（写出来的方块状态语义与模组声明的不一样，而日志上一行都没有）。只钉 OR 那一支，AND 分支（默认路径）
 * 可以随便坏而用例照样绿；只钉 AND 则 {@code useOr} 退回成没人读的字段。
 *
 * <p>另两条钉的是**来源**而不是结果：值必须是属性登记的名字（{@code Property#getName(T)}），
 * 不是 {@code toString()}；模型名必须来自 {@code ModelFile#getLocation()}。夹具故意让这两组值不相等，
 * 这样「拿错了来源」会当场红，而不是在一份看起来正常的 JSON 里过去。
 */
class MultiPartBlockStateJsonTest {

    /** 值名与 {@code toString()} 故意不同：拿错来源立刻红。 */
    private static final class_2769<String> FACING = property("facing", "FACING-TOSTRING");

    private static final class_2769<String> OPEN = property("open", "OPEN-TOSTRING");

    private static final class_2248 BLOCK = block(FACING, OPEN);

    private static final String MODEL_ID = "unimute:block/probe_model";

    /** 默认（不调 {@code useOr()}）：两个条件落在同一个 when 对象里（AND）。 */
    @Test
    void useOrFalseWritesTheSameConditionObject() {
        JsonObject json = jsonOf(withConditions(false));

        assertEquals(
                json("""
                {"multipart":[{"when":{"facing":"north","open":"true"},
                               "apply":{"model":"unimute:block/probe_model"}}]}
                """),
                json,
                "默认语义是「全部条件成立」：两个属性必须并进同一个 when 对象");
    }

    /** {@code useOr()}：同一批条件改写成 {@code {"OR":[…]}}，每个属性一条。 */
    @Test
    void useOrTrueWritesAnOrArray() {
        JsonObject json = jsonOf(withConditions(true));

        assertEquals(
                json("""
                {"multipart":[{"when":{"OR":[{"facing":"north"},{"open":"true"}]},
                               "apply":{"model":"unimute:block/probe_model"}}]}
                """),
                json,
                "useOr 为真时「任一成立即应用」：两条条件必须分别进 OR 数组");
    }

    /**
     * 值必须来自属性登记的写法（{@code method_11901} = {@code Property#getName(T)}），
     * 不是 {@code toString()}——后者是调试用的，写进状态文件的是 MC 读不出来的串。
     */
    @Test
    void conditionValuesComeFromThePropertyNameApiNotToString() {
        String rendered = jsonOf(withConditions(false)).toString();

        assertTrue(rendered.contains("\"facing\":\"north\""),
                "值必须是属性登记的写法（getName(T) 的返回），实际输出: " + rendered);
        assertFalse(rendered.contains("FACING-TOSTRING"),
                "值不许来自 toString()，实际输出: " + rendered);
        assertFalse(rendered.contains("\"facing\":[\"north\"]"),
                "单值写成标量，" + "实际输出: " + rendered);
    }

    /** 模型名必须来自 {@code ModelFile#getLocation()}，不是模组传进来的其他串。 */
    @Test
    void theModelNameComesFromTheModelFilesLocation() {
        ModelFile model = new ModelFile.UncheckedModelFile(new class_2960(MODEL_ID));
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        ConfiguredModel.Builder models = builder.part();
        models.modelFile(model);

        assertEquals(model.getLocation().toString(), MODEL_ID, "夹具自证：位置串就是这一个");
        Object handedBack = models.addModel();
        assertTrue(handedBack instanceof MultiPartBlockStateBuilder.PartBuilder, "落定必须交回这一段");

        JsonObject json = builder.toJson();
        String rendered = json.getAsJsonArray("multipart").get(0).getAsJsonObject()
                .getAsJsonObject("apply").get("model").getAsString();
        assertEquals(MODEL_ID, rendered, "apply.model 必须取 ModelFile#getLocation()");
    }

    // ------------------------------------------------------------ 夹具

    private static MultiPartBlockStateBuilder withConditions(boolean useOr) {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        ConfiguredModel.Builder models = builder.part();
        models.modelFile(new ModelFile.UncheckedModelFile(new class_2960(MODEL_ID)));
        MultiPartBlockStateBuilder.PartBuilder part =
                (MultiPartBlockStateBuilder.PartBuilder) models.addModel();
        if (useOr) {
            part.useOr();
        }
        return part.condition(FACING, "north").condition(OPEN, "true").end();
    }

    private static JsonObject jsonOf(MultiPartBlockStateBuilder builder) {
        return builder.toJson();
    }

    private static class_2248 block(class_2769<?>... properties) {
        return new class_2248(new class_2689(List.of(properties)));
    }

    /**
     * 一个属性：名字、值名、以及一个**故意不同**的 {@code toString()}——
     * 拿 {@code toString()} 当值名的实现会在 {@link #conditionValuesComeFromThePropertyNameApiNotToString} 红。
     */
    private static class_2769<String> property(String name, String debugToString) {
        return new class_2769<>() {
            @Override
            public String method_11899() {
                return name;
            }

            @Override
            public String method_11901(String value) {
                return value;
            }

            @Override
            public Collection<String> method_11898() {
                return List.of("north", "south", "true", "false");
            }

            @Override
            public String toString() {
                return debugToString;
            }
        };
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }
}
