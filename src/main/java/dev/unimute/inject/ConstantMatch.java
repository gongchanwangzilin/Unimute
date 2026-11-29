package dev.unimute.inject;

import java.util.Objects;
import java.util.Optional;

/**
 * 一条 {@code @ModifyConstant} 里的 {@code @Constant} 判别式。
 *
 * <p>上游 {@code BeforeConstant} 的判据（{@code BeforeConstant.java:56-92} 的构造与
 * {@code validateDiscriminator}）：
 *
 * <ol>
 *   <li>判别式字段里<b>恰好一个</b>被写出来时，按<b>值相等</b>匹配（{@code intValue}/{@code floatValue}/
 *       {@code longValue}/{@code doubleValue}/{@code stringValue}/{@code classValue}/{@code nullValue}），
 *       此时<b>不看</b>处理器的返回类型。</li>
 *   <li>一个都没写时（上游默认构造 {@code @Constant(log=true)}），按<b>处理器的返回类型</b>匹配该类型的所有常量。</li>
 *   <li>写了不止一个时上游直接抛 {@code InvalidInjectionException}（"Conflicting constant discriminators"）。</li>
 * </ol>
 *
 * <p>{@code ordinal} 是「同一次匹配里的第几个」（0 基），{@code -1} 表示全部匹配。
 *
 * @param kind     判别式种类；{@link Kind#BY_TYPE} 表示「按处理器返回类型匹配」这一形态
 * @param value    判别式的值：{@code Integer}/{@code Float}/{@code Long}/{@code Double}/{@code String}/
 *                 类的内部名（{@code Kind#CLASS}）/空（{@code Kind#NULL}/{@code Kind#BY_TYPE}）
 * @param type     常量在 JVM 里的描述符，例如 {@code I}、{@code D}、{@code Ljava/lang/String;}/{@code Ljava/lang/Class;}
 * @param ordinal  {@code @Constant.ordinal}，未写时为 {@code -1}（全部匹配）
 */
public record ConstantMatch(Kind kind, Optional<Object> value, String type, int ordinal) {

    /** 判别式种类。 */
    public enum Kind {
        INT,
        FLOAT,
        LONG,
        DOUBLE,
        STRING,
        CLASS,
        NULL,
        BY_TYPE
    }

    public ConstantMatch {
        Objects.requireNonNull(kind, "constantMatch.kind");
        Objects.requireNonNull(value, "constantMatch.value");
        type = Texts.require(type, "constantMatch.type");
        if (ordinal < -1) {
            throw new IllegalArgumentException("constantMatch.ordinal 只能是 -1 或非负数: " + ordinal);
        }
        if (kind == Kind.BY_TYPE && value.isPresent()) {
            throw new IllegalArgumentException("按类型匹配的判别式不该带值");
        }
    }

    /** 确定性文本，用于台账与排序键。 */
    public String describe() {
        StringBuilder text = new StringBuilder(kind.name());
        value.ifPresent(found -> text.append('=').append(found));
        if (kind == Kind.BY_TYPE) {
            text.append('=').append(type);
        }
        if (ordinal >= 0) {
            text.append(" ordinal=").append(ordinal);
        }
        return text.toString();
    }
}
