package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SRG→官方名投影的两条方向：表里有的必须投出来，表里没有的必须给出空而不是猜一个名字。
 *
 * <p>这两个方向缺一不可：只测「投得出来」时，一个把所有 SRG 名原样返回（或返回输入本身）的实现
 * 也能全绿；只测「投不出来」时，一个永远返回空的实现同样全绿。真实事故的一面是相反的——
 * 一件正常 Forge 制品因为「我们没有 SRG 投影」丢了整个注入落点，而报表把它记成模组的问题。
 *
 * <p>样本是手写的 TSRG2 片段，形态照抄真实表：类行不带制表符，方法行一个制表符带描述符，
 * 字段行一个制表符不带描述符，参数行两个制表符。
 */
class SrgMappingTest {

    private static final String TABLE = String.join(
            "\n",
            "tsrg2 left right",
            "net/minecraft/world/entity/Entity net/minecraft/world/entity/Entity",
            "\tm_20191_ ()Lnet/minecraft/world/phys/AABB; getBoundingBox",
            "\t\t0 p_19945_ p_19945_",
            "\tm_6478_ (Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V move",
            "\tf_19804_ isClientSide",
            "\tm_19749_ ()Z isAlwaysExperienceDropper",
            "net/minecraft/world/level/Level net/minecraft/world/level/Level",
            "\tm_46412_ ()V tickBlockEntities");

    @Test
    void srgMemberIsProjectedToTheOfficialName(@TempDir Path directory) throws Exception {
        SrgMapping mapping = SrgMapping.parse(write(directory, TABLE));

        assertEquals(
                Optional.of("getBoundingBox()Lnet/minecraft/world/phys/AABB;"),
                mapping.projectMember(
                        "net/minecraft/world/entity/Entity", "m_20191_()Lnet/minecraft/world/phys/AABB;"),
                "方法条目要按键里的描述符精确命中");
        assertEquals(
                Optional.of("move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"),
                mapping.projectMember(
                        "net.minecraft.world.entity.Entity", "m_6478_(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"),
                "点分类名与斜杠名都要认");
        assertEquals(
                Optional.of("isClientSide"),
                mapping.projectMember("net/minecraft/world/entity/Entity", "f_19804_"));
        assertEquals(
                Optional.of("isClientSide:Z"),
                mapping.projectMember("net/minecraft/world/entity/Entity", "f_19804_:Z"),
                "字段条目带类型后缀时后缀要保留");
    }

    @Test
    void unknownSrgMemberYieldsEmptyInsteadOfAGuess(@TempDir Path directory) throws Exception {
        SrgMapping mapping = SrgMapping.parse(write(directory, TABLE));

        assertTrue(
                mapping.projectMember("net/minecraft/world/entity/Entity", "m_999999_()V").isEmpty(),
                "表里没有的成员必须给空：猜一个官方名会把注入挪到别的成员上");
        assertTrue(
                mapping.projectMember("net/minecraft/world/entity/Entity", "m_20191_()V").isEmpty(),
                "同名不同描述符是两个成员，不许按名字兜底");
        assertTrue(
                mapping.projectMember("net/minecraft/world/entity/Entity", "f_19804_").isPresent()
                        && mapping.projectMember("net/minecraft/world/level/Level", "f_19804_").isEmpty(),
                "字段按类分组：别的类上的同名字段不许命中");
    }

    @Test
    void memberWithoutDeclaringClassCannotBeProjected(@TempDir Path directory) throws Exception {
        SrgMapping mapping = SrgMapping.parse(write(directory, TABLE));

        assertTrue(
                mapping.projectMember(null, "f_19804_").isEmpty(),
                "没有目标类就没有查表的位置——调用方拿 @Mixin 的目标再问一次，不许在全局里瞎找");
    }

    @Test
    void memberLineBeforeAnyClassIsABrokenTableNotAnEmptyOne(@TempDir Path directory) throws Exception {
        Path broken = write(directory, String.join("\n", "tsrg2 left right", "\tm_1_ ()V foo"));

        IllegalStateException problem =
                assertThrows(IllegalStateException.class, () -> SrgMapping.parse(broken));
        assertTrue(problem.getMessage().contains("第 2 行"), problem.getMessage());
    }

    private static Path write(Path directory, String content) throws Exception {
        Path file = directory.resolve("srg_to_official.tsrg");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }
}
