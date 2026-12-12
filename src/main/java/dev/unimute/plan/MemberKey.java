package dev.unimute.plan;

import java.util.Objects;

/**
 * 成员身份键：**owner + 名字 + 描述符 + 种类**，四样都要。
 *
 * <p>为什么不能只比名字：同一个 owner 上 {@code foo()V} 与 {@code foo(I)V} 是两个成员，只比名字会把重载当冲突，
 * 于是正常模组被改名——这正是「默认不改名」最容易破的地方。为什么不能只比描述符：同描述符的两个成员在本仓库
 * 是常态（intermediary 只给被登记的那条起名，另一条留混淆名），只比描述符会命中同签名的另一条。
 */
public record MemberKey(String owner, String name, String descriptor, Kind kind) {

    /** 成员种类。方法与字段分属两条指令族，混成一个键会让「同名字段 vs 方法」被判成冲突。 */
    public enum Kind {
        METHOD,
        FIELD
    }

    public MemberKey {
        requireText(owner, "memberKey.owner");
        requireText(name, "memberKey.name");
        requireText(descriptor, "memberKey.descriptor");
        Objects.requireNonNull(kind, "memberKey.kind");
    }

    /** 台账/摘要里的一行：{@code owner#name desc}。 */
    public String slot() {
        return owner + "#" + name + descriptor;
    }

    /** 换名字、其余不变。改名只改名字，描述符与 owner 一个字节不动。 */
    public MemberKey renamed(String newName) {
        return new MemberKey(owner, newName, descriptor, kind);
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不得为空");
        }
    }
}
