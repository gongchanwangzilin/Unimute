package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 成员文本的**描述符**也必须过一遍投影。
 *
 * <p>真实制品里一半的行是「类名已经翻了、名字也已经是最终名，描述符里的类型还在另一套命名空间」。
 * 实例（13 件语料里实测）：Botania 的目标 {@code class_2073#<init>(Lnet/minecraft/tags/TagKey;…NbtPredicate;)V}，
 * 索引里确实声明为 {@code <init>(Lnet/minecraft/class_6862;…Lnet/minecraft/class_2105;)V} —— 同一条签名。
 * 只换名字不换描述符时，这条行落不到任何候选上，被说成「同名不同描述符」，而事实是我们没换过去。
 *
 * <p>这条路只能靠字节码核对：换出来的候选拿宿主方法表比对，命中才算，绝不凭空造名字。
 */
class HostMemberProjectionDescriptorTest {

    @Test
    void descriptorInTheOtherNamespaceStillFindsTheDeclaredMember(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostClassIndex answered = fixture.index().answering(fixture.projection());
        HostMemberProjection.Resolution resolution = fixture.projection().resolve(
                answered,
                "mojmap",
                "mojmap",
                "net.minecraft.world.Holder",
                "<init>(Lnet/minecraft/world/entity/Entity;)V");

        HostMemberProjection.Resolution.Resolved resolved = assertInstanceOf(
                HostMemberProjection.Resolution.Resolved.class,
                resolution,
                "描述符里的类型换过来就是同一条签名，必须解析成功: " + resolution);
        assertEquals("<init>(Lnet/minecraft/class_2;)V", resolved.member(), "必须给出宿主字节码里的真实描述符");
    }

    @Test
    void descriptorTranslationNeverInventsAMemberTheHostDoesNotDeclare(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostClassIndex answered = fixture.index().answering(fixture.projection());
        HostMemberProjection.Resolution resolution = fixture.projection().resolve(
                answered,
                "mojmap",
                "mojmap",
                "net.minecraft.world.Holder",
                "<init>(Lnet/minecraft/world/entity/LivingEntity;)V");

        assertInstanceOf(
                HostMemberProjection.Resolution.Unresolved.class,
                resolution,
                "宿主没有这条签名，换完描述符也只是「不存在」，不许因为换过一次就当成命中: " + resolution);
    }

    private record Fixture(HostClassIndex index, HostMemberProjection projection) {}

    private static Fixture fixture(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        HostIndexNamespaceAliasTest.writeClass(
                classes, "net/minecraft/class_1", "<init>(Lnet/minecraft/class_2;)V");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_2", "<init>()V");

        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                String.join(
                        "\n",
                        "net.minecraft.world.Holder -> a:",
                        "    1:1:void <init>() -> <init>",
                        "net.minecraft.world.entity.Entity -> b:",
                        "net.minecraft.world.entity.LivingEntity -> c:",
                        "    1:1:void <init>() -> <init>"),
                StandardCharsets.UTF_8);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\ta\tnet/minecraft/class_1",
                        "c\tb\tnet/minecraft/class_2"),
                StandardCharsets.UTF_8);

        return new Fixture(
                HostClassIndex.ofClassesDirectory(classes),
                HostMemberProjection.join(
                        HostNameMappings.fromProguardText("mojmap", proguard),
                        HostNameMappings.fromTinyV2("intermediary", tiny)));
    }
}
