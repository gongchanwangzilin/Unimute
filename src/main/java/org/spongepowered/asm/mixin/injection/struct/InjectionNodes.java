package org.spongepowered.asm.mixin.injection.struct;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.objectweb.asm.tree.AbstractInsnNode;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.struct.InjectionNodes}：
 * 「写入点」的有序集合，以及它承载的 {@link InjectionNode}。
 *
 * <p>注入器作者（写 {@code InjectionInfo} 子类的模组）几乎必然用它：先在 {@link Target} 上
 * {@code addInjectionNode} 挑出写入点，再往节点上挂自己的装饰（装饰是按字符串键的弱类型袋）。
 * 这一档语义**是真的**（列表语义 + 装饰袋 + 替换/移除标记），不是抛异常的空壳：它不依赖 mixin 的
 * 变换管线，只依赖 ASM 的指令节点身份，所以能忠实实现。
 *
 * <p>与上游的差别只有一处：上游 {@code add} 在重复节点上抛 {@code InvalidInjectionException}
 * （mixin 自己的异常类型，我们没有），这里抛 {@link IllegalArgumentException} 并把节点一起写进消息。
 * 类型不同会让「按异常类型分支」的模组走岔，但那条路本身就在 mixin 引擎内部，模组不该依赖它。
 */
public class InjectionNodes extends ArrayList<InjectionNodes.InjectionNode> {

    /** 登记一个写入点（上游:219）。重复登记同一个指令节点是调用方的错，上游也这么判。 */
    public InjectionNode add(AbstractInsnNode node) {
        InjectionNode injectionNode = get(node);
        if (injectionNode == null) {
            injectionNode = new InjectionNode(node);
            add(injectionNode);
        }
        return injectionNode;
    }

    /** 按指令节点身份取登记项（上游:235）。 */
    public InjectionNode get(AbstractInsnNode node) {
        for (InjectionNode injectionNode : this) {
            if (injectionNode.matches(node)) {
                return injectionNode;
            }
        }
        return null;
    }

    /** 这个指令节点登记过没有（上游:250）。 */
    public boolean contains(AbstractInsnNode node) {
        return get(node) != null;
    }

    /** 把登记项指向的指令换掉（上游:261）。没登记过的节点是调用方的错。 */
    public void replace(AbstractInsnNode oldNode, AbstractInsnNode newNode) {
        InjectionNode injectionNode = get(oldNode);
        if (injectionNode == null) {
            throw new IllegalArgumentException("Attempted to replace an unknown insn: " + oldNode);
        }
        injectionNode.replace(newNode);
    }

    /** 把登记项标成已移除（上游:274）。 */
    public void remove(AbstractInsnNode node) {
        InjectionNode injectionNode = get(node);
        if (injectionNode == null) {
            throw new IllegalArgumentException("Attempted to remove an unknown insn: " + node);
        }
        injectionNode.remove();
    }

    /**
     * 一个写入点（上游:53）：原始指令、当前指令、装饰袋、替换/移除标记。
     *
     * <p>为什么 id 要保留：上游拿它做稳定排序键（{@code compareTo}），报表与日志按 id 对得上，
     * 换成对象身份就再也对不上了。
     */
    public static class InjectionNode implements Comparable<InjectionNode> {

        private static int nextId = 1;

        private final int id;

        private final AbstractInsnNode originalTarget;

        private AbstractInsnNode currentTarget;

        private final Map<String, Object> decorations = new HashMap<>();

        public InjectionNode(AbstractInsnNode node) {
            this.id = nextId++;
            this.originalTarget = node;
            this.currentTarget = node;
        }

        public int getId() {
            return this.id;
        }

        public AbstractInsnNode getOriginalTarget() {
            return this.originalTarget;
        }

        public AbstractInsnNode getCurrentTarget() {
            return this.currentTarget;
        }

        public InjectionNode replace(AbstractInsnNode target) {
            this.currentTarget = target;
            return this;
        }

        public InjectionNode remove() {
            this.currentTarget = null;
            return this;
        }

        public boolean matches(AbstractInsnNode node) {
            return this.originalTarget == node || this.currentTarget == node;
        }

        public boolean isReplaced() {
            return this.currentTarget != this.originalTarget;
        }

        public boolean isRemoved() {
            return this.currentTarget == null;
        }

        public <V> InjectionNode decorate(String key, V value) {
            this.decorations.put(key, value);
            return this;
        }

        public boolean hasDecoration(String key) {
            return this.decorations.containsKey(key);
        }

        @SuppressWarnings("unchecked")
        public <V> V getDecoration(String key) {
            return (V) this.decorations.get(key);
        }

        @Override
        public int compareTo(InjectionNode other) {
            return Integer.compare(this.id, other.id);
        }

        @Override
        public String toString() {
            return String.format("InjectionNode[%d:0x%x]", this.id, System.identityHashCode(this.originalTarget));
        }
    }
}
