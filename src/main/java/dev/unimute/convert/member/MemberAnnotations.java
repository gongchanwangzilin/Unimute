package dev.unimute.convert.member;

import dev.unimute.convert.MixinClassReader;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Mixin <b>成员级注解</b>的承载：把 {@code @Shadow}/{@code @Unique}/{@code @Final}/{@code @Mutable}/{@code @Accessor}/
 * {@code @Invoker} 从「整件拒绝」变成「被识别、被记载、不再阻断转换」。
 *
 * <h2>为什么需要单独一层</h2>
 *
 * <p>{@link MixinClassReader} 的能力白名单只覆盖决定注入目标集合的注解；成员级注解描述的是「这个成员相对宿主成员
 * 的身份」（是影子声明、是 Mixin 私有、final 与否、是否生成访问桥），它<b>不改变注入目标集合</b>，
 * 因此旧口径把它记成未映射声明、按 CLS-006 整件拒绝——那是把「我们不理解的语义」和「不影响注入点的语义」混为一谈。
 * 本类把六个成员级注解读成带四要素的记载：<b>注解、成员、描述符、溯源</b>，四者缺一即无法审计这条声明从哪来。
 *
 * <h2>留痕的边界（写出来而不是假装没有）</h2>
 *
 * <p>UMIR v1（{@code schema/umir-v1.schema.json}）没有成员注解槽位，且本轮不允许改动 IR 与 schema。因此：
 *
 * <ul>
 *   <li>{@code @Accessor}/{@code @Invoker} 的行为语义已经由既有映射承载成 {@code ACCESSOR}/{@code INVOKER}
 *       注入目标，本类只补一条成员记载，不重复产出目标；</li>
 *   <li>{@code @Shadow}/{@code @Unique}/{@code @Final}/{@code @Mutable} 不产生注入目标（它们不是注入点），
 *       这一步<b>不做字节码变换</b>，也不伪造一个语义不对的注入目标来「留痕」。其中
 *       {@code @Shadow}/{@code @Final}/{@code @Mutable} 的事实已经落到 IR 的两栏
 *       （{@code MixinClass.shadowMembers} / {@code finalMembers}），由三个转换器消费；</li>
 *   <li><b>成员级 {@code @Unique} 目前没有载体</b>：它说的是「这个成员是 Mixin 私有的，不许并进宿主」，
 *       UMIR v1 没有对应槽位，{@code shadowMembers} 也不能装它——那一栏的语义是「宿主已有这个成员」，
 *       装进来会让下游拿它去宿主里找并报 {@code MERGE_SHADOW_MEMBER_ABSENT}（balm 的
 *       {@code @Accessor @Mutable} 就是这么误报过一次）。所以本条只留在 {@link Enrichment#members()}
 *       与未映射清单里：{@code GapLedger} 按 {@code Unique} 这个稳定键把它分流成能力缺口（我方债、继续加载、
 *       {@code --strict} 才中止），不是整件拒绝。它仍然**没有 IR 载体**——补槽位（L3）之后这条缺口才退役。</li>
 * </ul>
 *
 * <h2>无描述符选择器</h2>
 *
 * <p>{@code @Inject(method = "tick")} 这类缺少描述符的选择器由 {@link MixinClassReader} 一处产出未映射声明，
 * 本类<b>不重复记一次账</b>：条目数在增强前后恒等，只有理由文本被补上成员与描述符溯源。
 * 名字 → 描述符的两步解析属于宿主侧索引（L3），落地时接在读取器那一个产出点上，而不是三个转换器各接一遍。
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

        /** 是否是「影子成员」注解：描述成员相对宿主的身份，转换期承载而不是记缺口。 */
        public boolean isShadowing() {
            return this == SHADOW || this == UNIQUE || this == FINAL || this == MUTABLE;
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

        /** 拼进未映射声明理由的四要素文本：理由里必须能读出成员、描述符与制品位置。 */
        public String provenance() {
            return "；成员 " + member + " 描述符 " + descriptor + "，溯源 " + origin.pointer() + "（" + kind.semantics() + "）";
        }
    }

    /**
     * 一次增强的结果：声明（未映射条目与注入目标与 {@link MixinClassReader} 逐条一致） + 成员记载（确定性排序）
     * + 影子成员清单（{@code name+descriptor}，去重后字典序，填 {@code MixinClass.shadowMembers}）。
     */
    public record Enrichment(
            MixinClassReader.Declared declared,
            List<MemberAnnotation> members,
            List<String> shadowMembers,
            List<String> finalMembers) {
        public Enrichment {
            Objects.requireNonNull(declared, "enrichment.declared");
            members = List.copyOf(Objects.requireNonNull(members, "enrichment.members"));
            shadowMembers = List.copyOf(Objects.requireNonNull(shadowMembers, "enrichment.shadowMembers"));
            finalMembers = List.copyOf(Objects.requireNonNull(finalMembers, "enrichment.finalMembers"));
        }
    }

    private static final Map<String, Kind> KIND_BY_DESCRIPTOR = byDescriptor();

    /**
     * 成员注解在未映射清单里的稳定键：与 {@link MixinClassReader} 的产出点同源，一处定义两处用。
     *
     * <p>成员级 {@code @Unique} 走 {@link MixinClassReader#MEMBER_UNIQUE_DECLARATION}，其余用注解简单名——
     * 类级 {@code @Unique}（{@code MixinClassReader} 的类级分流）仍然用简单名，它有自己的码。
     */
    public static String unmappedDeclaration(Kind kind) {
        return kind == Kind.UNIQUE ? MixinClassReader.MEMBER_UNIQUE_DECLARATION : kind.annotationName();
    }

    /** 注解描述符 → 成员级注解种类；不是这六个之一返回 {@code null}（包外同名注解没有 Mixin 语义）。 */
    public static Kind kindOf(String annotationDescriptor) {
        return KIND_BY_DESCRIPTOR.get(annotationDescriptor);
    }

    /**
     * 承载判据：这个成员身上的成员级注解，其事实是否已经落进 IR 并被产品消费。
     *
     * <p>判据按<b>承载</b>判，不按注解名白名单判：白名单不写理由，下一手的人就会以为它安全，而它已经不成立了。
     * 三条载体各自的落点与消费点：
     *
     * <ul>
     *   <li>{@code @Shadow} / {@code @Final} / {@code @Mutable}（非生成桥）→ {@code shadowMembersOf} 填
     *       {@code MixinClass.shadowMembers}，由 {@code FabricConverter:1681} /
     *       {@code forge/ForgeConverter:1562} / {@code NeoForgeConverter:1249} 的
     *       {@code RefMap#renameMembersExact} 消费（影子成员换名）；</li>
     *   <li>{@code @Final} → {@code finalMembersOf} 填 {@code MixinClass.finalMembers}，同一批换名点
     *       {@code FabricConverter:1684} / {@code ForgeConverter:1569} / {@code NeoForgeConverter:1252}；</li>
     *   <li>{@code @Accessor} / {@code @Invoker} → 桥本身由我们生成，目标已在
     *       {@link MixinClassReader} 的 {@code GENERATED_ACCESSORS} 里落成 {@code ACCESSOR}/{@code INVOKER}
     *       注入目标；{@code @Accessor("x") @Mutable setX(int)} 里的 {@code @Mutable} 说的就是这条桥，
     *       宿主字段那一侧由那条注入目标的 value 承载。</li>
     * </ul>
     *
     * <p>返回 {@code false} 说明事实没有载体（成员级 {@code @Unique}）：那是缺口，不许当成已承载。
     */
    public static boolean carriesMemberFacts(Set<Kind> kindsOnMember) {
        if (kindsOnMember.contains(Kind.ACCESSOR) || kindsOnMember.contains(Kind.INVOKER)) {
            return true;
        }
        return claimsHostMember(kindsOnMember);
    }

    /** 「宿主里已经有这个成员」：{@code @Shadow} 直接证据；{@code @Final}/{@code @Mutable} 且不是生成桥。 */
    private static boolean claimsHostMember(Set<Kind> kinds) {
        if (kinds.contains(Kind.SHADOW)) {
            return true;
        }
        boolean generator = kinds.contains(Kind.ACCESSOR) || kinds.contains(Kind.INVOKER);
        return !generator && (kinds.contains(Kind.FINAL) || kinds.contains(Kind.MUTABLE));
    }

    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;

    private MemberAnnotations() {}

    /**
     * 读一遍 Mixin 类字节码：六个成员级注解记成 {@link MemberAnnotation}，并把同一份四要素追加到
     * {@link MixinClassReader} 已给出的对应未映射声明理由里。
     *
     * <p>未映射清单的条目数、声明名、位置一律与 {@link MixinClassReader#read} 逐条一致：本类只补理由文本，
     * 不增删条目。
     *
     * <p><b>裸名选择器（{@code method = "tick"}）在转换期不作为未承载声明上报</b>：它是上游合规写法，
     * 读取器把它原样下发成一条注入，落点数量由 preflight 的 selector 解析按宿主索引判（只有名字没有描述符 →
     * {@code dev.unimute.host.ViewTargetRegistry} 产出 {@code MIXIN_TARGET_MEMBER_AMBIGUOUS}，通配量词 →
     * {@code MIXIN_TARGET_WILDCARD_UNSUPPORTED}，都是我方债、继续加载并逐条点名）。转换期把它记成缺口会
     * 把「我们还没做多值落点」写成模组的债；在转换层拒绝更是误杀——`method = "tick"` 换到别的宿主上本来能应用。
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
            String pointerBase = className + "#" + name + descriptor;
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    recordMember(annotationDescriptor, name, descriptor, pointerBase);
                    return null;
                }
            };
        }

        /**
         * 成员级注解 → 记载 + 溯源键。
         *
         * @param pointerBase 成员在制品里的位置前缀：{@code 类名#字段名}，方法再带描述符
         */
        private void recordMember(String annotationDescriptor, String name, String descriptor, String pointerBase) {
            for (Kind kind : Kind.values()) {
                if (!kind.descriptor().equals(annotationDescriptor)) {
                    continue;
                }
                String pointer = pointerBase + "@" + kind.annotationName();
                MemberAnnotation member =
                        new MemberAnnotation(kind, name, descriptor, new UmIr.Origin(loader, classEntry, pointer));
                members.add(member);
                // 与 MixinClassReader 的定位口径逐一对应：方法级未映射项带 "@注解名" 后缀，字段级不带。
                String unmappedLocation = descriptor.startsWith("(") ? pointer : pointerBase;
                provenance.put(provenanceKey(unmappedDeclaration(kind), unmappedLocation), member.provenance());
                return;
            }
        }

        Enrichment finish(MixinClassReader.Declared declared) {
            List<MemberAnnotation> sorted = new ArrayList<>(members);
            sorted.sort(Comparator.comparing((MemberAnnotation member) -> member.kind().annotationName())
                    .thenComparing(MemberAnnotation::member)
                    .thenComparing(MemberAnnotation::descriptor)
                    .thenComparing(member -> member.origin().pointer()));
            return new Enrichment(
                    withProvenance(declared), sorted, shadowMembersOf(sorted), finalMembersOf(sorted));
        }

        /**
         * 未映射清单原样保留，只给已记载成员的条目补上四要素溯源；注入目标与留痕清单都原样带过——
         * 本层不增删条目，条目数在这里是恒等式。
         */
        /**
         * 影子成员 = 「宿主里已经有这个成员」的声明，写法与 IR 的成员键一致（见 {@link #identity}）。
         *
         * <p>判定按成员归并后看它身上有哪几个注解，而不是逐条注解各自算一次：
         * {@code @Shadow} 是直接证据；{@code @Final}/{@code @Mutable} 只有在**不是**生成器桥
         * （{@code @Accessor}/{@code @Invoker}）时才算——balm 的 {@code @Accessor("x") @Mutable setX(int)}
         * 那句 {@code @Mutable} 修饰的是生成桥，宿主里对应的是字段 {@code x}，不是方法 {@code setX(I)V}；
         * 把它算成影子成员，下游就会拿 {@code setX(I)V} 去宿主里找并报 {@code MERGE_SHADOW_MEMBER_ABSENT}。
         */
        private List<String> shadowMembersOf(List<MemberAnnotation> sorted) {
            java.util.TreeSet<String> identities = new java.util.TreeSet<>();
            for (Map.Entry<String, java.util.Set<Kind>> member : kindsByMember(sorted).entrySet()) {
                if (!claimsHostMember(member.getValue())) {
                    continue;
                }
                identities.add(member.getKey());
            }
            return List.copyOf(identities);
        }

        /**
         * 成员身份 → 它身上的成员级注解集合。
         *
         * <p>同一个成员可以同时带 {@code @Shadow}、{@code @Final}、{@code @Mutable}（真实语料里极常见），
         * 逐条注解各算一次会把同一个成员写三遍，也会让「这是生成桥」这条判断丢失上下文。
         */
        private static Map<String, java.util.Set<Kind>> kindsByMember(List<MemberAnnotation> sorted) {
            Map<String, java.util.Set<Kind>> byMember = new java.util.LinkedHashMap<>();
            for (MemberAnnotation member : sorted) {
                byMember.computeIfAbsent(identity(member.member(), member.descriptor()),
                                key -> java.util.EnumSet.noneOf(Kind.class))
                        .add(member.kind());
            }
            return byMember;
        }

        /**
         * {@code finalMembers} = 带 {@code @Final} 的成员，写法与 {@code shadowMembers} 相同。
         *
         * <p>为什么必须单列一槽而不是并进 {@code shadowMembers}：{@code @Final} 是<b>方法级</b>事实——
         * 它说的是「这个成员在宿主里是 final，同落点上由我定」，注入层拿它算生效优先级
         * （{@code MixinClass.effectivePriority(config, member)} 里最高的一档）。并进影子成员清单，
         * 这条方法级事实会被下游当成类级事实，同一个类在别的成员上也被判成最高优先级——抢占顺序与上游相反，
         * 而且不会有任何报错。
         */
        private List<String> finalMembersOf(List<MemberAnnotation> sorted) {
            java.util.TreeSet<String> identities = new java.util.TreeSet<>();
            for (Map.Entry<String, java.util.Set<Kind>> member : kindsByMember(sorted).entrySet()) {
                // 生成桥上的 @Final 说的是「访问器方法本身不可覆写」，与宿主成员的 final 语义无关。
                boolean generator = member.getValue().contains(Kind.ACCESSOR) || member.getValue().contains(Kind.INVOKER);
                if (member.getValue().contains(Kind.FINAL) && !generator) {
                    identities.add(member.getKey());
                }
            }
            return List.copyOf(identities);
        }

        /**
         * 成员身份写法：字段 {@code name:descriptor}、方法 {@code name(descriptor)prefix}，与 IR 成员键、
         * 宿主索引与预检解析器**同一种**。
         *
         * <p>此前这里是 {@code name + descriptor} 直接拼接（{@code field_5178Lorg/slf4j/Logger;}、
         * {@code hasCustomFoliageColorZ}）。那个写法谁也解析不了：预检把它报成
         * {@code MIXIN_TARGET_MEMBER_MALFORMED}，refmap 的裸名键（{@code "x"}）按名字也匹配不上，
         * 于是 @Shadow 的换名这一步对全部 Forge 制品都是空转——「产物看起来成功了，读它的那一方一个字节都没变」。
         */
        private static String identity(String member, String descriptor) {
            return descriptor.startsWith("(") ? member + descriptor : member + ":" + descriptor;
        }

        private MixinClassReader.Declared withProvenance(MixinClassReader.Declared declared) {
            List<MixinClassReader.Unmapped> enriched = new ArrayList<>();
            for (MixinClassReader.Unmapped item : declared.unmappable()) {
                String evidence = provenance.get(provenanceKey(item.declaration(), item.location()));
                // 只补溯源，不增删条目。已经落进 shadowMembers / finalMembers 的成员事实不会出现在这份清单里：
                // 那是同一件事记两遍，而清单非空即 CLS-006 整件拒绝——重复记账会把正常制品判死。
                // 仍留在清单里的成员级条目只有没有载体的 @Unique（见 carriesMemberFacts）。
                enriched.add(evidence == null
                        ? item
                        : new MixinClassReader.Unmapped(item.declaration(), item.location(), item.reason() + evidence));
            }
            return new MixinClassReader.Declared(
                    declared.className(),
                    declared.targetClasses(),
                    declared.injections(),
                    List.copyOf(enriched),
                    declared.ignoredAnnotations(),
                    declared.optional(),
                    declared.side());
        }
    }

    private static String simpleName(String annotationDescriptor) {
        String withoutPackage = annotationDescriptor.substring(annotationDescriptor.lastIndexOf('/') + 1);
        return withoutPackage.substring(0, withoutPackage.length() - 1);
    }
}
