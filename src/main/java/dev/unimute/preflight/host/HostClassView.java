package dev.unimute.preflight.host;

import java.util.Optional;
import java.util.Set;

/**
 * 一次加载里「类都在哪儿、叫什么、成员长什么样」的唯一视图。
 *
 * <h2>为什么要有这个类型</h2>
 *
 * <p>宿主名字不由我们决定：一件制品的 mixin 目标可能整包写 intermediary、另一件整包写 mojmap，
 * 还有一件（BadOptimizations）同包里双写两套。45 件语料里 10 件的 mixin 目标一个 mojmap 名都没有。
 * 三个落点（{@code RuntimeKernel}、{@code LoaderMain} 的预检索引、{@code InjectionEngine.apply}）
 * 各自只答一种名字时，同一个事实有三种答案，而每一种「查不到」都会被写成「模组的目标不存在」。
 *
 * <p>所以：<b>一份条目答三个名字</b>，且由 {@code preflight/host/**} 建一份，其它层只读这一个对象。
 * 裸字节表（{@code Map<String, byte[]>}）在结构上就不可能让 mojmap 目标解析成功——那不是模组的问题，
 * 是接口给错了形态。
 *
 * <h2>三种结局必须可区分</h2>
 *
 * <p>{@link Lookup} 有三档：命中（回去重名）、三个命名空间都没有（模组的事）、索引没覆盖（我们的事）。
 * 三合一就是假缺口的源头：把「我们没索引到」写成「目标不存在」，是这套系统里最贵的一类错。
 */
public interface HostClassView {

    /** 本次加载会定义的全部类（内部名，{@code a/b/C}），唯一一份，升序。 */
    Set<String> internalNames();

    /**
     * 按内部名取字节。
     *
     * @return {@code null} 表示这个内部名不在本次加载里（调用方按 {@link #resolve} 的结论区分是谁的事）
     */
    byte[] bytesOf(String internalName);

    /**
     * 接受混淆名 / intermediary / mojmap 任一写法，答内部名。三结局见 {@link Lookup}。
     */
    Lookup resolve(String anyName);

    /**
     * 成员级同样三答：成员名在三个命名空间里任一写法命中即算命中；定位键仍是 {@code name + descriptor}。
     *
     * @param ownerAnyName 目标类，任一命名空间写法
     * @param name         成员名（方法或字段）
     * @param descriptor   方法描述符 {@code (…)T} 或字段描述符 {@code L…;} / {@code I}
     */
    MemberLookup resolveMember(String ownerAnyName, String name, String descriptor);

    /** 类级三结局。 */
    sealed interface Lookup {

        /** 命中：{@code anyName} 是 {@code internalName} 的写法之一（{@code namespace} 说明是哪一套）。 */
        record Hit(String internalName, String namespace) implements Lookup {}

        /** 三个命名空间都没有这个名字：我们的视野是完整的，所以这是对模组目标的正面否定。 */
        record Absent(String anyName) implements Lookup {}

        /** 我们答不了：索引没覆盖到、或没有映射表可供投影。**这一档不许写成「不存在」**。 */
        record Uncovered(String anyName, String reason) implements Lookup {}
    }

    /** 成员坐标：类（内部名）+ 成员名 + 描述符。 */
    record MemberRef(String owner, String name, String descriptor) {}

    /** 成员级三结局。 */
    sealed interface MemberLookup {

        /** 命中，且给出宿主里真实的 {@code name + descriptor} 与声明者。 */
        record Hit(MemberRef ref, String declaredBy, String namespace) implements MemberLookup {}

        /** 类在，成员不在（含整条已探查的父类型链）：对模组目标的正面否定。 */
        record MemberAbsent(String owner, String name, String descriptor, Set<String> sameName)
                implements MemberLookup {}

        /** 走不到判定：类没被覆盖，或成员名没有任何可用投影。 */
        record Uncovered(String owner, String name, String descriptor, String reason)
                implements MemberLookup {}
    }

    /** 空视图不是合法状态：拿不到类就必须显式成一个 Uncovered 结论，不许静默返回空集合。 */
    static HostClassView empty(String reason) {
        return new HostClassView() {
            @Override
            public Set<String> internalNames() {
                return Set.of();
            }

            @Override
            public byte[] bytesOf(String internalName) {
                return null;
            }

            @Override
            public Lookup resolve(String anyName) {
                return new Lookup.Uncovered(anyName, reason);
            }

            @Override
            public MemberLookup resolveMember(String ownerAnyName, String name, String descriptor) {
                return new MemberLookup.Uncovered(ownerAnyName, name, descriptor, reason);
            }
        };
    }
}
