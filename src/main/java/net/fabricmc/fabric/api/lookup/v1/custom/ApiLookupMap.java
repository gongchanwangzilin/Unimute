package net.fabricmc.fabric.api.lookup.v1.custom;

import java.util.Iterator;
import net.fabricmc.fabric.impl.lookup.custom.ApiLookupMapImpl;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的 {@code ApiLookupMap}。
 *
 * <p><b>依据</b>：{@code fabric-api-lookup-api-v1-1.6.36+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code interface extends Iterable<L>}、两个 {@code static create} 重载、
 * 一个抽象 {@code getLookup}、两个嵌套函数式接口。
 *
 * <h2>对齐情况：全部成员实现，无抛</h2>
 *
 * <p>两个 {@code create} 的差别只在「构造参数是三元组还是二元组」（上游字节码：{@code LookupFactory}
 * 那条把 {@code LookupConstructor} 包一层、把标识符也传进去）。实现见
 * {@link ApiLookupMapImpl}：按「标识符 + apiClass + contextClass」三元组去重，重复请求拿到同一个查找对象。
 */
public interface ApiLookupMap<L> extends Iterable<L> {

    /** 建一张按三元组去重的查找表（上游 {@code LookupConstructor} 版）。 */
    static <L> ApiLookupMap<L> create(LookupConstructor<L> lookupConstructor) {
        return new ApiLookupMapImpl<>(lookupConstructor);
    }

    /** 建一张按三元组去重的查找表（上游 {@code LookupFactory} 版：标识符仍参与去重，但不交给工厂）。 */
    static <L> ApiLookupMap<L> create(LookupFactory<L> lookupFactory) {
        return new ApiLookupMapImpl<>((id, apiClass, contextClass) -> lookupFactory.get(apiClass, contextClass));
    }

    /** 取（或建）一个查找对象。 */
    L getLookup(class_2960 id, Class<?> apiClass, Class<?> contextClass);

    /** 遍历已建的全部查找对象。 */
    @Override
    Iterator<L> iterator();

    /** 三元组工厂：新建一个查找对象（上游 {@code LookupConstructor}）。 */
    @FunctionalInterface
    interface LookupConstructor<L> {

        L get(class_2960 id, Class<?> apiClass, Class<?> contextClass);
    }

    /** 二元组工厂：新建一个查找对象，标识符不参与构造（上游 {@code LookupFactory}）。 */
    @FunctionalInterface
    interface LookupFactory<L> {

        L get(Class<?> apiClass, Class<?> contextClass);
    }
}
