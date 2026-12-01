package dev.unimute.preflight.version;

/**
 * 判定中止：表或输入不能用来作答。**带码**，不是一句文本。
 *
 * <p>为什么是一个异常而不是返回值：能走到这里的调用点没有「判定结论」这个返回槽，而这条中止必须带码出去
 * （{@link XVersionCodes#TABLE_REJECTED} 一族），不能悄悄降级成「空表」——空表的后果是每一条目标都变成
 * 「模组声明不存在」，那是把我们的账记到模组头上，这个仓库记过很多次了。
 *
 * <p>三种码的分工写死在这里：
 *
 * <ul>
 *   <li>{@link XVersionCodes#VERSION_UNSUPPORTED}：这个目标版本/命名空间没有表——拒绝，绝不回落；</li>
 *   <li>{@link XVersionCodes#TABLE_FINGERPRINT_MISMATCH}：表字节与自述不符——手上这份不是自述那一份；</li>
 *   <li>{@link XVersionCodes#TABLE_REJECTED}：manifest/表不成形或缺 provenance。</li>
 * </ul>
 */
public final class TableRejected extends RuntimeException {

    private final String code;
    private final String detail;

    public TableRejected(String code, String detail) {
        this(code, detail, null);
    }

    public TableRejected(String code, String detail, Throwable cause) {
        super(code + ": " + detail, cause);
        this.code = code;
        this.detail = detail;
    }

    /** 登记过的判定码（{@link XVersionCodes}），产出点一律引用常量。 */
    public String code() {
        return code;
    }

    public String detail() {
        return detail;
    }
}
