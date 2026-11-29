package dev.unimute.convert.classification;

import java.nio.file.Path;

/**
 * 一个启动器实例的定位结果：<b>游戏根目录 + 版本 id + 这个 id 从哪来</b>。
 *
 * <p>三个启动器（PCL2 / 官方 / HMCL）的文件格式完全不同，但它们要回答的问题是同一个：
 * 「这个 mods 目录归哪个版本」。版本 id 一旦确定，加载器身份就由启动器自己写的那份
 * {@code versions/<id>/<id>.json} 回答（见 {@link VersionJsonLoader}），不需要我们猜。
 *
 * @param root      游戏根目录（含 {@code versions/} 的那一层）
 * @param versionId 这个模组目录所属的版本 id
 * @param launcher  这个实例是哪个启动器管的；只用于判定行的可读性，不参与判定
 * @param source    版本 id 的来源：路径结构（{@code VERSION_JSON}）还是启动器清单（{@code LAUNCHER_PROFILE}）
 */
public record InstanceRef(Path root, String versionId, Launcher launcher, InstanceEvidence.Source source) {

    /** 启动器种类。{@code UNKNOWN} 表示「有版本目录结构，但认不出是哪个启动器」——那仍然是有效证据。 */
    public enum Launcher {
        PCL2,
        OFFICIAL,
        HMCL,
        UNKNOWN;

        public String label() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public Path versionsDirectory() {
        return root.resolve("versions");
    }

    public Path versionDirectory() {
        return versionsDirectory().resolve(versionId);
    }
}
