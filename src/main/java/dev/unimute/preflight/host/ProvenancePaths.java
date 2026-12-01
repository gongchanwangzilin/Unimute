package dev.unimute.preflight.host;

import java.util.List;
import java.util.Objects;

/**
 * 产物自述文本的路径卫生：{@code .properties} 里不许出现绝对路径。
 *
 * <p>为什么要专门拦：provenance 进仓库、按内容寻址。只要里面写着 {@code C:/Users/…/client-mappings.txt}，
 * 同一张表换台机器生成，自述字节就不同、sha 也不同——而「换了台机器」不该产生一份新产物。
 * 更糟的是它让「核生成者指纹」看起来在工作：两份内容相同的表，自述不同，谁也说不清差在哪儿。
 *
 * <p>为什么命中就失败、不悄悄替换：清洗过的自述仍然写着「源文件是 X」，而那个 X 已经被改过了；
 * 读者无法分辨「生成时就这么写的」与「我们事后抹掉了路径」。按项目里「查不到不等于不存在」的同一条规矩，
 * 静默清洗等于把这类问题再埋一次。
 *
 * <p>只认盘符与常见用户目录前缀，不做「像不像路径」的模糊判断：一个 SHA-256 里出现 {@code bc:} 之类
 * 不该被误报。误报的代价是生成器直接停，那是可见的；漏报的代价是产物不可复现，那是看不见的。
 */
final class ProvenancePaths {

    private static final List<String> FORBIDDEN = List.of(
            ":/", ":\\", "\\Users\\", "/Users/", "\\home\\", "/home/", "\\Documents and Settings\\");

    private ProvenancePaths() {}

    /** 命中绝对路径就抛，并把**出问题的那一行**原样贴出来；没命中什么也不做。 */
    static String requireNoAbsolutePaths(String text, String artifact) {
        Objects.requireNonNull(text, "自述文本不得为空");
        for (String line : text.split("\n")) {
            for (String needle : FORBIDDEN) {
                if (line.contains(needle)) {
                    throw new IllegalStateException("产物自述里出现绝对路径（" + artifact + "）：" + line
                            + "\n  产物按内容寻址，换台机器生成就不能换一份 sha。写源文件名（source.<ns>.name），"
                            + "sha256 与计数照留。");
                }
            }
        }
        return text;
    }
}
