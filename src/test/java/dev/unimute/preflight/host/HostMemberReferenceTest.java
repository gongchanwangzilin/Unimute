package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 制品侧成员引用（mojmap 名字 + mojmap 描述符）→ 我们侧（intermediary）的归位查询。
 *
 * <p>为什么必须有这一处：真实 Forge 制品引用 {@code IForgeRegistry#getKey(...)Lnet/minecraft/resources/ResourceLocation;}
 * （13 件语料里 26 次）、{@code NetworkRegistry#newSimpleChannel(Lnet/minecraft/resources/ResourceLocation;…)}，
 * 而我们的垫片按 intermediary 声明。写两份重载在 JVM 里是两个方法，模组拿到的是链接错误。
 *
 * <p>三种输入：MC 类型且在索引里 → 名字与描述符都换；MC 类型但没索引 → 带原因的空（不是「不存在」）；
 * 非 MC 类型（我们自己的垫片）→ 名字原样、只换描述符。
 */
class HostMemberReferenceTest {

    @Test
    void shimReferenceKeepsItsNameAndOnlyTranslatesTheDescriptor(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Reference located = fixture.projection().locateReference(
                fixture.index().answering(fixture.projection()),
                "net/minecraftforge/network/NetworkRegistry",
                "newSimpleChannel",
                "(Lnet/minecraft/resources/ResourceLocation;Ljava/util/function/Supplier;)"
                        + "Lnet/minecraftforge/network/simple/SimpleChannel;",
                HostNameMappings.MemberKind.METHOD);

        HostMemberProjection.Reference.Resolved resolved = assertInstanceOf(
                HostMemberProjection.Reference.Resolved.class, located, "垫片类不在 MC 映射里，名字是最终名: " + located);
        assertEquals(
                "newSimpleChannel(Lnet/minecraft/class_2960;Ljava/util/function/Supplier;)"
                        + "Lnet/minecraftforge/network/simple/SimpleChannel;",
                resolved.member());
        assertEquals("net/minecraftforge/network/NetworkRegistry", resolved.owner());
    }

    @Test
    void mappedButUnindexedHostClassIsUnresolvedWithAReasonAndNotAnAbsenceClaim(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Reference located = fixture.projection().locateReference(
                fixture.index().answering(fixture.projection()),
                "net.minecraft.world.level.block.Blocks",
                "IRON_ORE",
                "Lnet/minecraft/world/level/block/Block;",
                HostNameMappings.MemberKind.FIELD);

        HostMemberProjection.Reference.Unresolved unresolved = assertInstanceOf(
                HostMemberProjection.Reference.Unresolved.class, located, "索引里没有 Blocks，就必须是带原因的空");
        assertTrue(
                unresolved.detail().contains("不是这条引用不存在"),
                "理由要写清「我们没索引到」，不许写成引用不存在: " + unresolved.detail());
    }

    private record Fixture(HostClassIndex index, HostMemberProjection projection) {}

    private static Fixture fixture(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1937", "<init>()V");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1922", "method_8320(Lnet/minecraft/class_2338;)Lnet/minecraft/class_2680;");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_2338", "<init>()V");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_2680", "<init>()V");

        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                String.join(
                        "\n",
                        "net.minecraft.world.level.Level -> a:",
                        "    1:1:void <init>() -> <init>",
                        "net.minecraft.world.level.BlockGetter -> b:",
                        "    1:1:net.minecraft.world.level.block.state.BlockState getBlockState(net.minecraft.core.BlockPos) -> a",
                        "net.minecraft.core.BlockPos -> c:",
                        "    1:1:void <init>() -> <init>",
                        "net.minecraft.world.level.block.state.BlockState -> d:",
                        "    1:1:void <init>() -> <init>",
                        "net.minecraft.resources.ResourceLocation -> x:",
                        "    1:1:void <init>() -> <init>",
                        "net.minecraft.world.level.block.Blocks -> e:",
                        "    1:1:void <init>() -> <init>"),
                StandardCharsets.UTF_8);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\ta\tnet/minecraft/class_1937",
                        "\tm\t()V\t<init>\t<init>",
                        "c\tb\tnet/minecraft/class_1922",
                        "\tm\t(Lc;)Ld;\ta\tmethod_8320",
                        "c\tc\tnet/minecraft/class_2338",
                        "\tm\t()V\t<init>\t<init>",
                        "c\td\tnet/minecraft/class_2680",
                        "\tm\t()V\t<init>\t<init>",
                        "c\tx\tnet/minecraft/class_2960",
                        "\tm\t()V\t<init>\t<init>",
                        "c\te\tnet/minecraft/class_2378",
                        "\tm\t()V\t<init>\t<init>"),
                StandardCharsets.UTF_8);

        return new Fixture(
                HostClassIndex.ofClassesDirectory(classes),
                HostMemberProjection.join(
                        HostNameMappings.fromProguardText("mojmap", proguard),
                        HostNameMappings.fromTinyV2("intermediary", tiny)));
    }
}
