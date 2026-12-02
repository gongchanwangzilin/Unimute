package dev.unimute.host;

import dev.unimute.convert.LoaderClaims;
import java.util.List;
import java.util.Optional;

/**
 * 「这个制品是哪个加载器的」——前两级（描述符实质化、编号信号）判不出来时，问一次人。
 *
 * <p>为什么要有这一层：平票或证据不足的制品，我们既不能猜（猜错就是误杀正常模组），也不能一律拒绝
 * （一台机器上有一个判不了的制品，就把整组挡在门外）。所以留一个明确的问人出口：**问一次、记下来、
 * 以后按记录走**。
 *
 * <p>规矩（写在这里而不写在实现里，因为实现可以换）：
 * <ol>
 *   <li><b>只有都判不了才问</b>，不许每件都问；</li>
 *   <li><b>不许阻塞</b>：命令行、无 GUI、无人值守一律立刻返回空，启动流程照旧往下走；</li>
 *   <li>用户的选择**优先于**前两级，并且要留下记录（{@link LoaderPipeline#formatNotes()} 里会多一行
 *       {@code 来源格式由用户选择: <format>}），这样下一个人读日志就能看出这个名字不是我们猜的。</li>
 * </ol>
 *
 * <p>界面实现（弹窗画图标、名字、版本、描述与看到的那几份描述符）归界面那一层；本接口只规定
 * 「问什么」与「答什么」，不规定怎么显示——注入层与界面层因此可以各自演进。
 */
public interface ModLoaderPrompt {

    /**
     * 问一次。
     *
     * @param question 这一件的事实：文件名、模组名/版本/描述、看到的描述符清单、两个候选
     * @return 用户选的格式；没有界面、用户取消、无人值守时返回 {@link Optional#empty()}
     */
    Optional<LoaderClaims.Format> ask(Question question);

    /** 无人值守的默认实现：永远返回空，不阻塞。答不出来这件事由调用方记一行（{@code mod-format unanswered}），
     * 实现在这里不打日志——它不知道是哪件制品、哪几个候选，打出来的行读的人也用不上。 */
    static ModLoaderPrompt none() {
        return question -> Optional.empty();
    }

    /**
     * 问的内容：全部是可核对的原文，不含我们的推断。
     *
     * @param fileName    制品文件名（玩家手上的那一个）
     * @param modName     描述符里声明的名字；没有就是空串
     * @param modVersion  描述符里声明的版本；没有就是空串
     * @param description 描述符里的描述；没有就是空串
     * @param iconEntry   图标在 jar 里的条目名；没有就是空串
     * @param descriptors 我们看到的描述符（{@code META-INF/mods.toml (claims forge)} 这种一行一条）
     * @param candidates  前两级判出来的候选（平票时是两个及以上）
     */
    record Question(
            String fileName,
            String modName,
            String modVersion,
            String description,
            String iconEntry,
            List<String> descriptors,
            List<LoaderClaims.Format> candidates) {

        public Question {
            descriptors = List.copyOf(descriptors);
            candidates = List.copyOf(candidates);
        }

        /** 台账行：谁被问了、问的是什么。用户没答时也要能看出「我们问过」。 */
        public String line() {
            return "mod-format asked file=" + fileName + " name=" + modName + " version=" + modVersion
                    + " candidates=" + candidates + " descriptors=" + descriptors;
        }
    }
}
