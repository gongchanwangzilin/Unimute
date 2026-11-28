package dev.unimute.boot;

/**
 * 引导链的唯一失败出路：带码与证据的异常。
 *
 * <p>引导链不返回「空命令行」「空路径」「跳过的库」这类占位结果：缺什么就抛什么，让进程以非零退出码结束，
 * 而不是让一个少了一半 classpath 的 JVM 去启动、再在运行期炸在一个看不出原因的位置。
 */
public final class BootRefusal extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final BootCode code;
    private final String detail;

    private BootRefusal(BootCode code, String detail) {
        super(code.text() + ": " + detail);
        this.code = code;
        this.detail = detail;
    }

    /** 拒绝汇：引导链上所有失败分支都从这里出去，{@code ./gradlew staticCheck} 认这个名字。 */
    public static BootRefusal refuse(BootCode code, String detail) {
        return new BootRefusal(code, detail);
    }

    /** 拒绝码。 */
    public BootCode code() {
        return code;
    }

    /** 证据：具体是哪个路径、哪个占位符、哪个入口类。 */
    public String detail() {
        return detail;
    }
}
