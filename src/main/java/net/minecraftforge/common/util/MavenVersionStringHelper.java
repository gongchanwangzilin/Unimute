package net.minecraftforge.common.util;

import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.Restriction;
import org.apache.maven.artifact.versioning.VersionRange;

/**
 * 版本对象的可读化（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.util.MavenVersionStringHelper}）。
 *
 * <p>FML 在打印「这个模组要求 X 版本」时用它把 maven 版本对象写成一句话。
 *
 * <p><b>实现了什么</b>：{@link #artifactVersionToString(ArtifactVersion)}——字节码体就一句
 * {@code return version.toString();}（{@code aload_0; invokevirtual Object.toString; areturn}），零缺口。
 *
 * <p><b>没实现什么，以及为什么</b>：另外四个成员的用户可见文案来自 i18n 键
 * （{@code fml.messages.version.restriction.*}），一律经 {@code net.minecraftforge.common.ForgeI18n.parseMessage}
 * 取文案。本仓还没有 {@code ForgeI18n}（它自己还依赖 {@code org.apache.commons.lang3.text.FormatFactory}
 * 这类上游类型），所以这四个成员**不猜文案、不硬编码英文**，调用即抛
 * {@link UnsupportedOperationException}，消息带 {@code SHIM_MEMBER_UNIMPLEMENTED} 与成员名。
 *
 * <p>这是登记在册的缺口，不是「大概能用」——按本仓口径，把英文文案硬编码进垫片会把「玩家看到的语言」
 * 变成一个我们自己编的字符串，比拒绝更糟。
 */
public class MavenVersionStringHelper {

    public MavenVersionStringHelper() {
    }

    /**
     * 版本对象转字符串：上游就是 {@code version.toString()}。
     */
    public static String artifactVersionToString(ArtifactVersion version) {
        return version.toString();
    }

    /**
     * <b>未实现</b>：每条分支的文案来自 {@code fml.messages.version.restriction.*}（经 {@code ForgeI18n.parseMessage}）。
     */
    public static String versionRangeToString(VersionRange versionRange) {
        throw gap("versionRangeToString");
    }

    /**
     * <b>未实现</b>：同 {@link #versionRangeToString(VersionRange)}，每一条区间形态都是一条 i18n 键。
     */
    public static String restrictionToString(Restriction restriction) {
        throw gap("restrictionToString");
    }

    /**
     * <b>未实现</b>：把区间写进 {@link StringBuffer}，内容来自 {@link #versionRangeToString(VersionRange)}。
     */
    public static void parseVersionRange(StringBuffer buffer, Object value) {
        throw gap("parseVersionRange");
    }

    /**
     * <b>未实现</b>：{@code ForgeFeature.Bound} 的文案拼装，同样逐段走 i18n。
     */
    public static void parseFeatureBoundValue(StringBuffer buffer, Object value) {
        throw gap("parseFeatureBoundValue");
    }

    private static UnsupportedOperationException gap(String member) {
        return new UnsupportedOperationException("SHIM_MEMBER_UNIMPLEMENTED MavenVersionStringHelper." + member
                + ": 缺 net.minecraftforge.common.ForgeI18n（那些文案来自 fml.messages.version.* 与 "
                + "fml.messages.feature.* 的 i18n 键），本加载器不硬编码英文文案，故该成员不可用");
    }
}
