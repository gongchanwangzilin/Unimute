package dev.unimute.failure;

/**
 * 一次拒绝加载的结构化记录。构造即校验：拒绝理由不得空泛，必须引用真实条款，
 * 且归因标签必须与证据形态一致。
 */
public record LoadRefusal(
        String code,
        String subject,
        String clause,
        String detail,
        Attribution attribution,
        boolean residualAttribution) {

    private static final int MIN_DETAIL_LENGTH = 16;

    public LoadRefusal {
        code = requireText(code, "code");
        subject = requireText(subject, "subject");
        clause = requireText(clause, "clause");
        detail = requireText(detail, "detail");
        if (attribution == null) {
            throw new IllegalArgumentException("拒绝记录必须携带归因证据，禁止无证据定责: " + code);
        }
        if (detail.length() < MIN_DETAIL_LENGTH) {
            throw new IllegalArgumentException(
                    "拒绝理由过短，属于空泛理由（需 ≥ " + MIN_DETAIL_LENGTH + " 字符）: " + detail);
        }
        dev.unimute.contract.ClauseRegistry.getInstance().require(clause);
    }

    public FailureKind kind() {
        return attribution.kind();
    }

    @Override
    public String toString() {
        return kind() + "/" + code + " clause=" + clause + " subject=" + subject + " detail=" + detail;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("拒绝记录字段不得为空: " + field);
        }
        return value;
    }
}
