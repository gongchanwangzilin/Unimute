package net.minecraftforge.versions.forge;

/**
 * 「我们答 Forge 是什么版本」（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.versions.forge.ForgeVersion}）。
 *
 * <p><b>上游版本与形状</b>：{@code javap -p -s -c -v} 原文——
 * {@code public static final String MOD_ID}（常量值 {@code "forge"}，见 {@code ConstantValue}）、
 * {@code getVersion(): String}、{@code getSpec(): String}、{@code getGroup(): String}、
 * {@code getTarget(): String}、{@code getStatus(): VersionChecker$Status}，
 * 另有私有静态 {@code forgeVersion}/{@code forgeSpec}/{@code forgeGroup} 三格。
 *
 * <p><b>版本值只从唯一版本声明表取</b>（主导者 2026-12-06 裁定）：上游把版本从
 * {@code FMLLoader.versionInfo().forgeVersion()} 或 jar 的实现版本读出来；我们答的是
 * {@code contracts/version-identity.json} 里 {@code forge} 那一行，经
 * {@link dev.unimute.host.shims.LoaderIdentity#versionOf(String)} 读。
 * <b>本类不含任何版本字面量</b>——写一份就会和区间求值分家，出现「身份答 A、区间按 B 比」的错配。
 *
 * <p><b>实现了</b>：{@link #getVersion()}（转发版本表）、{@link #getGroup()}
 * （上游 {@code <clinit>} 的兜底值就是 {@code "net.minecraftforge"}，{@code ldc} 常量，逐字照抄）。
 *
 * <p><b>没实现</b>（B 栏：调用即抛，带码 + 缺的能力名）：
 * <ul>
 *   <li>{@code getSpec()}：上游取 {@code FORGE_SPEC} 环境变量或 jar 的 {@code Specification-Version}，
 *       语义是「规范版本」而不是 forge 版本号；我们没有那份 jar 清单，编一个数就是假的；</li>
 *   <li>{@code getTarget()} 与 {@code getStatus()}：都要 {@code net.minecraftforge.fml.VersionChecker}
 *       （前者 {@code VersionChecker.getResult(...).target()}，后者返回 {@code VersionChecker$Status}），
 *       而这个类型在我们仓里还不存在——返回类型都没有，无从声明。</li>
 * </ul>
 *
 * <p>因此本类<b>不声明</b> {@code getTarget}/{@code getStatus}：上游调用方拿到的是链接期
 * {@code NoSuchMethodError}（明确），而不是一个编出来的检查状态。
 */
public final class ForgeVersion {

    /** 上游 {@code ConstantValue: String forge}。 */
    public static final String MOD_ID = "forge";

    private ForgeVersion() {
    }

    /** 我们作答的 Forge 版本；取自唯一版本声明表，不在这里写字面量。 */
    public static String getVersion() {
        return dev.unimute.host.shims.LoaderIdentity.versionOf("forge");
    }

    /** 上游 {@code <clinit>} 的兜底值（{@code ldc "net.minecraftforge"}）。 */
    public static String getGroup() {
        return "net.minecraftforge";
    }

    /** <b>未实现</b>：上游读 {@code FORGE_SPEC} 环境变量或 jar 的 {@code Specification-Version}。 */
    public static String getSpec() {
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + ": ForgeVersion#getSpec —— 缺「jar 的 Specification-Version / FORGE_SPEC」这一项来源；"
                        + "规范版本不是 forge 版本号，编一个数会让模组按错的规范比较");
    }
}
