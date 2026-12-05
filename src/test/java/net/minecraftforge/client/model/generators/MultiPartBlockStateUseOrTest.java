package net.minecraftforge.client.model.generators;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collection;
import java.util.List;
import net.minecraft.class_2248;
import net.minecraft.class_2680;
import net.minecraft.class_2769;
import net.minecraft.class_2960;
import org.junit.jupiter.api.Test;

/**
 * {@code MultiPartBlockStateBuilder} 的条件序列化：{@code useOr} 决定同一批条件写成 AND 还是 {@code OR}。
 *
 * <p>为什么这条判据必须有用例：{@code useOr} 此前是**只写不读**的字段（setter 在、读它的序列化端不在），
 * 也就是说模组调用 {@code useOr()} 与不调用，能拿到的结果没有区别——一条静默错的判据，而日志、
 * 退出码、缺口台账上什么都看不出来。
 *
 * <p>两种形态都钉：只钉 OR 那一支的话，AND 分支（默认路径）可以随便坏而用例照样绿；只钉 AND 则
 * {@code useOr} 退回成没人读的字段，正是这次要修的那个缺陷。
 */
class MultiPartBlockStateUseOrTest {

    private static final class_2769<String> FACING = property("facing", "north", "south");
    private static final class_2769<String> OPEN = property("open", "true", "false");
    private static final class_2248 BLOCK = block(FACING, OPEN);

    /** 默认（不调 {@code useOr()}）：同一段的多个条件写成同一个 when 对象（AND）。 */
    @Test
    void conditionsWithoutUseOrAreWrittenAsOneAndObject() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        MultiPartBlockStateBuilder.PartBuilder part = startPart(builder, "minecraft:block/crate");

        part.condition(FACING, "north").condition(OPEN, "true");

        assertEquals(
                json("""
                {"multipart":[{"when":{"facing":"north","open":"true"},
                               "apply":{"model":"minecraft:block/crate"}}]}
                """),
                builder.toJson(),
                "默认语义是「全部条件成立」：两个属性必须落在同一个 when 对象里");
    }

    /** {@code useOr()}：同一批条件改写成 {@code "when": {"OR": […]}}，每个属性一条。 */
    @Test
    void useOrIsWrittenAsAnOrArrayOfTheSameConditions() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        MultiPartBlockStateBuilder.PartBuilder part = startPart(builder, "minecraft:block/crate");

        part.useOr().condition(FACING, "north").condition(OPEN, "true");

        assertEquals(
                json("""
                {"multipart":[{"when":{"OR":[{"facing":"north"},{"open":"true"}]},
                               "apply":{"model":"minecraft:block/crate"}}]}
                """),
                builder.toJson(),
                "useOr 为真时「任一成立即应用」：两条条件必须分别进 OR 数组，而不是并进同一个对象");
    }

    /** 没有条件就不写 {@code when}：写成空对象会被 MC 判成非法状态文件。 */
    @Test
    void aPartWithoutConditionsHasNoWhenKeyAtAll() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        startPart(builder, "minecraft:block/crate");

        assertEquals(
                json("""
                {"multipart":[{"apply":{"model":"minecraft:block/crate"}}]}
                """),
                builder.toJson(),
                "无条件 = 恒应用：when 整个不出现");
    }

    /** 非默认的旋转与 uvlock 要写出来，默认值不写（上游只写非默认项）。 */
    @Test
    void nonDefaultRotationAndUvLockAreWrittenAndDefaultsAreOmitted() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        ConfiguredModel.Builder models = builder.part();
        models.modelFile(model("minecraft:block/crate")).rotationY(90).uvLock(true);
        cast(models.addModel());

        assertEquals(
                json("""
                {"multipart":[{"apply":{"model":"minecraft:block/crate","y":90,"uvlock":true}}]}
                """),
                builder.toJson(),
                "非默认的 y 与 uvlock 必须写出，否则模型朝向与模组声明的不同");
    }

    /**
     * {@code addModel()} 交回来的必须是<b>那一段本身</b>：模组字节码里紧接着一条
     * {@code checkcast MultiPartBlockStateBuilder$PartBuilder}，交别的对象会在模组侧抛
     * {@code ClassCastException}（而栈里看不出是我们交错了东西）。
     */
    @Test
    void addModelHandsBackThePartItselfSoTheModsCheckcastHolds() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        ConfiguredModel.Builder models = builder.part();
        models.modelFile(model("minecraft:block/crate"));

        Object handedBack = models.addModel();

        assertTrue(handedBack instanceof MultiPartBlockStateBuilder.PartBuilder,
                "addModel() 必须交出 PartBuilder，模组下一句就是 checkcast PartBuilder: "
                        + handedBack.getClass().getName());
        MultiPartBlockStateBuilder.PartBuilder part = cast(handedBack);
        assertSame(builder, part.end(), "这一段交回的宿主必须还是同一个 builder");
        assertEquals(1, builder.toJson().getAsJsonArray("multipart").size(),
                "落定一次就应当只有一段");
    }

    /** 一段模型都没落定就写 json：拒绝，不许交一份 {@code {"multipart":[]}}（方块会渲染成空气）。 */
    @Test
    void writingJsonWithoutAnyPartRefusesInsteadOfEmittingAnEmptyMultipart() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        builder.part();

        IllegalStateException refused = assertThrows(IllegalStateException.class, builder::toJson);

        assertTrue(refused.getMessage().contains("multipart"),
                "拒绝理由要点名是 multipart 那一份空状态: " + refused.getMessage());
    }

    // ------------------------------------------------------------ 夹具

    /** 模组那一侧的调用形态：{@code part()} → {@code modelFile(...)} → {@code addModel()} → {@code checkcast}。 */
    private static MultiPartBlockStateBuilder.PartBuilder startPart(
            MultiPartBlockStateBuilder builder, String modelId) {
        ConfiguredModel.Builder models = builder.part();
        models.modelFile(model(modelId));
        return cast(models.addModel());
    }

    private static MultiPartBlockStateBuilder.PartBuilder cast(Object handedBack) {
        return (MultiPartBlockStateBuilder.PartBuilder) handedBack;
    }

    private static ModelFile model(String id) {
        return new ModelFile.UncheckedModelFile(new class_2960(id));
    }

    private static class_2248 block(class_2769<?>... properties) {
        return new class_2248(new class_2680(List.of(properties)));
    }

    private static class_2769<String> property(String name, String... values) {
        List<String> allowed = List.of(values);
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
                return allowed;
            }

            @Override
            public String toString() {
                return name;
            }
        };
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }
}
