package org.spongepowered.asm.util.asm;

import org.objectweb.asm.Opcodes;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.util.asm.ASM} 中模组会读的那一面
 * （语料 28 个制品，主要读 {@link #API_VERSION} 判「这个模组要不要降级生成字节码」）。
 *
 * <p><b>真实现</b>：{@link #API_VERSION} 与四个判据方法与版本串方法——它们就是「我们带的 ASM 是哪一版」
 * 这件事的代号。我们的运行时 ASM 是 {@code org.ow2.asm:asm:9.11.1}（见 {@code build.gradle} 的注释：
 * 必须 ≥ 运行期 JDK 的 class file 版本，本机 run JDK 25 = major 69）。
 *
 * <p>与上游的差别：上游用反射从 {@code Opcodes} 里探测实际版本；我们直接声明
 * {@code (9 << 16) | 11} 并给出同义的方法。这样做的理由是我们**知道**自己带的是哪一版
 * （依赖写死在 build 里），反射探测只会带来「探测失败就静默降级」的第二条路。
 */
public final class ASM {

    /** 我们带的 ASM API 版本：major 9 / minor 11（与 {@code org.ow2.asm:asm:9.11.1} 一致）。 */
    public static final int API_VERSION = (9 << 16) | 11;

    private ASM() {
    }

    /** 上游: ASM 版本是否不低于 {@code majorVersion}。 */
    public static boolean isAtLeastVersion(int majorVersion) {
        return getApiVersionMajor() >= majorVersion;
    }

    /** 上游: 版本是否不低于 {@code major.minor}。 */
    public static boolean isAtLeastVersion(int majorVersion, int minorVersion) {
        return getApiVersionMajor() > majorVersion
                || (getApiVersionMajor() == majorVersion && getApiVersionMinor() >= minorVersion);
    }

    /** 上游: 版本是否不低于 {@code major.minor.patch}（patch 位我们不跟踪，等价于 major.minor）。 */
    public static boolean isAtLeastVersion(int majorVersion, int minorVersion, int patchVersion) {
        return isAtLeastVersion(majorVersion, minorVersion);
    }

    /** 上游: API 主版本。 */
    public static int getApiVersionMajor() {
        return API_VERSION >> 16;
    }

    /** 上游: API 次版本。 */
    public static int getApiVersionMinor() {
        return API_VERSION & 0xFFFF;
    }

    /** 上游: {@code "9.11"} 形态的版本串。 */
    public static String getApiVersionString() {
        return getApiVersionMajor() + "." + getApiVersionMinor();
    }

    /** 上游: ASM 实现的版本串（与 API 版本一致，我们只带一套）。 */
    public static String getVersionString() {
        return getApiVersionString();
    }

    /** 上游: 这套 ASM 能读写的最高 class file 主版本（9.11.1 支持到 major 69）。 */
    public static int getMaxSupportedClassVersion() {
        return Opcodes.V25;
    }
}
