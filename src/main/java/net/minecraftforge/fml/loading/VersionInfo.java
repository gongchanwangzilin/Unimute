package net.minecraftforge.fml.loading;

import java.util.Map;

/**
 * Forge 的版本三元组（对标 {@code net.minecraftforge:fmlloader:1.20.1-47.4.28} 里同名 record，
 * 成员按 {@code javap -p -c} 逐条对齐）。
 *
 * <p>上游是两个拼接串：{@code mcAndForgeVersion()} = {@code mcVersion + "-" + forgeVersion}、
 * {@code mcAndMCPVersion()} = {@code mcVersion + "-" + mcpVersion}，外加一个从
 * {@code Map<String, ?>}（键 {@code forgeVersion}/{@code mcVersion}/{@code mcpVersion}/{@code forgeGroup}）
 * 取的包内构造器。这些全部实现，语义逐字节对上。
 *
 * <p><b>数字从哪儿来</b>：四个分量由 {@link FMLLoader#versionInfo()} 从
 * {@code contracts/version-identity.json} 读（{@code minecraft}=1.20.1、{@code forge}=47.4.28），
 * 不在这里写常量——版本只有一处来源，两处各写一份必然漂移。
 *
 * <p><b>{@code mcpVersion} 这一栏的依据</b>：{@code D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json}
 * 里 {@code data.MCP_VERSION.client = "20230612.114412"}，是我们对标的那份客户端 jar 自己的声明，不是编的。
 * 我们的运行期不走 MCP 反混淆这一步（运行期名是 intermediary），所以这个字段只用于**显示**
 * （{@code mcAndMCPVersion()} 出现在崩溃报告头里），不参与任何判断。
 *
 * @param forgeVersion 我们实现的 Forge API 面对应的版本（{@code 47.4.28}）
 * @param mcVersion 目标 Minecraft（{@code 1.20.1}）
 * @param mcpVersion 官方映射版本号（{@code 20230612.114412}）
 * @param forgeGroup Forge 的 maven group（{@code net.minecraftforge}）
 */
public record VersionInfo(String forgeVersion, String mcVersion, String mcpVersion, String forgeGroup) {

    /** 上游同名的包内构造器：从 {@code Map} 按固定四个键取。缺键时给 {@code null}（上游同样不校验）。 */
    VersionInfo(Map<String, ?> versionData) {
        this(
                (String) versionData.get("forgeVersion"),
                (String) versionData.get("mcVersion"),
                (String) versionData.get("mcpVersion"),
                (String) versionData.get("forgeGroup"));
    }

    /** {@code 1.20.1-47.4.28} 这种形态（上游 {@code mcVersion + "-" + forgeVersion}）。 */
    public String mcAndForgeVersion() {
        return mcVersion + "-" + forgeVersion;
    }

    /** {@code 1.20.1-20230612.114412} 这种形态（上游 {@code mcVersion + "-" + mcpVersion}）。 */
    public String mcAndMCPVersion() {
        return mcVersion + "-" + mcpVersion;
    }
}
