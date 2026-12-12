package org.spongepowered.asm.mixin.injection.code;

import java.util.List;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.injection.struct.InjectionInfo;
import org.spongepowered.asm.mixin.injection.struct.Target;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.code.Injector} 声明面：
 * 所有注入器的基类（{@code @Inject}/{@code @Redirect}/{@code @Modify*} 各自是它的子类）。
 *
 * <p>语料 31 个制品、430 处引用——自定义注入器的模组必然写一个 {@code Injector} 子类并实现
 * {@code inject(Target, List)}，所以这个类型必须在。
 *
 * <p><b>已实现</b>：{@code getInfo?} 之外的字段访问——{@link #info}、{@link #methodNode}、{@link #target}
 * 与 {@link InjectorData} 的 {@code captureTargetArgs}/{@code coerceReturnType}，以及
 * {@code getTarget()}、{@code getMethod()}. 这些只是承载数据，语义即「读到自己构造时拿到的东西」。
 *
 * <p><b>未实现、调用即抛</b>：{@code inject}、{@code invokeHandler}、{@code sanityCheck}、
 * {@code findTargetNode}、{@code getInjectorDesc}。它们就是「按写入点改字节码」，那一层在
 * {@code dev.unimute.inject/**} 里用 IR 做；垫片里再造一份会静默分叉。
 */
public abstract class Injector {

    /** 上游: 这条注入器所属的注入信息。 */
    protected final InjectionInfo info;

    /** 上游: 本次写入的目标方法。 */
    protected Target target;

    /** 上游: 注入器作为处理器的方法节点。 */
    protected MethodNode methodNode;

    protected Injector(InjectionInfo info, String methodName) {
        this.info = info;
        throw unimplemented("Injector(InjectionInfo, String)",
                "注入器构造要解析处理器方法并建立写入上下文");
    }

    private static UnsupportedOperationException unimplemented(String member, String what) {
        return new UnsupportedOperationException("unimute 垫片未实现 Injector#" + member + "：" + what
                + "属注入引擎（dev.unimute.inject/**），本垫片只作答声明面");
    }

    /** 未实现：见类注释。 */
    public void inject(Target target, List<AbstractInsnNode> nodes) {
        throw unimplemented("inject(Target, List)", "写入点落实");
    }

    /** 未实现：见类注释。 */
    protected AbstractInsnNode invokeHandler(InsnList insns) {
        throw unimplemented("invokeHandler(InsnList)", "回调调用合成");
    }

    /** 上游: 这条注入信息。 */
    public InjectionInfo getInfo() {
        return this.info;
    }

    /** 上游: 处理器方法。 */
    public MethodNode getMethod() {
        return this.methodNode;
    }

    /**
     * 上游 {@code Injector.InjectorData}：注入器从 {@code @Inject} 等注解里读出的两个开关。
     *
     * <p><b>已知边界（审计器把它叫 write-only，判得对）</b>：这两个字段在我们这里**没有任何读者**。
     * 上游的读者是注入器的字节码生成（{@code RedirectInjector}/{@code ModifyArgInjector}：处理器返回值按
     * {@code coerceReturnType} 强转、按 {@code captureTargetArgs} 截取实参），那部分在我们仓里归注入引擎
     * （{@code inject/**}），不在本垫片。所以 {@code coerceReturnType=true} 目前**不会让注入真的强转**，
     * 失败形态是最恶劣的一种：不报错、不缺功能、静默按错的类型走。
     * <b>这是已知边界，不是待办</b>（`docs/known-gaps.md` 第八节）：读者在注入引擎一侧，本类补 getter
     * 也补不出行为。重新评估的触发条件**可机械判定**，只此一条即成立——存在一件参评真实制品，其中一条
     * {@code @Redirect}/{@code @ModifyArg} 处理器满足
     * {@code Type.getReturnType(handler.descriptor()) != Type.getReturnType(calledDescriptor)}。
     * 那一刻即「我们静默按错类型走」的充分条件，不必等崩溃观测；命中才在引擎的调用点接 coerce 并配真实制品用例。
     * 在此之前不许在这里挂一个不存在的码当承诺（这里曾经挂着 {@code INJECT_RETURN_UNCOERCED}，码表里没有它）。
     */
    protected static class InjectorData {

        /** 上游: 要捕获的目标形参个数。 */
        protected int captureTargetArgs = 0;

        /** 上游: 返回值是否按处理器签名强转。 */
        protected boolean coerceReturnType = false;

        protected InjectorData(Target target, String returnType) {
            if (target != null) {
                Type type = returnType == null ? null : Type.getType(returnType);
                this.coerceReturnType = type != null && !"V".equals(type.getDescriptor());
            }
        }
    }
}
