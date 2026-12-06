package cpw.mods.modlauncher.api;

import java.lang.ModuleLayer;
import java.util.Optional;

/**
 * 上游 {@code modlauncher} 的 {@code IModuleLayerManager}（{@code javap -p} 原文：一个成员
 * {@code getLayer(Layer)}，嵌套枚举 {@code Layer} 四个取值 {@code BOOT, SERVICE, PLUGIN, GAME} 与 {@code getParent()}）。
 *
 * <p>本宿主没有模块层：整个游戏跑在一个宿主类加载器下，没有 modlauncher 的 booot/service/plugin/game 四层。
 * 所以这里只提供类型与成员面，实例要给出 {@code getLayer} 时一律返回空——
 * 「没有这一层」是事实，不是缺省值。
 */
public interface IModuleLayerManager {

    Optional<ModuleLayer> getLayer(Layer layer);

    /** 上游的四个层，顺序照抄（{@code values()} 与 {@code getParent()} 都被用到）。 */
    enum Layer {
        BOOT,
        SERVICE,
        PLUGIN,
        GAME;

        /** 上游每个层的父层集合（{@code javap -c} 读字段 {@code parent}）。 */
        public Layer[] getParent() {
            return switch (this) {
                case BOOT -> new Layer[0];
                case SERVICE -> new Layer[] {BOOT};
                case PLUGIN -> new Layer[] {SERVICE};
                case GAME -> new Layer[] {PLUGIN};
            };
        }
    }
}
