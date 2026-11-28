package dev.unimute.inject.arg;

import java.util.Objects;

/**
 * 一条拒绝：带拒绝码、主体、定位与具体理由。调用方拿到的永远不是一句笼统的"不支持"。
 *
 * <p>本类型不抛异常：解析失败与定位失败的正常归宿是成为结果里的一条记录（AGENTS.md 第 2 条：
 * 不允许隐藏错误）。
 *
 * @param code        拒绝码
 * @param subject     拒绝针对的类：解析期是 Mixin 类，定位期是宿主目标类（点分二进制名）
 * @param declaration 定位：解析期是处理器成员 {@code name+descriptor}，定位期是目标成员
 * @param reason      具体理由，必须点名"哪条规则、哪个字段、什么形态"，并带上被拒绝的原始字面量
 */
public record ArgRefusal(ArgRefusalCode code, String subject, String declaration, String reason) {

    public ArgRefusal {
        Objects.requireNonNull(code, "argRefusal.code");
        subject = require(subject, "argRefusal.subject");
        declaration = require(declaration, "argRefusal.declaration");
        reason = require(reason, "argRefusal.reason");
    }

    /** 单行摘要，形如 {@code ARG_INDEX_OUT_OF_RANGE [a.b.Mixin] onTick()V: ...}。 */
    public String summary() {
        return code.name() + " [" + subject + "] " + declaration + ": " + reason;
    }

    private static String require(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
        return value;
    }
}
