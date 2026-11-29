package dev.unimute.convert.member;

import dev.unimute.convert.MixinClassReader;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Mixin <b>成员级注解</b>的记载：把 {@code @Shadow}/{@code @Unique}/{@code @Final}/{@code @Mutable}/{@code @Accessor}/
 * {@code @Invoker} 读成「注解、成员、描述符、溯源」四要素，并把这份溯源写进它们对应的未映射声明理由。
 *
 * <h2>为什么记载而不放行</h2>
 *
 * <p>{@link MixinClassReader} 把不认识的成员级注记成未映射声明，转换器按 CLS-006 整件拒绝。
 * 这六个注解虽然不改变注入目标集合，但它们描述的是<b>成员相对宿主的身份</b>：{@code @Shadow} 的成员必须从目标类解析而不是
 * 由 Mixin 提供实现、{@code @Unique} 的成员不并入宿主、{@code @Final}/{@code @Mutable} 决定被影子成员的 final 状态。
 * UMIR v1（{@code schema/umir-v1.schema.json}）没有承载这些身份的槽位，宿主侧也没有对应的执行语义，
 * 所以把它们从拒绝清单里摘掉等于在审计链上<b>静默丢掉语义</b>——那正是 AGENTS 第 2、3 条禁止的形态。
 *
 * <p>因此本类只做两件事，都不改变拒绝判据：
 *
 * <ul>
 *   <li>把六种注解记成 {@link MemberAnnotation}（注解 / 成员名 / 描述符 / 溯源），供调用方与审计读取；</li>
 *   <li>把同一份四要素<b>追加到对应未映射声明的理由里</b>，让拒绝理由从「字段级注解」推进到
 *       「哪个成员、什么描述符、在制品的哪一处」，满足「拒绝必须指条款与证据」。</li>
 * </ul>
 *
 * <p>未映射清单的<b>条目数、声明名、位置</b>一律与 {@link MixinClassReader#read} 完全一致——只有理由文本被补上溯源。
 * 注入目标集合同样原样透传：{@code @Accessor}/{@code @Invoker} 的既有 {@code ACCESSOR}/{@code INVOKER} 映射不变。
 */
public final class MemberAnnotations {

    /** Mixin 成员级注解散布在三个包里：影子/唯一/final/可写，以及生成访问桥的两个。 */
    public enum Kind {
        SHADOW("Lorg/spongepowered/asm/mixin/Shadow;", "宿主已有成员的空声明，Mixin 不生成实现"),
        UNIQUE("Lorg/spongepowered/asm/mixin/Unique;", "Mixin 私有成员，不并入宿主类"),
        FINAL("Lorg/spongepowered/asm/mixin/Final;", "被影子的成员在宿主里是 final"),
        MUTABLE("Lorg/spongepowered/asm/mixin/Mutable;", "被影子的 final 成员在运行期可被改写"),
        ACCESSOR("Lorg/spongepowered/asm/mixin/gen/Accessor;", "生成的字段读写桥（已映射为 ACCESSOR 注入目标）"),
        INVOKER("Lorg/spongepowered/asm/mixin/gen/Invoker;", "生成的方法调用桥（已映射为 INVOKER 注入目标）");

        private final String descriptor;
        private final String semantics;

        Kind(String descriptor, String semantics) {
            this.descriptor = descriptor;
            this.semantics = semantics;
        }

        public String descriptor() {
            return descriptor;
        }

        /** 注解简单名，与 {@link MixinClassReader.Unmapped#declaration()} 的取值同一口径。 */
        public String annotationName() {
            String simple = descriptor.substring(descriptor.lastIndexOf('/') + 1);
            return simple.substring(0, simple.length() - 1);
        }

        /** 这个注解对成员的语义；可写进拒绝理由或审计日志，不必回头读字节码。 */
        public String semantics() {
            return semantics;
        }
    }

    /** 一条成员级注解的记载：注解（{@link Kind}）、成员名、成员描述符、溯源四要素。 */
    public record MemberAnnotation(Kind kind, String member, String descriptor, UmIr.Origin origin) {
        public MemberAnnotation {
            Objects.requireNonNull(kind, "memberAnnotation.kind");
            requireText(member, "memberAnnotation.member");
            requireText(descriptor, "memberAnnotation.descriptor");
            Objects.requireNonNull(origin, "memberAnnotation.origin");
        }

        /** 是否落在方法上：方法描述符一定以 {@code (} 开头，字段描述符一定不是。 */
        public boolean onMethod() {
            return descriptor.startsWith("(");
        }

        /** 拼进未映射声明理由的四要素文本；理由里必须能读出成员、描述符与制品位置。 */
        public String provenance() {
            return "；成员 " + member + " 描述符 " + descriptor + "，溯源 " + origin.pointer() + "（" + kind.semantics() + "）";
        }
    }

    /** 一次增强的结果：声明（未映射条目与注入目标与 {@link MixinClassReader} 一致） + 成员记载（确定性排序）。 */
    public record Enrichment(MixinClassReader.Declared declared, List<MemberAnnotation> members) {
        public Enrichment {
            Objects.requireNonNull(declared, "enrichment.declared");
            members = List.copyOf(Objects.requireNonNull(members, "enrichment.members"));
        }
    }

    private static final Map<String, Kind> KIND_BY_DESCRIPTOR = byDescriptor();

    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;

    private MemberAnnotations() {}

    /**
     * 读一遍 Mixin 类字节码：六个成员级注解记成 {@link MemberAnnotation}，
     * 并把四要素追加到 {@link MixinClassReader} 已给出的对应未映射声明理由里。
     *
     * @param loader     来源加载器标识，写进每条记载的 {@link UmIr.Origin}
     * @param className  Mixin 类全限定名（点分），必须与 {@code classBytes} 里的类名一致
     * @param classEntry 制品内的类条目路径，写进 {@link UmIr.Origin#path()}
     * @param classBytes 类字节码；解析失败由 {@link ClassReader} 抛出，不转换为空结果
     */
    public static Enrichment enrich(String loader, String className, String classEntry, byte[] classBytes) {
        requireText(loader, "loader");
        requireText(className, "className");
        requireText(classEntry, "classEntry");
        Objects.requireNonNull(classBytes, "classBytes");
        MixinClassReader.Declared declared = MixinClassReader.read(className, classBytes);
        Collector collector = new Collector(loader, className, classEntry);
        new ClassReader(classBytes).accept(collector, FLAGS);
        return collector.finish(declared);
    }

    private static Map<String, Kind> byDescriptor() {
        Map<String, Kind> byDescriptor = new LinkedHashMap<>();
        for (Kind kind : Kind.values()) {
            byDescriptor.put(kind.descriptor(), kind);
        }
        return Map.copyOf(byDescriptor);
    }

    /** 把 (声明名, 位置) 拼成匹配键：只有键完全相等才补溯源，避免按理由文本耦合。 */
    private static String provenanceKey(String declaration, String location) {
        return declaration + "|" + location;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("成员记载字段不得为空: " + field);
        }
    }

    private static final class Collector extends ClassVisitor {

        private final String loader;
        private final String className;
        private final String classEntry;
        private final List<MemberAnnotation> members = new ArrayList<>();
        private final Map<String, String> provenance = new LinkedHashMap<>();

        Collector(String loader, String className, String classEntry) {
            super(Opcodes.ASM9);
            this.loader = loader;
            this.className = className;
            this.classEntry = classEntry;
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    recordMember(annotationDescriptor, name, descriptor, className + "#" + name);
                    return null;
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] ex) {
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    recordMember(annotationDescriptor, name, descriptor, className + "#" + name + descriptor);
                    return null;
                }
            };
        }

        /**
         * 成员级注解 → 记载 + 溯源键。
         *
         * @param pointerBase 成员在制品里的位置前缀（{@code 类名#成员名}，方法再带描述符）
         */
        private void recordMember(String annotationDescriptor, String name, String descriptor, String pointerBase) {
            Kind kind = KIND_BY_DESCRIPTOR.get(annotationDescriptor);
            if (kind != null) {
                String pointer = pointerBase + "@" + kind.annotationName();
                MemberAnnotation member =
                        new MemberAnnotation(kind, name, descriptor, new UmIr.Origin(loader, classEntry, pointer));
                members.add(member);
                // 与 MixinClassReader 的定位口径逐一对应：方法级未映射项带 "@注解名" 后缀，字段级不带。
                String unmappedLocation = descriptor.startsWith("(") ? pointer : pointerBase;
                provenance.put(provenanceKey(kind.annotationName(), unmappedLocation), member.provenance());
            }
        }

        Enrichment finish(MixinClassReader.Declared declared) {
            List<MemberAnnotation> sorted = new ArrayList<>(members);
            sorted.sort(Comparator.comparing((MemberAnnotation member) -> member.kind().annotationName())
                    .thenComparing(MemberAnnotation::member)
                    .thenComparing(MemberAnnotation::descriptor)
                    .thenComparing(member -> member.origin().pointer()));
            return new Enrichment(withProvenance(declared), sorted);
        }

        /** 未映射清单原样保留，只把已记载成员的条目理由补上四要素溯源。 */
        private MixinClassReader.Declared withProvenance(MixinClassReader.Declared declared) {
            List<MixinClassReader.Unmapped> enriched = new ArrayList<>();
            for (MixinClassReader.Unmapped item : declared.unmappable()) {
                String evidence = provenance.get(provenanceKey(item.declaration(), item.location()));
                enriched.add(evidence == null
                        ? item
                        : new MixinClassReader.Unmapped(item.declaration(), item.location(), item.reason() + evidence));
            }
            return new MixinClassReader.Declared(
                    declared.className(), declared.targetClasses(), declared.injections(), List.copyOf(enriched));
        }
    }
}
