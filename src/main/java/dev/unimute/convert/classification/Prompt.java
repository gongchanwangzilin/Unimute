package dev.unimute.convert.classification;

import dev.unimute.convert.LoaderClaims.Format;
import java.util.List;
import java.util.Optional;

/**
 * 用户确认（第三级来源）要显示的内容，以及答案的形状。
 *
 * <p>只在第一、二级都判不了时出现（真平票）。**判得出来的一律不问**——问一次就是打断玩家一次，
 * 那是成本，不是严谨。非交互模式（命令行 / 服务器）不弹、不问、不阻塞，由调用方按固定序取值并记
 * {@code CLASSIFY_UNKNOWN}。
 *
 * <p>宿主需要什么（L5）：一个 {@code Optional<Format> askModLoader(Prompt)}，返回用户的选择；
 * 用户关掉对话框就是 {@code Optional.empty()}（等于「我问了，没人答」，不是「答案是 null」）。
 * 图标、名字、版本、描述符清单都已经在这个记录里，宿主不需要自己去读 jar。
 *
 * @param sha256        制品内容哈希（缓存键；界面上不必显示）
 * @param fileName      文件名，只给人看，不进缓存、不上传
 * @param modIds        描述符声明的 modId（多份描述符时列出全部）
 * @param versions      描述符声明的版本（与 {@code modIds} 同序）
 * @param iconEntry     制品内的图标条目（{@code fabric.mod.json} 的 {@code icon} / {@code mods.toml} 的 {@code logoFile}）；空串表示没有
 * @param descriptors   我们看到了哪几份描述符
 * @param candidates    候选格式，按证据级排好序，界面上默认高亮第一个
 * @param whyNotDecided 为什么还来问玩家，一行话
 */
public record Prompt(
        String sha256,
        String fileName,
        List<String> modIds,
        List<String> versions,
        String iconEntry,
        List<String> descriptors,
        List<Format> candidates,
        String whyNotDecided) {

    public Prompt {
        modIds = List.copyOf(modIds);
        versions = List.copyOf(versions);
        descriptors = List.copyOf(descriptors);
        candidates = List.copyOf(candidates);
    }

    /** 宿主实现这个接口，把玩家的选择交回来。 */
    @FunctionalInterface
    public interface LoaderAsker {
        Optional<Format> ask(Prompt prompt);
    }
}
