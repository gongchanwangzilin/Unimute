package dev.unimute.failure;

import java.util.List;

/**
 * 加载器自身崩溃时的诊断行：把未捕获异常折成**一行能看懂、可复核**的文本。
 *
 * <p>为什么不直接打印异常类名：威胁模型要求「任何拒绝都要指条款与证据」，崩溃是准拒绝
 * （我们没做到，模组不该背这个锅），所以它必须带三样东西——**是哪一件制品触发的**、
 * **我们崩在哪三帧**、**这件事归谁**。少了任何一样，运维拿到的只是一个退出码。
 *
 * <p>退出码与三个判决档位分开（见 {@code LoaderMain}）：崩溃不是「拒绝」（1），
 * 不是「参数错」（2），也不许被 JVM 默认的 1 混进「拒绝」里。
 *
 * <p><b>证据形态是固定的</b>：{@code INTERNAL_DEFECT} + 制品名（可能多件，逗号分隔）+
 * 首三帧（`类.方法(文件:行)`）+ 原始异常摘要。首三帧而不是全栈：一行诊断要能贴进日志、
 * 贴进拒绝记录、贴进消息，全栈会把这三处都撑爆；需要全栈时按 {@link #stack()} 取。
 */
public record CrashDiagnostic(String code, String artifacts, List<String> frames, String detail) {

    /** 崩溃码：加载器自己没兜住，既不是三档判决之一，也不归模组。 */
    public static final String CODE = "INTERNAL_DEFECT";

    /** 诊断里带几帧：够定位「崩在我们哪个方法」，又不会撑爆一行。 */
    public static final int FRAME_LIMIT = 3;

    public CrashDiagnostic {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("崩溃诊断必须有码");
        }
        if (artifacts == null || artifacts.isBlank()) {
            throw new IllegalArgumentException("崩溃诊断必须说明是哪件制品触发的——没有制品名的崩溃诊断等于没有诊断");
        }
        frames = List.copyOf(frames);
        if (detail == null || detail.isBlank()) {
            throw new IllegalArgumentException("崩溃诊断必须带原始异常摘要");
        }
    }

    /**
     * 从一次未捕获异常造诊断。
     *
     * @param failure  未捕获的异常
     * @param artifacts 本次调用涉及的制品名；空表示连制品都没走到（例如参数已合法但装配阶段崩了），
     *                  此时写 {@code (尚未定位到具体制品)}——仍然要说清「还没有归因」，不写空串
     */
    public static CrashDiagnostic of(Throwable failure, List<String> artifacts) {
        if (failure == null) {
            throw new IllegalArgumentException("崩溃诊断必须携带异常");
        }
        String subject = artifacts == null || artifacts.isEmpty()
                ? "(尚未定位到具体制品)"
                : String.join(",", artifacts);
        // 首三帧优先取**我们自己的**帧：`List.of(null)` 这类崩法，最顶上三帧全是
        // `java.util.Objects.requireNonNull` / `ImmutableCollections` / `List.of`，
        // 说了等于没说——真正要看的是「我们哪个方法把 null 递进去了」。
        java.util.List<StackTraceElement> ours = java.util.Arrays.stream(failure.getStackTrace())
                .filter(frame -> frame.getClassName().startsWith("dev.unimute."))
                .limit(FRAME_LIMIT)
                .toList();
        java.util.List<StackTraceElement> chosen = ours.isEmpty()
                ? java.util.Arrays.stream(failure.getStackTrace()).limit(FRAME_LIMIT).toList()
                : ours;
        List<String> frames = chosen.stream()
                .map(frame -> frame.getClassName() + "." + frame.getMethodName() + "("
                        + frame.getFileName() + ":" + frame.getLineNumber() + ")")
                .toList();
        String detail = failure.getClass().getName()
                + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
        return new CrashDiagnostic(CODE, subject, frames, detail);
    }

    /** 一行诊断：{@code ERROR 加载器崩了 [INTERNAL_DEFECT] 制品=… 首帧=… 原因=…}。 */
    public String line() {
        return "ERROR 加载器自身崩溃（既不是通过也不是拒绝，归我方）: ["
                + code + "] 制品=" + artifacts
                + " 崩在=" + String.join(" <- ", frames)
                + " 原因=" + detail;
    }

    /** 供日志或拒绝记录带全栈时使用；不复读 {@code Throwable}，因此可以跨进程传递。 */
    public String stack() {
        StringBuilder text = new StringBuilder(line());
        for (String frame : frames) {
            text.append(System.lineSeparator()).append("    at ").append(frame);
        }
        return text.toString();
    }
}
