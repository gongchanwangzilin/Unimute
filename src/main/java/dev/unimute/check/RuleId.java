package dev.unimute.check;

/**
 * 静态检查规则编号。规则本身实现在 {@link RuleScanner}，原因与范围限制见 docs/static-check-rules.md。
 */
public enum RuleId {
    SC001("catch 块为空：异常被完全吞掉", "CLS-002"),
    SC002("catch 块既不抛出也不生成拒绝记录（仅记录日志或仅兜底）", "CLS-002"),
    SC003("null 守卫分支静默退出或返回默认值", "CLS-003"),
    SC004("catch 块内以默认值兜底返回", "CLS-003"),
    SC005("Objects.isNull/Objects.nonNull 守卫分支静默退出或返回默认值", "CLS-003"),
    SC006("Optional.isEmpty/Optional.isPresent 守卫分支静默退出或返回默认值", "CLS-003"),
    SC007("sealed 结果类型的失败分支未消费", "CLS-015"),
    SC008("同一个「记码 + 印一行」的失败汇出现第二个名字（别名就是第二个入口）", "CLS-002"),
    SC009("已登记诊断码在 HostCodes 之外还有第二份同值字面量定义（登记与产出分处两地）", "CLS-030");

    private final String description;
    private final String clause;

    RuleId(String description, String clause) {
        this.description = description;
        this.clause = clause;
    }

    public String description() {
        return description;
    }

    public String clause() {
        return clause;
    }
}
