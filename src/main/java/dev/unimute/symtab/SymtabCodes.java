package dev.unimute.symtab;

/**
 * 符号表在「读它的人」这一侧可能给出的失败码。
 *
 * <p>这些码的产出点全在 {@link SymbolTable} 与 {@link SymbolLookup} 里，没有一个是只登记不产出。
 * 它们**不是**制品级拒绝码，所以不进 {@code dev.unimute.failure.HostCodes}：那一张表管的是「我们拒绝某个模组」
 * 的理由，而这里管的是「我们自己的数据读不出来」。混进那张表会让按码聚合的拒绝数多出一批与模组无关的条目。
 *
 * <p>其中 {@link #CONTENT_FINGERPRINT_MISMATCH} 是这套数据唯一的完整性闸门：产物按内容寻址，文件名说是什么
 * 指纹，内容就必须是什么指纹。拿一份被换掉或过期的表当基准，得出的结论会集体指向模组，而模组是对的。
 */
public final class SymtabCodes {

    /** 这张表里没有这个符号——「查过了，确实没有」。 */
    public static final String SYMBOL_ABSENT = "SYMTAB_SYMBOL_ABSENT";

    /** 这份数据根本不覆盖这个版本——「没查，因为没这份表」。与 {@link #SYMBOL_ABSENT} 是两件事。 */
    public static final String VERSION_NOT_COVERED = "SYMTAB_VERSION_NOT_COVERED";

    /** 有更早的版本可比，但它与目标版本的命名空间不同，硬比会把每个符号都算成新增。 */
    public static final String NOT_COMPARABLE_NAMESPACE = "SYMTAB_NOT_COMPARABLE_NAMESPACE";

    /** 文件名里的指纹与内容指纹不符。 */
    public static final String CONTENT_FINGERPRINT_MISMATCH = "SYMTAB_CONTENT_FINGERPRINT_MISMATCH";

    /** 表头声明的版本标识与文件名里的版本标识不符。 */
    public static final String VERSION_MISMATCH = "SYMTAB_VERSION_MISMATCH";

    /** 表体坏了：行类型不认识、计数与正文不符、成员行在自己的类行之前。 */
    public static final String TABLE_CORRUPT = "SYMTAB_TABLE_CORRUPT";

    /** 版本谱系文件缺失、无法解析，或与随包的表对不上。 */
    public static final String LINEAGE_MALFORMED = "SYMTAB_LINEAGE_MALFORMED";

    private SymtabCodes() {}
}
