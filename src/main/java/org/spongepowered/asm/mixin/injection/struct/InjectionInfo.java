package org.spongepowered.asm.mixin.injection.struct;

import java.lang.annotation.Annotation;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Collection;
import java.util.Set;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.refmap.IMixinContext;
import org.spongepowered.asm.mixin.transformer.MixinTargetContext;
import org.spongepowered.asm.mixin.transformer.TargetClassContext;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.struct.InjectionInfo} 声明面
 * （上游源码 {@code Mixin-0.8.5/src/main/java/org/spongepowered/asm/mixin/injection/struct/InjectionInfo.java}，约 800 行）。
 *
 * <p>为什么必须存在：自定义注入器（{@code @Inject} 之外的注入类型）由模组写一个 {@code InjectionInfo}
 * 子类并 {@code InjectionInfo.register(...)} 登记；mixin 配置插件的回调里也会拿到它。语料里 31 个制品
 * 引用这个类型、1025 处引用点，是引擎类里的第一优先级。
 *
 * <p><b>已声明（逐条对上游）</b>：两个构造器（{@code MixinTargetContext, MethodNode, AnnotationNode}
 * 与多一个 {@code String} 的重载）、{@code parse}:静态工厂、{@code inject}/{@code preInject}/{@code postInject}/
 * {@code prepare}、{@code getInjectorAnnotation}、{@code addCallbackInvocation}、{@code register}:静态、
 * {@code getMethod}/{@code getClassNode}/{@code getAnnotation}/{@code getAnnotationNode}、
 * {@code getContext}/{@code getMixin}（返回 {@link IMixinContext}）、{@code getOrder}、
 * {@code getRegisteredAnnotations}、{@code getTargets}、{@code isValid}，并实现 {@link IMixinContext} 的五个成员。
 *
 * <p><b>语义未实现</b>：所有成员调用即抛 {@link UnsupportedOperationException}。原因是这些成员的语义
 * 就是「按注解算写入点并改字节码」，我们那一层在 {@code dev.unimute.inject/**} 里用 IR 做；在这个垫片里
 * 复刻一套会算出第二份结果，静默分叉。抛而不是返回空集合/null：空集合会让「注入器一次都没匹配到」
 * 与「我们根本没算」看起来一样。
 */
public abstract class InjectionInfo {

    private final MixinTargetContext context;

    private final MethodNode method;

    private final AnnotationNode annotation;

    protected InjectionInfo(MixinTargetContext context, MethodNode method, AnnotationNode annotation) {
        this.context = context;
        this.method = method;
        this.annotation = annotation;
        throw unimplemented("InjectionInfo(MixinTargetContext, MethodNode, AnnotationNode)", "注入器的构造");
    }

    protected InjectionInfo(
            MixinTargetContext context, MethodNode method, AnnotationNode annotation, String injectorType) {
        this(context, method, annotation);
        throw unimplemented("InjectionInfo(MixinTargetContext, MethodNode, AnnotationNode, String)", "注入器的构造");
    }

    private static UnsupportedOperationException unimplemented(String member, String what) {
        return new UnsupportedOperationException(
                "unimute 垫片未实现 InjectionInfo#" + member + "：" + what
                        + "属注入引擎（dev.unimute.inject/**），本垫片只作答声明面");
    }

    /** 上游: {@code parse} —— 按处理器方法上的注解造一个注入器实例。 */
    public static InjectionInfo parse(MixinTargetContext mixin, MethodNode method) {
        throw unimplemented("parse(MixinTargetContext, MethodNode)", "按注解解析注入器");
    }

    /** 上游: 登记一个自定义注入器类型。 */
    public static void register(Class<? extends InjectionInfo> infoClass) {
        throw unimplemented("register(Class)", "注入器登记表");
    }

    /** 上游: 执行注入。 */
    public void inject() {
        throw unimplemented("inject()", "写入点计算与字节码改写");
    }

    /** 上游: 注入前的一次性准备。 */
    public void prepare() {
        throw unimplemented("prepare()", "写入点计算");
    }

    /** 上游: 注入前的回调。 */
    public void preInject() {
        throw unimplemented("preInject()", "写入点计算");
    }

    /** 上游: 注入后的回调。 */
    public void postInject() {
        throw unimplemented("postInject()", "写入点计算");
    }

    /** 上游: 取处理器方法上那条注入注解的原始结构。 */
    public AnnotationNode getInjectorAnnotation(IMixinInfo mixin, MethodNode method) {
        throw unimplemented("getInjectorAnnotation(IMixinInfo, MethodNode)", "注解结构解析");
    }

    /** 上游: 往处理器所在类里追加回调调用。 */
    public void addCallbackInvocation(MethodNode handler) {
        throw unimplemented("addCallbackInvocation(MethodNode)", "回调调用合成");
    }

    /** 上游: 处理器方法。 */
    public MethodNode getMethod() {
        return this.method;
    }

    /** 上游: 处理器方法所在类的结构索引。 */
    public ClassNode getClassNode() {
        throw unimplemented("getClassNode()", "处理器类的结构索引");
    }

    /** 上游: 注入注解的原始结构。 */
    public AnnotationNode getAnnotation() {
        return this.annotation;
    }

    /** 上游: 与 {@link #getAnnotation()} 同源（上游另有一份解析后的句柄，我们还没作）。 */
    public AnnotationNode getAnnotationNode() {
        return this.annotation;
    }

    /** 上游: 正在处理的 mixin 上下文（上游由 {@code SpecialMethodInfo} 持有，这里按同一语义返回构造参数）。 */
    public IMixinContext getMixin() {
        return this.context;
    }

    /** 上游: 与 {@link #getMixin()} 同一个对象（上游 getContext 也返回那个上下文）。 */
    public IMixinContext getContext() {
        return this.context;
    }

    /** 上游: 注入顺序（同优先级下按它排序）。 */
    public int getOrder() {
        throw unimplemented("getOrder()", "注入顺序计算");
    }

    /** 上游: 已登记的注入注解类型集合。 */
    public Set<Class<? extends Annotation>> getRegisteredAnnotations() {
        throw unimplemented("getRegisteredAnnotations()", "注入器登记表");
    }

    /** 上游: 这一次要写入的目标方法集合。 */
    public Collection<Target> getTargets() {
        throw unimplemented("getTargets()", "写入点计算");
    }

    /** 上游: 这条注入信息是否可用。 */
    public boolean isValid() {
        throw unimplemented("isValid()", "注解校验");
    }

    /** 上游: 处理器类的内部名。 */
    public String getClassRef() {
        throw unimplemented("getClassRef()", "处理器类名解析");
    }

    /** 上游: 目标类的内部名。 */
    public String getTargetClassRef() {
        throw unimplemented("getTargetClassRef()", "目标类名解析");
    }

    /** 上游: 目标类上下文。 */
    public TargetClassContext getTarget() {
        throw unimplemented("getTarget()", "目标类上下文");
    }

    /**
     * 机械移植自 Mixin 0.8.5 的 {@code InjectionInfo.AnnotationType}：打在自定义注入器类上，
     * 声明「这个注入器对应哪条注入注解」（{@code @Inject} / {@code @Redirect} / 模组自己的）。
     *
     * <p>语料 25 个制品引用 {@code value()}——自定义注入器注册时它就是键。保留期上游是 {@code RUNTIME}：
     * 注入器在运行期按注解读登记表，写成 CLASS 就注册不上。
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    public @interface AnnotationType {

        /** 上游: 这个注入器处理的注解类型。 */
        Class<? extends Annotation> value();
    }
}
