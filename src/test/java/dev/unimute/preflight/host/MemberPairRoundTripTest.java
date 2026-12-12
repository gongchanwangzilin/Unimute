package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 投影的**往返不变量**：{@code x→y} 再 {@code y→x} 必须回到原值。
 *
 * <p>为什么要有这一条（2026-12-05）：成员投影曾经一个方向通、另一个方向永远命中 0 条，
 * 而**单看任何一次调用都「有结果」**——按方向逐条写用例，恰好最容易漏掉死掉的那个方向。
 * 往返一条就够抓住所有方向：名字取错列、描述符留在另一个空间、owner 取错列，回来都不会是原值。
 *
 * <p>覆盖面按形态给：字段（描述符为空）、无参方法、带类型参数、数组、泛型擦除后的集合类型、
 * 嵌套类（{@code $}），以及描述符引用**排在后面**的类——最后一种正是两趟读取存在的理由。
 */
class MemberPairRoundTripTest {

    /** 一个类在三个命名空间里的写法。 */
    private record Cls(String official, String mojmap, String intermediary) {}

    /** 一条成员：owner + 三套名字 + 三套描述符（描述符只有一列在表里，另两套由读取器重写）。 */
    private record Mem(Cls owner, String nameOfficial, String nameMojmap, String nameIntermediary,
            String descOfficial) {}

    private static final Cls MINECRAFT = new Cls("bgs", "net/minecraft/client/Minecraft", "net/minecraft/class_310");
    private static final Cls SCREEN =
            new Cls("cxm", "net/minecraft/client/gui/screens/Screen", "net/minecraft/class_437");
    private static final Cls LEVEL = new Cls("cwd", "net/minecraft/world/level/Level", "net/minecraft/class_1937");
    private static final Cls BLOCKPOS = new Cls("gp", "net/minecraft/core/BlockPos", "net/minecraft/class_2338");
    private static final Cls BLOCKSTATE =
            new Cls("crw", "net/minecraft/world/level/block/state/BlockState", "net/minecraft/class_2680");
    private static final Cls NESTED =
            new Cls("gci$a", "net/minecraft/client/renderer/MultiBufferSource$BufferSource",
                    "net/minecraft/class_4597$class_4598");
    private static final Cls RENDERTYPE =
            new Cls("gcr", "net/minecraft/client/renderer/RenderType", "net/minecraft/class_1921");
    private static final Cls POSE = new Cls("evv", "com/mojang/blaze3d/vertex/PoseStack", "net/minecraft/class_4587");

    private static final List<Cls> CLASSES =
            List.of(MINECRAFT, SCREEN, LEVEL, BLOCKPOS, BLOCKSTATE, NESTED, RENDERTYPE, POSE);

    private static final List<Mem> MEMBERS = List.of(
            new Mem(MINECRAFT, "tick", "tick", "method_1571", "()V"),
            new Mem(MINECRAFT, "getFrameTime", "getFrameTime", "method_1528", "()F"),
            new Mem(MINECRAFT, "level", "level", "field_1687", "Ldvn;"),
            new Mem(MINECRAFT, "clearLevel", "clearLevel", "method_18096", "(Lcxm;)V"),
            new Mem(SCREEN, "init", "init", "method_25426", "()V"),
            new Mem(SCREEN, "render", "render", "method_25394", "(Levv;IIF)V"),
            new Mem(LEVEL, "getBlockState", "getBlockState", "method_8320", "(Lgp;)Lcrw;"),
            new Mem(LEVEL, "emptyBlockState", "emptyBlockState", "field_21312", "Lcrw;"),
            new Mem(LEVEL, "players", "players", "field_18422", "Ljava/util/List;"),
            new Mem(LEVEL, "setBlock", "setBlock", "method_8652", "(Lgp;Lcrw;I)Z"),
            new Mem(BLOCKPOS, "getX", "getX", "method_10263", "()I"),
            new Mem(BLOCKPOS, "offset", "offset", "method_10069", "(III)Lgp;"),
            new Mem(BLOCKPOS, "packed", "packed", "field_10222", "J"),
            new Mem(BLOCKSTATE, "getBlock", "getBlock", "method_11614", "()Lcpz;"),
            new Mem(BLOCKSTATE, "isAir", "isAir", "method_26215", "()Z"),
            new Mem(BLOCKSTATE, "shapeCache", "shapeCache", "field_16568", "[I"),
            new Mem(NESTED, "getBuffer", "getBuffer", "method_23716", "(Lgcr;)Levv$a;"),
            new Mem(NESTED, "lastSharedType", "lastSharedType", "field_21686", "Lgcr;"),
            new Mem(RENDERTYPE, "format", "format", "method_23025", "()Lcom/mojang/blaze3d/vertex/VertexFormat;"),
            new Mem(POSE, "last", "last", "field_21010", "Lorg/joml/Matrix4f;"));

    /** 描述符里出现的类型 → 三套写法（只列出现在 MEMBERS 描述符里的）。 */
    private static final List<Cls> DESCRIPTOR_TYPES =
            List.of(MINECRAFT, SCREEN, LEVEL, BLOCKPOS, BLOCKSTATE, NESTED, RENDERTYPE, POSE,
                    new Cls("dvn", "net/minecraft/client/multiplayer/ClientLevel", "net/minecraft/class_638"),
                    new Cls("cpz", "net/minecraft/world/level/block/Block", "net/minecraft/class_2248"),
                    new Cls("evv$a", "com/mojang/blaze3d/vertex/VertexConsumer", "net/minecraft/class_4588"),
                    new Cls("mcy", "com/mojang/blaze3d/vertex/VertexFormat",
                            "net/minecraft/class_293"));

    @Test
    void everyMemberRoundTripsThroughEveryOrderedPair(@TempDir Path directory) throws IOException {
        HostNameMappings.NamespaceViews views = HostNameMappings.fromTinyV2AllPairs(threeColumns(directory));
        int checked = 0;
        for (String from : views.namespaces()) {
            for (String to : views.namespaces()) {
                if (from.equals(to)) {
                    continue;
                }
                for (Mem member : MEMBERS) {
                    String ownerFrom = spelling(member.owner(), from);
                    String nameFrom = name(member, from);
                    String descFrom = descriptor(member.descOfficial(), from);
                    Optional<String> forward = views.projectMethod(from, to, ownerFrom, nameFrom, descFrom);
                    assertTrue(
                            forward.isPresent(),
                            from + "→" + to + " 没投影出 " + ownerFrom + "#" + nameFrom + descFrom);
                    String ownerTo = spelling(member.owner(), to);
                    Optional<String> back = views.projectMethod(
                            to, from, ownerTo, forward.get(), descriptor(member.descOfficial(), to));
                    assertEquals(
                            Optional.of(nameFrom),
                            back,
                            from + "→" + to + "→" + from + " 没回到原值（" + ownerFrom + "#" + nameFrom + "）");
                    checked++;
                }
            }
        }
        assertEquals(
                MEMBERS.size() * 6,
                checked,
                "三列表有六个有序对 × " + MEMBERS.size() + " 条成员：一条都不许漏");
        assertTrue(MEMBERS.size() >= 20, "覆盖面至少 20 条成员");
    }

    @Test
    void descriptorRewriteFallbacksAreCountedNotSwallowed(@TempDir Path directory) throws IOException {
        HostNameMappings.NamespaceViews withUnknown =
                HostNameMappings.fromTinyV2AllPairs(tableWithUnknownType(directory));
        assertTrue(
                withUnknown.descriptorRewriteFallbackTypes().contains("qq"),
                "描述符里有一个表里没有的类型 {@code Lqq;}：它原样保留，但**必须被点名**，不许静默。"
                        + "实际: " + withUnknown.descriptorRewriteLine());
        assertTrue(
                withUnknown.descriptorRewriteLine().startsWith("descriptor.rewrite.fallback="),
                "这一行要能直接打印: " + withUnknown.descriptorRewriteLine());

        HostNameMappings.NamespaceViews complete = HostNameMappings.fromTinyV2AllPairs(threeColumns(directory));
        for (Cls type : DESCRIPTOR_TYPES) {
            assertTrue(
                    !complete.descriptorRewriteFallbackTypes().contains(type.official()),
                    "游戏类型 " + type.official() + " 明明在表里，却被记成退回："
                            + complete.descriptorRewriteLine());
        }
        assertTrue(
                complete.descriptorRewriteLine().startsWith("descriptor.rewrite.fallback="),
                "一律要印这一行（只看游戏类型，JDK/库类型本来就同名，不算退回）: "
                        + complete.descriptorRewriteLine());
    }

    // ---------------------------------------------------------------- 名字与描述符

    private static String spelling(Cls cls, String namespace) {
        return switch (namespace) {
            case "official" -> cls.official();
            case "mojmap" -> cls.mojmap();
            case "intermediary" -> cls.intermediary();
            default -> throw new IllegalArgumentException("夹具没有这个命名空间: " + namespace);
        };
    }

    private static String name(Mem member, String namespace) {
        return switch (namespace) {
            case "official" -> member.nameOfficial();
            case "mojmap" -> member.nameMojmap();
            case "intermediary" -> member.nameIntermediary();
            default -> throw new IllegalArgumentException("夹具没有这个命名空间: " + namespace);
        };
    }

    /** 把 official 描述符换成 {@code namespace} 那一套类名；认得的一律换，不认得的原样留着。 */
    private static String descriptor(String officialDescriptor, String namespace) {
        StringBuilder out = new StringBuilder();
        int index = 0;
        while (index < officialDescriptor.length()) {
            char ch = officialDescriptor.charAt(index);
            if (ch != 'L') {
                out.append(ch);
                index++;
                continue;
            }
            int end = officialDescriptor.indexOf(';', index);
            String official = officialDescriptor.substring(index + 1, end);
            String renamed = official;
            for (Cls type : DESCRIPTOR_TYPES) {
                if (type.official().equals(official)) {
                    renamed = spelling(type, namespace);
                }
            }
            out.append('L').append(renamed).append(';');
            index = end + 1;
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- 夹具

    /** {@code tiny 2 0 official mojmap intermediary}；类行紧邻它自己的成员行。 */
    private static Path threeColumns(Path directory) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("tiny\t2\t0\tofficial\tmojmap\tintermediary");
        Set<Cls> written = new LinkedHashSet<>();
        // 只在描述符里出现的类型也必须有自己的类行：真表的类对照是全的。少了它们，描述符重写会退回原文，
        // 往返用例正是这样抓到「回来是空」的（第一次跑：bgs#level 回不去）。
        Set<String> ownersInMembers = new LinkedHashSet<>();
        for (Mem member : MEMBERS) {
            ownersInMembers.add(member.owner().official());
        }
        for (Cls type : DESCRIPTOR_TYPES) {
            if (!ownersInMembers.contains(type.official()) && written.add(type)) {
                lines.add("c\t" + type.official() + "\t" + type.mojmap() + "\t" + type.intermediary());
            }
        }
        for (Mem member : MEMBERS) {
            if (written.add(member.owner())) {
                lines.add("c\t" + member.owner().official() + "\t" + member.owner().mojmap() + "\t"
                        + member.owner().intermediary());
            }
            lines.add("\tm\t" + member.descOfficial() + "\t" + member.nameOfficial() + "\t" + member.nameMojmap() + "\t"
                    + member.nameIntermediary());
        }
        return write(directory.resolve("official-mojmap-intermediary.tiny"), lines);
    }

    /** 一条描述符引用了表里不存在的类型：重写只能退回原文，计数据此非 0。 */
    private static Path tableWithUnknownType(Path directory) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("tiny\t2\t0\tofficial\tmojmap\tintermediary");
        lines.add("c\tbgs\tnet/minecraft/client/Minecraft\tnet/minecraft/class_310");
        lines.add("\tm\t(Lcwd;)V\tsetLevel\tsetLevel\tmethod_1");
        lines.add("\tm\t(Lqq;)V\tsetUnknown\tsetUnknown\tmethod_2");
        lines.add("c\tcwd\tnet/minecraft/world/level/Level\tnet/minecraft/class_1937");
        return write(directory.resolve("fallback.tiny"), lines);
    }

    private static Path write(Path table, List<String> lines) throws IOException {
        StringBuilder text = new StringBuilder();
        for (String line : lines) {
            text.append(line).append('\n');
        }
        Files.writeString(table, text.toString(), StandardCharsets.UTF_8);
        return table;
    }
}
