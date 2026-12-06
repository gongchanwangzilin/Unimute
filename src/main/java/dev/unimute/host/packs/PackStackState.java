package dev.unimute.host.packs;

import java.nio.file.Path;
import java.util.List;

/**
 * 资源栈的跨层状态：装载期写入「哪些模组被接受、它们的 jar 在哪」，摘要读它，注入进原版的那一层也读它。
 *
 * <p><b>为什么状态放在这一层而不是注入处理器里</b>：处理器被合进 {@code class_3283}，它在游戏类加载器里跑；
 * 装载期在宿主加载器里跑。两边要看到同一份事实，只能放在两边都解析得到的类里——而这个包不含任何 Minecraft
 * 类型，所以两边拿到的确实是同一个类（不是各自加载一份、各自记一份）。这正是「两个入口两个状态」的老病，
 * 在这里用「不放游戏类型」这一条挡住。
 */
public final class PackStackState {

    /** 一件被接受的制品：mod id、制品名、jar 路径。列表顺序就是包优先级顺序（靠后者胜）。 */
    public record Accepted(String modId, String fileName, Path jar) {

        public Accepted {
            if (modId == null || modId.isBlank()) {
                throw new IllegalArgumentException("accepted.modId");
            }
            if (fileName == null || fileName.isBlank()) {
                throw new IllegalArgumentException("accepted.fileName");
            }
            if (jar == null) {
                throw new IllegalArgumentException("accepted.jar: " + fileName);
            }
        }
    }

    private static List<Accepted> accepted = List.of();

    private static String stackLine = "pack-stack packs=0 mods=0 order=-";

    private static List<String> lines = List.of();

    private PackStackState() {
    }

    /** 装载期写入被接受的制品。空表合法：没有模组时资源栈里只有原版与玩家包。 */
    public static synchronized void install(List<Accepted> mods) {
        accepted = List.copyOf(mods);
        if (accepted.isEmpty()) {
            stackLine = "pack-stack packs=0 mods=0 order=-";
            lines = List.of();
        }
    }

    public static synchronized List<Accepted> accepted() {
        return accepted;
    }

    /**
     * 挂载期写回结果：一行栈自证 + 逐条台账。
     *
     * <p>栈自证行必须来自**挂载之后**读回来的顺序，不是我们打算设置的顺序——「我设了」与「它读到了」
     * 在这台项目上曾经是两件不同的事。
     */
    public static synchronized void record(String observedStackLine, List<String> ledgerLines) {
        stackLine = observedStackLine;
        lines = List.copyOf(ledgerLines);
    }

    public static synchronized String stackLine() {
        return stackLine;
    }

    public static synchronized List<String> lines() {
        return lines;
    }

    /** 用例用：两次装载之间不许互相看见。 */
    public static synchronized void reset() {
        accepted = List.of();
        stackLine = "pack-stack packs=0 mods=0 order=-";
        lines = List.of();
    }
}
