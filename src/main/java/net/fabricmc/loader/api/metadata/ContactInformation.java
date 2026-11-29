package net.fabricmc.loader.api.metadata;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code ContactInformation}：作者/维护者的联系方式表。
 *
 * <p>{@link #EMPTY} 是上游那个常量本身（不是「我们随便给的默认值」）；
 * {@link #of(Map)} 是宿主构造入口，键按上游约定（{@code email}、{@code homepage}、{@code sources} 等）。
 */
public interface ContactInformation {

    ContactInformation EMPTY = of(Map.of());

    Optional<String> get(String key);

    Map<String, String> asMap();

    static ContactInformation of(Map<String, String> values) {
        Map<String, String> copied = Map.copyOf(new LinkedHashMap<>(values));
        return new ContactInformation() {
            @Override
            public Optional<String> get(String key) {
                return Optional.ofNullable(copied.get(key));
            }

            @Override
            public Map<String, String> asMap() {
                return Collections.unmodifiableMap(copied);
            }
        };
    }
}
