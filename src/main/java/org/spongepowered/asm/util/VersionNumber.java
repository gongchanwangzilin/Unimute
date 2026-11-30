package org.spongepowered.asm.util;

import java.io.Serializable;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.util.VersionNumber}：语义化版本号
 * （语料 25 个制品，用来判 {@code @Mixin(remap=)}／配置里的版本约束与 {@code MixinEnvironment} 兼容级）。
 *
 * <p><b>已实现</b>：{@code parse}、{@code compareTo}，以及 {@code getMajor/Minor/Patch/Revision/Build/Tag}、
 * {@code toString}、{@code equals}/{@code hashCode}。解析规则按上游：{@code A.B.C.D} 四段数字，
 * {@code -tag} 结尾是预发布标记，{@code +build} 是构建号。
 *
 * <p><b>与上游的差别</b>：上游把每段都当 {@code int} 且溢出时抛；这里同样抛 {@link IllegalArgumentException}，
 * 消息里带上原串。缺省的段按 0 处理，与上游 {@code VersionNumber.parse("1.2")} 等价。
 */
public final class VersionNumber implements Comparable<VersionNumber>, Serializable {

    private static final long serialVersionUID = 1L;

    private final int major;

    private final int minor;

    private final int patch;

    private final int revision;

    private final int build;

    private final String tag;

    private VersionNumber(int[] segments, String tag, int build) {
        this.major = segments[0];
        this.minor = segments[1];
        this.patch = segments[2];
        this.revision = segments[3];
        this.build = build;
        this.tag = tag;
    }

    /** 上游: 解析版本串。 */
    public static VersionNumber parse(String string) {
        if (string == null) {
            throw new IllegalArgumentException("版本串不能为 null");
        }
        String tag = null;
        int build = 0;
        String work = string.trim();
        int plus = work.indexOf('+');
        if (plus >= 0) {
            String buildPart = work.substring(plus + 1);
            work = work.substring(0, plus);
            try {
                build = Integer.parseInt(buildPart);
            } catch (NumberFormatException broken) {
                throw new IllegalArgumentException("版本串的构建号不是整数: " + string, broken);
            }
        }
        int dash = work.indexOf('-');
        if (dash >= 0) {
            tag = work.substring(dash + 1);
            work = work.substring(0, dash);
        }
        String[] parts = work.split("\\.");
        int[] segments = new int[4];
        for (int index = 0; index < Math.min(parts.length, 4); index++) {
            try {
                segments[index] = Integer.parseInt(parts[index]);
            } catch (NumberFormatException broken) {
                throw new IllegalArgumentException("版本串的数字段不合法: " + string, broken);
            }
        }
        return new VersionNumber(segments, tag, build);
    }

    public int getMajor() {
        return this.major;
    }

    public int getMinor() {
        return this.minor;
    }

    public int getPatch() {
        return this.patch;
    }

    public int getRevision() {
        return this.revision;
    }

    public int getBuild() {
        return this.build;
    }

    public String getTag() {
        return this.tag;
    }

    @Override
    public int compareTo(VersionNumber other) {
        if (other == null) {
            throw new IllegalArgumentException("不能与 null 比较版本");
        }
        int result = Integer.compare(this.major, other.major);
        if (result == 0) {
            result = Integer.compare(this.minor, other.minor);
        }
        if (result == 0) {
            result = Integer.compare(this.patch, other.patch);
        }
        if (result == 0) {
            result = Integer.compare(this.revision, other.revision);
        }
        if (result == 0) {
            // 上游: 有 tag 的是预发布，排在同号正式版之前。
            if (this.tag == null && other.tag != null) {
                result = 1;
            } else if (this.tag != null && other.tag == null) {
                result = -1;
            } else if (this.tag != null) {
                result = this.tag.compareTo(other.tag);
            }
        }
        if (result == 0) {
            result = Integer.compare(this.build, other.build);
        }
        return result;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof VersionNumber number && compareTo(number) == 0;
    }

    @Override
    public int hashCode() {
        return (this.major * 31 + this.minor) * 31 + this.patch;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(this.major).append('.').append(this.minor).append('.').append(this.patch);
        if (this.revision > 0) {
            sb.append('.').append(this.revision);
        }
        if (this.tag != null) {
            sb.append('-').append(this.tag);
        }
        if (this.build > 0) {
            sb.append('+').append(this.build);
        }
        return sb.toString();
    }
}
