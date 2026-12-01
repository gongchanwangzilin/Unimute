package dev.unimute.convert.member;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「影子成员」这一栏只装<b>宿主里已经有这个成员</b>的声明，而且写法必须是消费方能解析的成员键。
 *
 * <p>两条判据各自对应一次真实误判：
 *
 * <ul>
 *   <li><b>身份写法</b>：此前是 {@code name + descriptor} 直接拼接（{@code field_5178Lorg/slf4j/Logger;}、
 *       {@code hasCustomFoliageColorZ}）。预检解析器读不了这种串（{@code MIXIN_TARGET_MEMBER_MALFORMED}），
 *       refmap 的裸名键也匹配不上——换名这一步对全部 Forge 制品空转。</li>
 *   <li><b>成员归属</b>：{@code @Unique} 是模组自己的成员（宿主里没有它是应然），
 *       {@code @Accessor(@Mutable)} 的 {@code @Mutable} 修饰的是生成桥而不是宿主成员
 *       （balm 的 {@code @Accessor("x") @Mutable setX(int)}，宿主里对应的是字段 {@code x}）。
 *       把它们写进影子清单，下游拿 {@code setX(I)V} 去宿主里找，就会报
 *       {@code MERGE_SHADOW_MEMBER_ABSENT}——把「模组自己的成员」判成「宿主缺成员」。</li>
 * </ul>
 */
class MemberHostClaimTest {

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String UNIQUE = "Lorg/spongepowered/asm/mixin/Unique;";
    private static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";
    private static final String MUTABLE = "Lorg/spongepowered/asm/mixin/Mutable;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";

    private static final String MIXIN_CLASS = "com.example.mixin.HostClaimMixin";
    private static final String MIXIN_ENTRY = "com/example/mixin/HostClaimMixin.class";

    @Test
    void onlyHostOwnedMembersAreClaimedAndInAParseableForm() {
        MemberAnnotations.Enrichment enrichment =
                MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, mixin());

        assertEquals(
                List.of("count:I"),
                enrichment.shadowMembers(),
                "@Unique 字段与 @Accessor 生成桥都不是「宿主里已有」的成员："
                        + "把它们算进来，下游就会拿模组自己的名字去宿主里找并报 MERGE_SHADOW_MEMBER_ABSENT；"
                        + "@Accessor 的目标已由 ACCESSOR 注入目标承载，不在这里重复");
        assertEquals(
                List.of("count:I"),
                enrichment.finalMembers(),
                "生成桥上的 @Final 说的是访问器方法本身不可覆写，与宿主成员的 final 语义无关");
    }

    /** 一个 @Shadow 字段（带 @Final）、一个 @Unique 字段、一个 @Accessor(@Mutable) 生成桥。 */
    private static byte[] mixin() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, MIXIN_ENTRY.substring(0, MIXIN_ENTRY.length() - 6),
                null, "java/lang/Object", null);
        AnnotationVisitor mixinAnnotation = writer.visitAnnotation(MIXIN, false);
        mixinAnnotation.visit("value", org.objectweb.asm.Type.getObjectType("net/minecraft/class_123"));
        mixinAnnotation.visitEnd();

        FieldVisitor shadowed = writer.visitField(Opcodes.ACC_PRIVATE, "count", "I", null, null);
        shadowed.visitAnnotation(SHADOW, false).visitEnd();
        shadowed.visitAnnotation(FINAL, false).visitEnd();
        shadowed.visitEnd();

        FieldVisitor unique = writer.visitField(Opcodes.ACC_PRIVATE, "flag", "Z", null, null);
        unique.visitAnnotation(UNIQUE, false).visitEnd();
        unique.visitEnd();

        MethodVisitor accessor = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "setWrapped",
                "(Lnet/minecraft/class_5562;)V", null, null);
        AnnotationVisitor accessorAnnotation = accessor.visitAnnotation(ACCESSOR, false);
        accessorAnnotation.visit("value", "wrapped");
        accessorAnnotation.visitEnd();
        accessor.visitAnnotation(MUTABLE, false).visitEnd();
        accessor.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }
}
