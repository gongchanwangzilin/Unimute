package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.objectweb.asm.Type;

/**
 * {@code @Invoker}：把 Mixin 侧的方法合入目标类，方法体变成「调用目标私有方法」，参数与返回值原样转发。
 *
 * <p>语义按上游 {@code InvokerInfo} + {@code AccessorGeneratorMethodProxy}：
 *
 * <ul>
 *   <li><b>目标描述符就是处理器自己的描述符</b>，不做任何放宽：上游 {@code initTarget} 用
 *       {@code new MemberInfo(name, null, this.method.desc)}，定位按「名字 + 描述符」精确匹配。
 *       描述符不同不是「兼容」，是这个成员不存在。</li>
 *   <li><b>目标名</b>取自注解 {@code value}；省略时按方法名前缀推定（{@code call}/{@code invoke} 等，
 *       见 {@link GeneratedNames}）。</li>
 *   <li><b>对象工厂</b>（上游 {@code AccessorType.OBJECT_FACTORY}）：目标是构造器时，合入的方法体是
 *       {@code new} 目标类并调 {@code <init>}。判据与上游一致——名字是 {@code <init>}、目标类的简单名，
 *       或者前缀 {@code new}/{@code create} 推出来的名字正好是目标类简单名。形状要求（{@code static}、
 *       返回目标类）与目标存在性一样在改写期核对。</li>
 *   <li><b>目标存在性在改写期核对</b>：名字 + 描述符在目标类自己的声明里找（上游 {@code locate} 只看
 *       目标类的成员表）。找不到、只有同名但描述符不同、目标是 abstract 各落一条带码拒绝。</li>
 * </ul>
 *
 * <p><b>目标方法是 {@code abstract} 不是拒绝条件</b>：上游 {@code AccessorGeneratorMethodProxy} 不检查
 * {@code ACC_ABSTRACT}，生成的桥就是一次虚调用，落到运行期实现类即可。接口目标的方法按定义全是抽象方法，
 * 拒它等于把整族「{@code @Mixin}(接口) 上的 {@code @Invoker}」判死。接口目标走 {@code INVOKEINTERFACE}。
 *
 * <p><b>上游有、我们尚未落地的两条判据</b>（{@code MixinPreProcessorStandard#attachAccessorMethod:378-410}）：
 * ① 非 {@code static} 的 invoker 声明必须是 {@code abstract}；② {@code static} 的 invoker 声明在多目标
 * {@code @Mixin} 里上游直接判非法（它要按目标给方法改名）。两条都需要解析期读到处理器方法的访问标志，
 * 落点是 {@code InjectionEngine#parseMixin} 的构造点——L4 共享路径，本线程没有动。
 * 另外上游对 {@code static} 的生成方法会过一次 {@code getUniqueName} 改名，我们保留声明时的名字。
 */
final class InvokerParser implements InjectionAnnotationParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/gen/Invoker;";

    /**
     * 上游这两个注解的元素只有两个：{@code value} 与 {@code remap}（{@code Accessor.java:44} 的
     * {@code boolean remap() default true;}）。{@code remap} 允许出现但不解释——与 {@code @Inject.remap}
     * 同一口径：宿主成员名靠装配方的翻译入口解析，注解上的开关对计划没有意义。
     * 把 {@code remap} 判成未知元素会拒绝真实制品里 35 条合法声明（本语料实测）。
     */
    private static final java.util.Set<String> ALLOWED_ELEMENTS = java.util.Set.of("value", "remap");

    /** 上游 {@code AccessorInfo.AccessorName} 的全部前缀：推目标名时整族可用。 */
    private static final List<String> PREFIXES = List.of("get", "is", "set", "call", "invoke", "new", "create");

    /** 只有这两组前缀会被上游判成对象工厂候选。 */
    private static final List<String> FACTORY_PREFIXES = List.of("new", "create");

    /** 上游 {@code Constants.CTOR}。 */
    static final String CONSTRUCTOR = "<init>";

    @Override
    public String descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public InjectionKind kind() {
        return InjectionKind.INVOKER;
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
                    "@Invoker 的元素 " + name + " 未被解释"));
        }
        Optional<String> specified = annotation.text("value");
        List<InjectionPlan> plans = new ArrayList<>();
        for (String targetClass : context.targetClasses()) {
            if (isFactory(specified, context.handlerName(), targetClass)) {
                plans.add(plan(context, targetClass, CONSTRUCTOR,
                        constructorDescriptor(context.handlerDescriptor())));
                continue;
            }
            Optional<String> method = specified
                    .map(name -> translatedName(context, targetClass, name))
                    .or(() -> GeneratedNames.inflect(context.handlerName(), PREFIXES)
                            .map(name -> translatedName(context, targetClass, name)));
            if (method.isEmpty()) {
                rejections.add(new InjectionRejection(
                        InjectionRejectionCode.INVOKER_TARGET_NAME_MISSING,
                        context.mixinClass(),
                        context.handlerMember(),
                        "@Invoker 没写目标名 value，方法名 " + context.handlerName()
                                + " 也不带可识别的前缀（call/invoke 等）后面紧跟大写字母，推不出目标方法"));
                return AnnotationParse.refused(rejections);
            }
            plans.add(plan(context, targetClass, method.get(), context.handlerDescriptor()));
        }
        return new AnnotationParse(plans, rejections);
    }

    /**
     * 目标方法名的翻译：refmap 的键是 {@code name+descriptor}，描述符取处理器的（{@code @Invoker} 的转发
     * 要求描述符逐字一致），所以必须先把两者拼起来翻，再拆回名字。
     */
    private static String translatedName(ParseContext context, String targetClass, String name) {
        return context.memberName(targetClass, name, context.handlerDescriptor());
    }

    private InjectionPlan plan(ParseContext context, String targetClass, String member, String descriptor) {
        return new InjectionPlan(
                targetClass,
                member,
                descriptor,
                kind(),
                context.handlerMember(),
                Optional.empty(),
                Optional.empty(),
                new SourceRef(context.mixinClass(), "@" + annotationName(), context.handlerMember()));
    }

    /**
     * 这个名字是不是构造器调用：{@code @Invoker("<init>")}、{@code @Invoker("目标类简单名")}，
     * 或者 {@code new}/{@code create} 前缀推出来的名字正好是目标类简单名。
     */
    private static boolean isFactory(Optional<String> specified, String handlerName, String targetClass) {
        String simple = GeneratedNames.simpleName(targetClass);
        if (specified.isPresent()) {
            String name = specified.get();
            return CONSTRUCTOR.equals(name) || simple.equals(name)
                    || targetClass.replace('/', '.').equals(name);
        }
        Optional<String> prefixed = GeneratedNames.inflectVerbatim(handlerName, FACTORY_PREFIXES);
        return prefixed.isPresent() && simple.equals(prefixed.get());
    }

    /** 构造器调用的描述符：把处理器的返回类型换成 {@code V}（上游 {@code changeDescriptorReturnType}）。 */
    private static String constructorDescriptor(String handlerDescriptor) {
        Type[] arguments = Type.getArgumentTypes(handlerDescriptor);
        StringBuilder descriptor = new StringBuilder("(");
        for (Type argument : arguments) {
            descriptor.append(argument.getDescriptor());
        }
        return descriptor.append(")V").toString();
    }
}
