package org.spongepowered.asm.mixin.injection.struct;

import java.util.Iterator;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.struct.Target} 声明面。
 *
 * <p>这是注入器作者接触最多的对象：一个「准备被写入的方法」+ 它的指令表 + 局部变量表。
 * 上游 {@code Target} 就是 ASM 的那几样东西的封装，外加「写入点已登记」的那张表。
 *
 * <p><b>已实现</b>：{@code iterator}（上游: 遍历指令表）、{@code indexOf}、{@code compareTo}、
 * {@code getCallbackInfoClass}（返回上游常量 {@code org/spongepowered/asm/mixin/injection/callback/CallbackInfo}）、
 * {@code addInjectionNode}/{@code getInjectionNode}（走 {@link InjectionNodes}，列表语义已在那边落地）。
 *
 * <p><b>未实现、调用即抛 {@link UnsupportedOperationException}</b>：{@code insertBefore}、{@code replaceNode}、
 * {@code wrapNode}、{@code addLocalVariable}、{@code allocateLocal(s)}、{@code extendStack}、
 * {@code findInitNodeFor}、{@code getArgIndices}。这些都要「按目标方法的帧形态算栈与槽位」——
 * 那正是我们注入引擎（{@code dev.unimute.inject/**}）自己做的那一层，用两套算法算同一次变换会静默分叉。
 * 抛而不是空转，理由同其它垫片：假值会让注入结果错在别处。
 */
public class Target implements Comparable<Target>, Iterable<AbstractInsnNode> {

    /** 目标方法的指令表（上游同名字段）。 */
    public final InsnList insns;

    /** 目标方法（上游同名字段）。 */
    public final MethodNode method;

    /** 目标类（上游同名字段）。 */
    public final ClassNode classNode;

    /** 目标方法是否静态（上游同名字段）。 */
    public final boolean isStatic;

    /** 目标方法的返回类型（上游同名字段）。 */
    public final Type returnType;

    /** 目标方法的形参类型（上游同名字段）。 */
    public final Type[] arguments;

    private final InjectionNodes injectionNodes = new InjectionNodes();

    private Target(ClassNode classNode, MethodNode method) {
        this.classNode = classNode;
        this.method = method;
        this.insns = method.instructions;
        this.isStatic = (method.access & org.objectweb.asm.Opcodes.ACC_STATIC) != 0;
        this.returnType = Type.getReturnType(method.desc);
        this.arguments = Type.getArgumentTypes(method.desc);
    }

    /** 上游的工厂在 mixin 引擎内部；模组不该自己造 Target，所以这里抛。 */
    public static Target of(ClassNode classNode, MethodNode method) {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target.of(ClassNode, MethodNode)："
                + "写节点的构造属注入引擎（dev.unimute.inject/**），模组侧拿到的是引擎交过来的实例");
    }

    @Override
    public Iterator<AbstractInsnNode> iterator() {
        return this.insns.iterator();
    }

    /** 这条指令在方法里的下标（上游: indexOf）；不在表里返回 -1（与 {@link InsnList#indexOf} 一致）。 */
    public int indexOf(AbstractInsnNode node) {
        return this.insns.indexOf(node);
    }

    /** 上游常量：回调信息的内部名。 */
    public String getCallbackInfoClass() {
        return "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
    }

    /** 登记一个写入点（上游:265）。 */
    public InjectionNodes.InjectionNode addInjectionNode(AbstractInsnNode node) {
        return this.injectionNodes.add(node);
    }

    /** 取一个已登记的写入点（上游:276）；没登记返回 {@code null}。 */
    public InjectionNodes.InjectionNode getInjectionNode(AbstractInsnNode node) {
        return this.injectionNodes.get(node);
    }

    /** 未实现：见类注释。 */
    public void insertBefore(InjectionNodes.InjectionNode injectionNode, InsnList insns) {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#insertBefore：见 Target 类注释");
    }

    /** 未实现：见类注释。 */
    public void replaceNode(AbstractInsnNode oldNode, AbstractInsnNode newNode) {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#replaceNode：见 Target 类注释");
    }

    /** 未实现：见类注释。 */
    public void wrapNode(AbstractInsnNode node, AbstractInsnNode inside, InsnList start, InsnList end) {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#wrapNode：见 Target 类注释");
    }

    /** 未实现：见类注释。 */
    public void addLocalVariable(int index, String name, String desc) {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#addLocalVariable：见 Target 类注释");
    }

    /** 未实现：见类注释。 */
    public int allocateLocal() {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#allocateLocal：见 Target 类注释");
    }

    /** 未实现：见类注释。 */
    public int allocateLocals(int count) {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#allocateLocals：见 Target 类注释");
    }

    /** 未实现：见类注释。 */
    public Extension extendStack() {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#extendStack：见 Target 类注释");
    }

    /** 未实现：见类注释。 */
    public MethodInsnNode findInitNodeFor(TypeInsnNode node) {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#findInitNodeFor：见 Target 类注释");
    }

    /** 未实现：见类注释。 */
    public int[] getArgIndices() {
        throw new UnsupportedOperationException("unimute 垫片未实现 Target#getArgIndices：见 Target 类注释");
    }

    @Override
    public int compareTo(Target other) {
        int byClass = this.classNode.name.compareTo(other.classNode.name);
        return byClass != 0 ? byClass : this.method.name.compareTo(other.method.name);
    }

    /** 上游的栈/局部变量扩展句柄（{@code Target.Extension}）。成员未实现，见类注释。 */
    public class Extension {

        private final boolean locals;

        private Extension(boolean locals) {
            this.locals = locals;
        }

        public boolean isLocals() {
            return this.locals;
        }

        /** 未实现：见 {@link Target} 类注释。 */
        public Extension add() {
            throw new UnsupportedOperationException("unimute 垫片未实现 Target.Extension#add：见 Target 类注释");
        }

        /** 未实现：见 {@link Target} 类注释。 */
        public Extension add(int size) {
            throw new UnsupportedOperationException("unimute 垫片未实现 Target.Extension#add(int)：见 Target 类注释");
        }

        /** 未实现：见 {@link Target} 类注释。 */
        public Extension set(int size) {
            throw new UnsupportedOperationException("unimute 垫片未实现 Target.Extension#set(int)：见 Target 类注释");
        }
    }

}
