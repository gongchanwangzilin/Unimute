package net.fabricmc.loader.api.metadata;

import java.util.Collection;
import java.util.List;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.version.VersionInterval;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code ModDependency} 面（类型由我们提供）。
 *
 * <p>五种依赖类别的名字与 <em>键</em> 按上游保留（{@link Kind#getKey()} 是描述符里的原键名），
 * 因为模组会按类别名分支。
 */
public interface ModDependency {

    Kind getKind();

    String getModId();

    boolean matches(Version version);

    Collection<VersionPredicate> getVersionRequirements();

    List<VersionInterval> getVersionIntervals();

    /** 依赖类别：正/软两个判断按上游语义给出（正=要求存在，软=缺了只提示）。 */
    enum Kind {
        DEPENDS("depends", true, false),
        RECOMMENDS("recommends", false, true),
        SUGGESTS("suggests", false, true),
        CONFLICTS("conflicts", false, false),
        BREAKS("breaks", false, false);

        private final String key;
        private final boolean positive;
        private final boolean soft;

        Kind(String key, boolean positive, boolean soft) {
            this.key = key;
            this.positive = positive;
            this.soft = soft;
        }

        public String getKey() {
            return key;
        }

        public boolean isPositive() {
            return positive;
        }

        public boolean isSoft() {
            return soft;
        }

        public static Kind parse(String key) {
            for (Kind kind : values()) {
                if (kind.key.equals(key)) {
                    return kind;
                }
            }
            throw new IllegalArgumentException("不是上游认识的依赖类别键: " + key);
        }
    }
}
