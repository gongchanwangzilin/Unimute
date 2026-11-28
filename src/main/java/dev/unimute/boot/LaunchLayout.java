package dev.unimute.boot;

import java.nio.file.Path;

/**
 * 一次启动的安装布局与身份：{@code meta} 根、运行时、游戏目录、资源目录，以及填进参数模板的身份字段。
 *
 * <p>这里只有「输入事实」，没有默认值猜测：官方启动器会往模板里填 {@code ${auth_access_token}} 这类字段，
 * 我们拿不到可用账号，所以身份由调用方显式给出。{@link Auth#offlinePlaceholder()} 是<b>具名的离线占位身份</b>：
 * 它只够让客户端以离线模式进入主界面，不构成任何在线身份，也不能被当成「登录成功」的证据。
 */
public record LaunchLayout(
        Path metaRoot,
        Path javaExecutable,
        Path gameDirectory,
        Path assetsDirectory,
        Auth auth) {

    /** 参数模板里的身份字段，一一对应 {@code ${auth_*}} 占位符。 */
    public record Auth(
            String playerName,
            String uuid,
            String accessToken,
            String clientId,
            String xuid,
            String userType,
            String versionType) {

        /** 具名离线占位身份：uuid 全零、令牌 "0"、userType legacy。 */
        public static Auth offlinePlaceholder() {
            return new Auth("Player", "00000000000000000000000000000000", "0", "0", "0", "legacy", "unimute");
        }
    }

    /** {@code meta/libraries}。 */
    public Path libraries() {
        return metaRoot.resolve("libraries");
    }

    /** {@code meta/versions/<id>}。 */
    public Path versionDirectory(String versionId) {
        return metaRoot.resolve("versions").resolve(versionId);
    }

    /** {@code meta/natives/<id>}：{@code java.library.path} 与 {@code jna.tmpdir} 同时指向它，因此它必须是可写的副本目录。 */
    public Path nativesDirectory(String versionId) {
        return metaRoot.resolve("natives").resolve(versionId);
    }
}
