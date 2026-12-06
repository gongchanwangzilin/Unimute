package dev.unimute.host;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一条失败的<b>首因</b>：把 {@link Throwable} 链压成「最内层类全名 + 消息 + 前 3 帧」，同一条首因只展开一次。
 *
 * <p>为什么必须有这一层：真机 r31 的 209 条注册缺口里，绝大多数写成
 * {@code java.lang.ExceptionInInitializerError: null}——{@code ExceptionInInitializerError} 的
 * {@code getMessage()} 按规范就是 {@code null}，真正的原因在 {@code getException()} 里。只打 {@code getMessage()}
 * 等于把 209 条缺口的第一因全丢掉，剩下的「工厂失败」这句话无法指向任何要补的类或成员。
 *
 * <p>三条判据：
 * <ol>
 *   <li><b>取到最内层</b>：{@code ExceptionInInitializerError} 走 {@code getException()}，其余走 {@code getCause()}，
 *       一直走到没有下一层；自指环用身份集合挡住，不会转圈。</li>
 *   <li><b>消息空着要说出来</b>：{@code (无消息)} 不是噪音，它正是「这条首因没给可读信息」的证据。</li>
 *   <li><b>同一首因只展开一次</b>：首次出现带序号（{@code #N}）与完整首因，之后写 {@code （同 #N）}。
 *       209 行每行一份完整栈会淹掉日志，逐行只留「（同 #3）」又读不出有几族——所以另有 {@link #summary()} 分组计数。</li>
 * </ol>
 *
 * <p>本类只为「缺口行怎么写」服务，不做归因、不改判决：归因仍在 {@code CapabilityGap}/{@code FailureClassifier}。
 */
final class RootCauses {

    /** 首因最多打几帧：再多也读不完，再少分辨不出「同一方法的两个调用点」。 */
    private static final int FRAMES = 3;

    /** 首因原文 → 序号。键是渲染后的整行，消息不同就是不同一族（同一类抛不同消息不该被并成一族）。 */
    private final Map<String, Integer> serials = new LinkedHashMap<>();

    /** 序号 → 出现次数。 */
    private final Map<Integer, Integer> hits = new LinkedHashMap<>();

    /** 序号 → 首因原文（分组摘要用）。 */
    private final Map<Integer, String> texts = new LinkedHashMap<>();

    /**
     * 一条缺口的原因片段：首次出现是 {@code #N <首因>}，之后是 {@code （同 #N）}。
     *
     * @param thrown 原始异常（调用方给的必须是真异常，不许是包装后丢了 cause 的那一层）
     */
    String describe(Throwable thrown) {
        String root = key(thrown);
        Integer existing = serials.get(root);
        if (existing != null) {
            hits.merge(existing, 1, Integer::sum);
            return "（同 #" + existing + "）";
        }
        int serial = serials.size() + 1;
        serials.put(root, serial);
        hits.put(serial, 1);
        texts.put(serial, rootText(thrown));
        return "#" + serial + " " + rootText(thrown);
    }

    /**
     * 本次运行的首因分组，一行一条：{@code registry gap-by-cause groups=N total=M ×k <首因> | ×m <首因>}。
     *
     * <p>没有缺口时返回空列表——「0 族」不该印成一行 0，那会让读的人以为统计跑过。
     */
    List<String> summary() {
        if (serials.isEmpty()) {
            return List.of();
        }
        int total = hits.values().stream().mapToInt(Integer::intValue).sum();
        StringBuilder line = new StringBuilder("registry gap-by-cause groups=").append(serials.size())
                .append(" total=").append(total);
        for (Map.Entry<Integer, String> entry : texts.entrySet()) {
            line.append(" | ×").append(hits.get(entry.getKey())).append(' ').append(entry.getValue());
        }
        return List.of(line.toString());
    }

    /**
     * 分组键：<b>最内层类 + 消息</b>（{@code EIEE} 再加一层外层类名），<b>不含栈帧</b>。
     *
     * <p>为什么不把栈帧算进键：同一次失败会从不同 lambda 行冒出来（同一个类、同一条消息、帧只差行号），
     * 带行号会把一族拆成两百族——而分组计数存在的意义正是「209 条塌成几族」。首因原文里仍保留前 3 帧，
     * 那一份是给人看的，不是拿来当键的。
     */
    private static String key(Throwable thrown) {
        Throwable inner = innermost(thrown);
        String outer = typeAndMessage(thrown);
        return inner == thrown ? outer : outer + " -> " + typeAndMessage(inner);
    }

    /**
     * 首因原文：{@code <外层类: 消息> 出自 <最内层类: 消息> @ 帧1 ← 帧2 ← 帧3}。
     *
     * <p>外层用 {@code ExceptionInInitializerError} 时，「出自」那段取 {@code getException()} 的 {@code toString()}
     * 原样——那一层才是真正要读的东西。
     */
    static String rootText(Throwable thrown) {
        Throwable inner = innermost(thrown);
        if (inner == thrown) {
            return typeAndMessage(thrown) + " @ " + frames(thrown);
        }
        Throwable peeled = peeled(thrown);
        StringBuilder text = new StringBuilder(typeAndMessage(thrown));
        text.append(" 出自 ");
        if (thrown instanceof ExceptionInInitializerError) {
            text.append(peeled == null ? "(getException() 为空)" : String.valueOf(peeled));
        } else {
            text.append(typeAndMessage(peeled == null ? thrown : peeled));
        }
        if (peeled != null && inner != peeled) {
            text.append(" 的 ").append(typeAndMessage(inner));
        }
        return text.append(" @ ").append(frames(inner)).toString();
    }

    /** {@code java.lang.RuntimeException: x}；没有消息时写成 {@code java.lang.RuntimeException(无消息)}。 */
    private static String typeAndMessage(Throwable thrown) {
        String name = thrown.getClass().getName();
        String message = thrown.getMessage();
        return message == null || message.isEmpty() ? name + "(无消息)" : name + ": " + message;
    }

    /** 前 {@value #FRAMES} 帧，形如 {@code pkg.Cls.method(Cls.java:42)}；一帧都没有时写明，不印空串。 */
    private static String frames(Throwable thrown) {
        StackTraceElement[] trace = thrown.getStackTrace();
        if (trace == null || trace.length == 0) {
            return "(无栈帧)";
        }
        List<String> shown = new ArrayList<>();
        for (int i = 0; i < Math.min(FRAMES, trace.length); i++) {
            shown.add(trace[i].toString());
        }
        return String.join(" ← ", shown);
    }

    /** 链上最深的那一层：{@code EIEE} 先取 {@code getException()}，其余取 {@code getCause()}。 */
    private static Throwable innermost(Throwable thrown) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = thrown;
        while (seen.add(current)) {
            Throwable next;
            if (current instanceof ExceptionInInitializerError) {
                ExceptionInInitializerError init = (ExceptionInInitializerError) current;
                next = init.getException() != null ? init.getException() : current.getCause();
            } else {
                next = current.getCause();
            }
            if (next == null || next == current) {
                break;
            }
            current = next;
        }
        return current;
    }

    /** 往下一层：{@code EIEE} 走 {@code getException()}，其余走 {@code getCause()}。 */
    private static Throwable peeled(Throwable thrown) {
        if (thrown instanceof ExceptionInInitializerError) {
            ExceptionInInitializerError init = (ExceptionInInitializerError) thrown;
            return init.getException() == null ? thrown.getCause() : init.getException();
        }
        return thrown.getCause();
    }
}
