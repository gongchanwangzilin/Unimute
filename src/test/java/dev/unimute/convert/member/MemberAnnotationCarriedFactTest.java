package dev.unimute.convert.member;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.FabricConverter;
import dev.unimute.convert.MixinClassReader;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 成员级注解按「承载」分流：事实已进 IR 并被消费的不再记未承载声明，没有载体的才算缺口。
 *
 * <p>两条判据各自对应一个方向的错，缺一条就只剩单向偏置：
 *
 * <ul>
 *   <li><b>已承载的必须放行</b>：{@code @Shadow}/{@code @Final}/{@code @Mutable} 的事实已经落进
 *       {@code MixinClass.shadowMembers} / {@code finalMembers}，三个转换器拿它换名。把它们同时记成
 *       「未映射声明」是同一件事记两遍，而清单非空即 CLS-006——一件正常制品被我们自己的重复记账判死
 *       （{@code touhoulittlemaid-1.5.3-forge+mc1.20.1.jar}：10 条 {@code @Final} + 11 条 {@code @Shadow}）。</li>
 *   <li><b>没承载的必须留痕</b>：成员级 {@code @Unique} 说的是「这个成员是 Mixin 私有的，不并入宿主」，
 *       UMIR v1 没有这一栏，{@code shadowMembers} 也不能装它（那一栏的语义是「宿主已有」）。它走缺口桶：
 *       记我方债、继续加载、启动摘要点名，{@code --strict} 才中止——硬拒等于把正常模组判死。</li>
 * </ul>
 */
class MemberAnnotationCarriedFactTest {

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String UNIQUE = "Lorg/spongepowered/asm/mixin/Unique;";
    private static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";
    private static final String MUTABLE = "Lorg/spongepowered/asm/mixin/Mutable;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";

    private static final String MIXIN_CLASS = "com.example.mixin.CarriedFactMixin";
    private static final String MIXIN_ENTRY = "com/example/mixin/CarriedFactMixin.class";
    private static final String TARGET = "net/minecraft/client/MinecraftClient";

    private static final String METADATA = """
            {
              "schemaVersion": 1,
              "id": "carriedfactmod",
              "version": "1.0.0",
              "mixins": ["carried.mixins.json"]
            }
            """;

    private static final String MIXIN_CONFIG = """
            {
              "package": "com.example.mixin",
              "mixins": ["CarriedFactMixin"]
            }
            """;

    /**
     * 唯一变量是「事实有没有载体」：同一个类里既有带载体的（{@code @Shadow}/{@code @Final} 字段、
     * {@code @Accessor @Mutable} 生成桥），也有没载体的（{@code @Unique} 字段）。
     */
    @Test
    void carriedMemberFactsAreNotRecordedAsUnmappedDeclarations(@TempDir Path directory) throws IOException {
        byte[] bytes = mixin(List.of("shadow-field", "final-field", "accessor-mutable"));

        MemberAnnotations.Enrichment enrichment = MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, bytes);
        List<String> declarations = enrichment.declared().unmappable().stream()
                .map(MixinClassReader.Unmapped::declaration)
                .toList();
        assertTrue(
                declarations.isEmpty(),
                () -> "@Shadow/@Final/@Mutable 的事实已进 shadowMembers/finalMembers 并被三家转换器消费，"
                        + "再记一条未映射声明就是重复记账: " + enrichment.declared().unmappable());
        assertEquals(List.of("count:I"), enrichment.shadowMembers(), "影子字段必须落进 shadowMembers");
        assertEquals(List.of("count:I"), enrichment.finalMembers(), "@Final 必须落进 finalMembers");

        // 转换那一侧只放影子字段：生成桥的裸成员名会被「没有 refmap」那条独立判据记一笔，
        // 与本判据无关，混进来会让这条用例测不到它该测的东西。
        byte[] carriedOnly = mixin(List.of("shadow-field", "final-field"));
        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class,
                new FabricConverter().convert(modJar(directory, carriedOnly)),
                "只有已承载的成员注解时，制品必须转换成功（此前 21 条 @Final/@Shadow 会把整件判死）");
        assertTrue(converted.ir().unmappedDeclarations().isEmpty(), "未映射声明必须为空，否则 CLS-006 整件拒绝");
        assertTrue(converted.gaps().isEmpty(), () -> "已承载的事实不该留下缺口: " + converted.gaps());
        assertEquals(
                List.of("count:I"),
                converted.ir().mixins().get(0).mixins().get(0).shadowMembers(),
                "转换结果里的影子成员必须与承载层一致（消费方读到的是这一栏）");
    }

    /** 另一个方向：没有载体的成员级 {@code @Unique} 必须留痕，并且是缺口放行而不是整件拒绝。 */
    @Test
    void memberLevelUniqueStaysAGapAndNeverRefusesTheArtifact(@TempDir Path directory) throws IOException {
        byte[] bytes = mixin(List.of("unique-field"));

        MemberAnnotations.Enrichment enrichment = MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, bytes);
        List<MixinClassReader.Unmapped> unmapped = enrichment.declared().unmappable();
        assertEquals(1, unmapped.size(), () -> "成员级 @Unique 只记一条，不重复记账: " + unmapped);
        assertEquals(
                "mixinMember.unique",
                unmapped.get(0).declaration(),
                "声明键必须与类级 @Unique 分开：这两件事各有各的码");
        assertEquals(MIXIN_CLASS + "#flag", unmapped.get(0).location(), "字段级条目的位置不带注解后缀");
        assertTrue(
                unmapped.get(0).reason().contains("；成员 flag 描述符 Z"),
                () -> "理由必须指到具体成员与描述符，读者才能独立复核: " + unmapped.get(0).reason());
        assertTrue(
                enrichment.shadowMembers().isEmpty(),
                () -> "@Unique 是模组自己的成员，不许进 shadowMembers——下游会拿它去宿主里找并报"
                        + "MERGE_SHADOW_MEMBER_ABSENT: " + enrichment.shadowMembers());

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class,
                new FabricConverter().convert(modJar(directory, bytes)),
                "@Unique 是能力缺口，不是整件拒绝");
        assertTrue(converted.ir().unmappedDeclarations().isEmpty(), "缺口不进 unmappedDeclarations，否则按 CLS-006 拒绝");
        assertEquals(1, converted.gaps().size(), () -> "缺口必须逐条点名: " + converted.gaps());
        assertEquals(
                CapabilityGapCodes.Code.UNIQUE_MEMBER_UNSUPPORTED.code(),
                converted.gaps().get(0).code(),
                "成员级 @Unique 必须用成员级那枚码；借用类级码会让报表分不出两种形态");
        assertEquals("mixinMember.unique", converted.gaps().get(0).declaration());
    }

    /**
     * 按 shard 生成字节码：{@code count:I} 挂 {@code @Shadow @Final}，{@code flag:Z} 挂 {@code @Unique}，
     * {@code setWrapped} 是 {@code @Accessor("wrapped") @Mutable} 生成桥。
     */
    private static byte[] mixin(List<String> shard) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, MIXIN_ENTRY.substring(0, MIXIN_ENTRY.length() - 6),
                null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN, false);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(TARGET));
        targets.visitEnd();
        mixin.visitEnd();

        if (shard.contains("shadow-field") || shard.contains("final-field")) {
            FieldVisitor count = writer.visitField(Opcodes.ACC_PRIVATE, "count", "I", null, null);
            count.visitAnnotation(SHADOW, false).visitEnd();
            count.visitAnnotation(FINAL, false).visitEnd();
            count.visitEnd();
        }
        if (shard.contains("unique-field")) {
            FieldVisitor flag = writer.visitField(Opcodes.ACC_PRIVATE, "flag", "Z", null, null);
            flag.visitAnnotation(UNIQUE, false).visitEnd();
            flag.visitEnd();
        }
        if (shard.contains("accessor-mutable")) {
            MethodVisitor accessor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "setWrapped", "(Ljava/lang/Object;)V", null, null);
            AnnotationVisitor accessorAnnotation = accessor.visitAnnotation(ACCESSOR, false);
            accessorAnnotation.visit("value", "wrapped");
            accessorAnnotation.visitEnd();
            accessor.visitAnnotation(MUTABLE, false).visitEnd();
            accessor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Path modJar(Path directory, byte[] mixinBytes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", METADATA.getBytes(StandardCharsets.UTF_8));
        entries.put("carried.mixins.json", MIXIN_CONFIG.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_ENTRY, mixinBytes);
        return ModJarBuilder.write(directory, "carried-facts.jar", entries);
    }
}
