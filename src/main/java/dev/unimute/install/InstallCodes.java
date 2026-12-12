package dev.unimute.install;

/**
 * 安装器自己的码表。
 *
 * <p><b>不进 {@code failure/Refusals}</b>：那是加载器的制品级拒绝码表，安装器的失败与之无关，
 * 混进去会把拒绝分母带歪。这里的码只出现在安装器的判决行里，玩家能照 {@code docs/installer-codes.md} 行动。
 */
public enum InstallCodes {

    /** 选中的目录不存在。 */
    INSTALL_DIR_ABSENT("确认选的是启动器的实例（游戏）目录，里面应有 versions/。"),

    /** 目录不可写（权限 / 只读盘 / 被占用）。 */
    INSTALL_DIR_NOT_WRITABLE("关掉启动器后重试；或把实例复制到可写的位置。"),

    /** 目录里没有任何 {@code versions/<id>/<id>.json}。 */
    INSTALL_VERSION_ABSENT("先用启动器把 1.20.1 启动一次，或确认选的是游戏目录而不是启动器安装目录。"),

    /** 有多个 1.20.1 系列版本且没给 {@code --version-id}。 */
    INSTALL_VERSION_AMBIGUOUS("用 --version-id=<上面列出的某个 id> 指定要继承的版本。"),

    /** 目录里有版本但没有 1.20.1 系列。 */
    INSTALL_TARGET_VERSION_NOT_1201("本发行只支持 1.20.1；请先安装 1.20.1 再运行安装器。"),

    /** 认不出是哪个启动器，且用户没显式 {@code --launcher}。 */
    INSTALL_LAUNCHER_UNRECOGNISED("确认选的是实例目录；或用 --launcher=official|pcl2|hmcl 明确指定。"),

    /** 官方启动器的 profiles 文件存在但读不出来。 */
    INSTALL_PROFILES_UNREADABLE("关掉官方启动器后重试；我不会覆盖一个读不出来的 launcher_profiles。"),

    /** 两个 launcher_profiles 文件同时存在。 */
    INSTALL_PROFILES_AMBIGUOUS("用 --profiles=<要写的那一个> 指定目标文件，我不替你选。"),

    /** 父版本 json 读不出来或不是可用的原版 1.20.1。 */
    INSTALL_PARENT_JSON_UNREADABLE("确认 versions/1.20.1/1.20.1.json 存在且完整（可用启动器修复/重下）。"),

    /** 父版本 json 缺合并必需的字段（libraries / arguments / javaVersion）。 */
    INSTALL_PARENT_JSON_INCOMPLETE("用启动器修复或重装 1.20.1，再运行安装器。"),

    /** 备份写失败（空间、占用、权限）。 */
    INSTALL_BACKUP_FAILED("关掉启动器、确认磁盘空间后重试；备份没成功我不会改动任何文件。"),

    /** 已经装过（台账与文件都对得上）。 */
    INSTALL_ALREADY_INSTALLED("已经装好了；要重装请加 --reinstall。"),

    /** 回滚时备份不完整（清单缺失或某条哈希不符）。 */
    ROLLBACK_BACKUP_INCOMPLETE("备份目录被改动或没写完整；我不会用不完整的备份去覆盖现有文件。"),

    /** 回滚时发现我们创建的文件被用户改过。 */
    ROLLBACK_MODIFIED_BY_USER("列出的是被改过的文件；请自行确认后再删，我不覆盖你的修改。"),

    /** 回滚后自证失败。 */
    INSTALL_ROLLBACK_MISMATCH("回滚没有把实例恢复到安装前状态；请把这条输出发给我们，并从备份目录手工恢复。");

    private final String nextStep;

    InstallCodes(String nextStep) {
        this.nextStep = nextStep;
    }

    /** 码本身（日志与报表用）。 */
    public String code() {
        return name();
    }

    /** 给玩家的下一步（人话，不含实现细节）。 */
    public String nextStep() {
        return nextStep;
    }
}
