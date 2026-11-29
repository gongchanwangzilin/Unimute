package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.objectweb.asm.Type;

/**
 * {@code @Accessor}：为宿主字段生成 getter / setter。
 *
 * <p><b>部分支持</b>，边界写在这里：
 *
 * <ul>
 *   <li>必须写显式的字段名（{@code @Accessor("mouseX")}）。Mixin 允许省略 value 并从方法名推导
 *       （{@code getMouseX} → {@code mouseX}），那是另一套命名规则，骨架不猜，按
 *       {@link InjectionRejectionCode#ACCESSOR_FIELD_MISSING} 拒绝。</li>
 *   <li>处理器形状只认两种：无参且返回非 void 的 getter、单参且返回 void 的 setter。字段描述符由这个形状给出：
 *       getter 取返回类型，setter 取参数类型。其它描述符形状（多参、无返回值 getter、带返回值 setter）拒绝。
 *       静态与否不参与判定——那属于运行期绑定方式，不改变计划里的字段定位。</li>
 *   <li><b>不校验字段存在性</b>：宿主清单只有方法表，没有字段表。这条边界是显式的——计划如实描述
 *       "要访问哪个字段"，字段是否真的存在留给后续接上字段索引的那一步，而不是在这里用"类存在"冒充"字段存在"。</li>
 * </ul>
 */
final class AccessorParser implements InjectionAnnotationParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";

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
            if (!"value".equals(name)) {
                rejections.add(new InjectionRejection(
                        InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                        context.mixinClass(),
                        context.handlerMember(),
                        "@Accessor 的元素 " + name + " 在本骨架里未被解释"));
            }
        }
        Optional<String> field = annotation.text("value");
        if (field.isEmpty()) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.ACCESSOR_FIELD_MISSING,
                    context.mixinClass(),
                    context.handlerMember(),
                    "@Accessor 缺少显式字段名 value；骨架不推断 getX/isX/setX 的命名映射"));
            return AnnotationParse.refused(rejections);
        }
        Optional<String> fieldDescriptor = fieldDescriptor(context.handlerDescriptor());
        if (fieldDescriptor.isEmpty()) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.ACCESSOR_SHAPE_UNSUPPORTED,
                    context.mixinClass(),
                    context.handlerMember(),
                    "@Accessor 处理器 " + context.handlerMember()
                            + " 既不是无参 getter 也不是单参 setter，无法确定字段类型"));
            return AnnotationParse.refused(rejections);
        }
        List<InjectionPlan> plans = new ArrayList<>();
        for (String targetClass : context.targetClasses()) {
            plans.add(new InjectionPlan(
                    targetClass,
                    field.get(),
                    fieldDescriptor.get(),
                    kind(),
                    context.handlerMember(),
                    Optional.empty(),
                    Optional.empty(),
                    new SourceRef(context.mixinClass(), "@" + annotationName(), context.handlerMember())));
        }
        return new AnnotationParse(plans, rejections);
    }

    /** getter 取返回类型、setter 取唯一参数类型；其余形状返回空。 */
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
