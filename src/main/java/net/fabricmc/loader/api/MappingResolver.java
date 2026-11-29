package net.fabricmc.loader.api;

import java.util.Collection;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code MappingResolver} 面（类型由我们提供）。
 *
 * <p>目前没有实现：映射解析是宿主自己的事（intermediary ↔ mojmap 由 {@code preflight/host} 持有），
 * 我们还没有把那条链暴露成上游形状的查询。任何调用抛 {@link UnsupportedOperationException}，
 * **绝不做「返回入参」式的假映射**——名字映射错一格，模组的注入就打在别的成员上。
 */
public interface MappingResolver {

    Collection<String> getNamespaces();

    String getCurrentRuntimeNamespace();

    String mapClassName(String namespace, String className);

    String unmapClassName(String targetNamespace, String className);

    String mapFieldName(String namespace, String owner, String name, String descriptor);

    String mapMethodName(String namespace, String owner, String name, String descriptor);
}
