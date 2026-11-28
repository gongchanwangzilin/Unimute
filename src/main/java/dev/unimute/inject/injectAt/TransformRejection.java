package dev.unimute.inject.injectAt;

import java.util.Objects;

/**
 * 一条变换层拒绝：带拒绝码、定位与具体理由。
 *
 * <p>与 {@link dev.unimute.inject.InjectionRejection} 一样是结果对象而不是异常：变换失败的正常归宿
 * 是成为 {@link TransformResult.Rejected} 里的一条记录，调用方不需要 try/catch 才能处理。
 *
 * @param code        拒绝码
 * @param targetClass 宿主类（点分二进制名；字节码不可解析时为 {@code <unreadable>}）
 * @param member      计划指向的宿主成员 {@code name+descriptor}
 * @param handler     计划声明的处理器 {@code name+descriptor}
 * @param reason      具体理由，含被拒绝的原始字面量
 */
public record TransformRejection(
        TransformRejectionCode code, String targetClass, String member, String handler, String reason) {

    public TransformRejection {
        Objects.requireNonNull(code, "transformRejection.code");
        targetClass = require(targetClass, "transformRejection.targetClass");
        member = require(member, "transformRejection.member");
        handler = require(handler, "transformRejection.handler");
        reason = require(reason, "transformRejection.reason");
    }

    /** 单行摘要，形如 {@code AT_KIND_UNSUPPORTED [bench.Host#tick()V] onTail()V: ...}。 */
    public String summary() {
        return code.name() + " [" + targetClass + "#" + member + "] " + handler + ": " + reason;
    }

    private static String require(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("字段不得为空: " + field);
        }
        return value;
    }
}
