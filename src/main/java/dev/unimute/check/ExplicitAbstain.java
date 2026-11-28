package dev.unimute.check;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 显式弃权标注：唯一允许静态检查放行的方式。必须同时给出所依据的条款与具体理由，
 * 且条款必须存在于 contracts/clauses.json（由 StaticCheckRulesTest 校验）。
 *
 * <p>这不是“豁免名单”：它把“这里为什么可以不做”固定成审计可见的文本，
 * 而不是让代码默默跳过。
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface ExplicitAbstain {

    /** 依据的契约条款编号，例如 CLS-003。 */
    String clause();

    /** 具体理由：为什么该缺失不需要报告，信息在何处被保留。 */
    String reason();
}
