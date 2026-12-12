package dev.unimute.install;

/**
 * 安装器的拒绝：码 + 证据 + 下一步。
 *
 * <p>只走一条路（{@link InstallerMain} 捕获后打一行判决行），所以码一定有产出点、玩家一定看得到下一步。
 */
public final class InstallRefusal extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final InstallCodes code;
    private final String evidence;

    public InstallRefusal(InstallCodes code, String evidence) {
        super(code.code() + ": " + evidence);
        this.code = code;
        this.evidence = evidence;
    }

    public InstallCodes code() {
        return code;
    }

    public String evidence() {
        return evidence;
    }

    /** 判决行：机器读第一段，玩家读后面两段。 */
    public String line() {
        return "REFUSED code=" + code.code() + " evidence=" + evidence + " next=" + code.nextStep();
    }
}
