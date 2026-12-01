package dev.unimute.symtab;

import java.io.IOException;
import java.util.Locale;

/**
 * 符号的种类。类与成员是两种不同的问法：问「类在不在」只需要一个名字，问「成员在不在」必须
 * 名字 + 描述符一起给——只按名字查会把同名的另一个重载当成同一个成员（intermediary 里同名不同描述符是常态）。
 */
public enum SymbolKind {
    CLASS,
    METHOD,
    FIELD;

    /** 命令行与档名里的写法。 */
    public String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static SymbolKind parse(String text) {
        return switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "class" -> CLASS;
            case "method", "m" -> METHOD;
            case "field", "f" -> FIELD;
            default -> throw new IllegalArgumentException(
                    "kind 只认 class|method|field（也接受 m|f），读到「" + text + "」");
        };
    }

    /** 表体里的单字母标记。 */
    static SymbolKind fromRow(char row) throws IOException {
        return switch (row) {
            case 'M' -> METHOD;
            case 'F' -> FIELD;
            default -> throw new IOException("成员行标记只认 M|F，读到「" + row + "」");
        };
    }
}
