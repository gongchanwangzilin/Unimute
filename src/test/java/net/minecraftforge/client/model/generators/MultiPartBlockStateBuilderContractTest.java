package net.minecraftforge.client.model.generators;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import net.minecraft.class_2248;
import net.minecraft.class_2680;
import net.minecraft.class_2769;
import net.minecraft.class_2960;
import org.junit.jupiter.api.Test;

/**
 * {@code MultiPartBlockStateBuilder} 的调用面与拒绝面：{@code part()} 交得出建造器、{@code addModel()}
 * 交回的是**这一段本身**（模组下一句就是 {@code checkcast PartBuilder}）、以及几处「不许静默」的拒绝。
 *
 * <p><b>为什么 json 形态不在这个文件里</b>：{@code toJson()} 的返回类型是 {@code com.google.gson.JsonObject}，
 * 而 gson 在 main 里是 {@code compileOnly}（{@code build.gradle:74}），既不在 test 的编译面也不在 test 的
 * 运行面。所以本文件只钉调用面与拒绝面；条件序列化的两种形态（AND / {@code OR}）需要
 * {@code testImplementation files('libs/gson-2.10.1.jar')} 一行才能进 CI——那属于 {@code build.gradle}，
 * 不是我这一栏能改的，已作为阻塞报给主导者。
 *
 * <p>唯一碰 {@code toJson()} 的地方走反射：只为验「一段都没有时它带原因拒绝」，
 * 那条拒绝发生在构造任何 json 之前，因此不需要 gson 在场。
 */
class MultiPartBlockStateBuilderContractTest {

    private static final class_2769<String> FACING = property("facing", "north", "south");
    private static final class_2769<String> OPEN = property("open", "true", "false");
    private static final class_2248 BLOCK = block(FACING, OPEN);

    /** {@code part()} 必须交上游那个建造器（此前它直接抛，模组的数据生成在这里就断链）。 */
    @Test
    void partHandsOutAConfiguredModelBuilder() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);

        ConfiguredModel.Builder models = builder.part();

        assertNotNull(models, "part() 必须交出一个可用的 ConfiguredModel.Builder");
    }

    /**
     * {@code addModel()} 交回的必须是<b>那一段本身</b>：模组字节码里紧接着一条
     * {@code checkcast MultiPartBlockStateBuilder$PartBuilder}，交别的对象会在模组侧抛 {@code ClassCastException}。
     */
    @Test
    void addModelHandsBackThePartItselfSoTheModsCheckcastHolds() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        ConfiguredModel.Builder models = builder.part();
        models.modelFile(model("minecraft:block/crate"));

        Object handedBack = models.addModel();

        MultiPartBlockStateBuilder.PartBuilder part =
                assertInstanceOf(MultiPartBlockStateBuilder.PartBuilder.class, handedBack,
                        "addModel() 必须交出 PartBuilder");
        assertSame(builder, part.end(), "这一段交回的宿主必须还是同一个 builder");
    }

    /** 没开段就落定：带原因拒绝（静默新建一段会让模型挂到条件为空的 part 上，而 json 看起来是正常的）。 */
    @Test
    void addModelWithoutAPartRefusesWithAReason() {
        ConfiguredModel.Builder standalone = ConfiguredModel.builder();
        standalone.modelFile(model("minecraft:block/crate"));

        IllegalStateException refused = assertThrows(IllegalStateException.class, standalone::addModel);

        assertTrue(refused.getMessage().contains("addModel"),
                "拒绝理由要点名是哪一步量错了: " + refused.getMessage());
    }

    /** {@code buildLast()} 之前必须有 {@code addModel()}：不许交 null 让调用方在下一句才炸。 */
    @Test
    void buildLastBeforeAddModelRefusesInsteadOfReturningNull() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        ConfiguredModel.Builder models = builder.part();

        IllegalStateException refused = assertThrows(IllegalStateException.class, models::buildLast);

        assertTrue(refused.getMessage().contains("buildLast"), refused.getMessage());
    }

    /** {@code useOr()} 仍然交回这一段本身（链式调用不断链），这条也是「setter 真的可达」的证据。 */
    @Test
    void useOrIsChainableOnThePartItBelongsTo() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        MultiPartBlockStateBuilder.PartBuilder part = startPart(builder, "minecraft:block/crate");

        assertSame(part, part.useOr(), "useOr() 必须交回这一段，否则模组的链式写法在第二句就断");
        assertTrue(part.useOr, "调过 useOr() 之后这一段的 useOr 必须是真");
    }

    /** 同一属性加两次条件：上游拒，这里也拒（静默覆盖会悄悄改掉模组声明的语义）。 */
    @Test
    void theSamePropertyTwiceIsRefused() {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        MultiPartBlockStateBuilder.PartBuilder part = startPart(builder, "minecraft:block/crate");
        part.condition(FACING, "north");

        IllegalArgumentException refused =
                assertThrows(IllegalArgumentException.class, () -> part.condition(FACING, "south"));

        assertTrue(refused.getMessage().contains("facing"), refused.getMessage());
    }

    /**
     * 一段模型都没落定就写 json：带原因拒绝，不许交一份 {@code {"multipart":[]}}（方块会渲染成空气）。
     *
     * <p>走反射是因为返回类型 {@code JsonObject} 不在 test 的 classpath 上（见类注释）；
     * 这条拒绝发生在构造任何 json 之前，所以反射到的方法能跑出结论。
     */
    @Test
    void writingJsonWithoutAnyPartRefusesInsteadOfEmittingAnEmptyMultipart() throws Exception {
        MultiPartBlockStateBuilder builder = new MultiPartBlockStateBuilder(BLOCK);
        builder.part();
        Method toJson = MultiPartBlockStateBuilder.class.getMethod("toJson");

        InvocationTargetException thrown =
                assertThrows(InvocationTargetException.class, () -> toJson.invoke(builder));

        IllegalStateException refused =
                assertInstanceOf(IllegalStateException.class, thrown.getCause(), "拒绝必须是可读的运行时异常");
        assertTrue(refused.getMessage().contains("multipart"),
                "拒绝理由要点名是 multipart 那一份空状态: " + refused.getMessage());
    }

    // ------------------------------------------------------------ 夹具

    /** 模组那一侧的调用形态：{@code part()} → {@code modelFile(...)} → {@code addModel()} → {@code checkcast}。 */
    private static MultiPartBlockStateBuilder.PartBuilder startPart(
            MultiPartBlockStateBuilder builder, String modelId) {
        ConfiguredModel.Builder models = builder.part();
        models.modelFile(model(modelId));
        return (MultiPartBlockStateBuilder.PartBuilder) models.addModel();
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
}
