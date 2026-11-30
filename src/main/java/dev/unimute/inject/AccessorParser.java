package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.objectweb.asm.Type;

/**
 * {@code @Accessor}：把 Mixin 侧的方法合入目标类，方法体变成「读/写目标字段」。
 *
 * <p>语义按上游 {@code AccessorInfo} + {@code AccessorGeneratorFieldGetter/Setter}：
 *
 * <ul>
 *   <li><b>形状决定方向</b>：无参且返回非 {@code void} 是 getter；单参（任意类型）且返回 {@code void}
 *       是 setter。其余形状一律拒绝——<b>单参且有返回值在上游也是非法</b>（{@code initType} 判 getter，
 *       {@code initTargetFieldType} 随即因「必须 0 个参数」抛出），所以这里不许静默选一个方向。</li>
 *   <li><b>目标字段名</b>取自注解 {@code value}；省略时按方法名前缀推定（四组前缀并集，见
 *       {@link GeneratedNames}）。两者都拿不到就是 {@link InjectionRejectionCode#ACCESSOR_FIELD_MISSING}。</li>
 *   <li><b>字段描述符由形状给出</b>：getter 取返回类型，setter 取唯一参数类型。定位字段一律
 *       「名字 + 描述符」，不按名字单独匹配。</li>
 *   <li><b>存在性在改写期核对</b>：解析期只产出计划（计划层拿到的宿主清单只有方法表），
 *       字段是否真的存在、描述符是否一致、目标是不是 {@code final}，都由
 *       {@link dev.unimute.inject.gen.GeneratedMemberTransform} 在拿到目标类字节后逐条核对，
 *       失败落成带码的拒绝——上游对这三个形态都是硬失败，不许宽容。</li>
 * </ul>
 *
 * <p><b>上游有、我们尚未落地的两条判据</b>（{@code MixinPreProcessorStandard#attachAccessorMethod:378-410}）：
 * ① 非 {@code static} 的 accessor 声明必须是 {@code abstract}，否则上游抛
 * {@code InvalidAccessorException}；② {@code static} 的 accessor 声明在<b>多目标</b>
 * {@code @Mixin} 里上游直接判非法（它要按目标改名，一个名字服务不了两个目标）。两条都需要在解析期
 * 读到处理器方法的访问标志（{@code ParseContext} 目前只带名字与描述符），落点是
 * {@code InjectionEngine#parseMixin} 的构造点——那是 L4 共享路径，本线程没有动。语料里没有这两类形态
 * （接口里的静态 accessor 按 Java 规则必然带方法体，那条上游是放行的）。
 */
final class AccessorParser implements InjectionAnnotationParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";

    /**
     * 上游这两个注解的元素只有两个：{@code value} 与 {@code remap}（{@code Accessor.java:44} 的
     * {@code boolean remap() default true;}）。{@code remap} 允许出现但不解释——与 {@code @Inject.remap}
     * 同一口径：宿主成员名靠装配方的翻译入口解析，注解上的开关对计划没有意义。
     * 把 {@code remap} 判成未知元素会拒绝真实制品里 35 条合法声明（本语料实测）。
     */
    private static final java.util.Set<String> ALLOWED_ELEMENTS = java.util.Set.of("value", "remap");

    /**
     * 推目标名用的前缀表：<b>全部四组并集</b>，不是「@Accessor 只有 get/is/set」。
     *
     * <p>上游 {@code AccessorInfo.AccessorName.PATTERN}（{@code AccessorInfo.java:149}）由
     * {@code getPrefixList()} 拼出<b>四个</b> {@code AccessorType} 的并集
     * （{@code get|is|set|call|invoke|new|create}），所有注解共用这一个正则；前缀与注解类型不匹配时
     * {@code inflectTarget}（{@code AccessorInfo.java:402}）只在 verbose 下打一条警告，<b>照样返回推出的名字</b>。
     * 所以 {@code @Accessor} 写成 {@code callFoo()} 上游会去读写字段 {@code foo}，我们按 {@code get|is|set}
     * 收窄就会把它判成「推不出目标名」——那是误杀（正常模组被判死），不是更严谨。
     */
    private static final List<String> PREFIXES =
            List.of("get", "is", "set", "call", "invoke", "new", "create");

    @Override
    public String descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public InjectionKind kind() {
        return InjectionKind.ACCESSOR;
    }

    @Override
    public AnnotationParse parse(ParseContext context, AnnotationElements annotation) {
        List<InjectionRejection> rejections = new ArrayList<>();
        for (String name : annotation.names()) {
            if (ALLOWED_ELEMENTS.contains(name)) {
                continue;
            }
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    context.mixinClass(),
                    context.handlerMember(),
                    "@Accessor 的元素 " + name + " 未被解释"));
        }
        Optional<String> fieldDescriptor = fieldDescriptor(context.handlerDescriptor());
        if (fieldDescriptor.isEmpty()) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.ACCESSOR_SHAPE_UNSUPPORTED,
                    context.mixinClass(),
                    context.handlerMember(),
                    "@Accessor 处理器 " + context.handlerMember() + " 不是上游认可的两种形状之一："
                            + "getter 必须无参且有返回值，setter 必须单参且返回 void；"
                            + "单参又有返回值的形态在上游被视为非法（不会替你选一个方向）"));
            return AnnotationParse.refused(rejections);
        }
        Optional<String> field = annotation.text("value")
                .or(() -> GeneratedNames.inflect(context.handlerName(), PREFIXES));
        if (field.isEmpty()) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.ACCESSOR_FIELD_MISSING,
                    context.mixinClass(),
                    context.handlerMember(),
                    "@Accessor 没写字段名 value，方法名 " + context.handlerName()
                            + " 也不带上游前缀（get/is/set/call/invoke/new/create）后面紧跟大写字母，"
                            + "推不出目标字段"));
            return AnnotationParse.refused(rejections);
        }
        List<InjectionPlan> plans = new ArrayList<>();
        for (String targetClass : context.targetClasses()) {
            // 字段名走成员翻译：制品里写的常是 mojmap 名（`babyHeadScale`），宿主索引是 intermediary
            // （`field_20918:F`），refmap 就是这两者之间的那张表。不翻就会把存在的字段报成不存在。
            plans.add(new InjectionPlan(
                    targetClass,
                    context.memberName(targetClass, field.get(), fieldDescriptor.get()),
                    fieldDescriptor.get(),
                    kind(),
                    context.handlerMember(),
                    Optional.empty(),
                    Optional.empty(),
                    new SourceRef(context.mixinClass(), "@" + annotationName(), context.handlerMember())));
        }
        return new AnnotationParse(plans, rejections);
    }

    /** getter 取返回类型、setter 取唯一参数类型；上游不认的形状返回空。 */
    private static Optional<String> fieldDescriptor(String handlerDescriptor) {
        Type method = Type.getMethodType(handlerDescriptor);
        Type[] arguments = method.getArgumentTypes();
        Type returned = method.getReturnType();
        if (arguments.length == 0 && returned.getSort() != Type.VOID) {
            return Optional.of(returned.getDescriptor());
        }
        if (arguments.length == 1 && returned.getSort() == Type.VOID) {
            return Optional.of(arguments[0].getDescriptor());
        }
        return Optional.empty();
    }
}
