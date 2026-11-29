package dev.unimute.host;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;

/**
 * 单类兜底：整份重写没输出某一项时，只把这一个类自己的名字（以及它对自己的引用）改掉再交给加载器。
 *
 * <p>为什么留着这条不完美的路：一个类没有被重命名，最坏的后果是那个类内部引用的名字对不上——
 * 那是**一处功能坏掉**；而直接拒绝启动的后果是**整个游戏一条命令都进不去**。两者不在一个量级上，
 * 所以先让游戏起来，再把这一处缺口喊出来（{@link RemappedGameClasses#REMAP_CLASS_FALLBACK}）。
 *
 * <p>它只做两件事：类名与本类的自引用（{@code SimpleRemapper} 会把 {@code InnerClasses} 里指向自己的
 * 那一条、{@code this$0} 的类型、以及方法体里对本类名的引用一起换掉）。其余引用原样保留——
 * 所以走过这条路的一份字节<b>过不了</b>混淆名残留那道门，这是这个方法存在的已知代价，不是遗漏。
 */
final class SingleClassRemap {

    private SingleClassRemap() {}

    /**
     * @param officialBytes     原版 jar 里的字节（混淆名）
     * @param officialInternal  该类的混淆内部名，例如 {@code bch$a}
     * @param intermediaryInternal 它该有的 intermediary 内部名，例如 {@code net/minecraft/class_6005$class_6006}
     */
    static byte[] rename(byte[] officialBytes, String officialInternal, String intermediaryInternal) {
        if (officialInternal == null || intermediaryInternal == null) {
            throw new IllegalStateException("单类兜底需要两个名字，实际 official=" + officialInternal
                    + " intermediary=" + intermediaryInternal);
        }
        ClassReader reader = new ClassReader(officialBytes);
        ClassWriter writer = new ClassWriter(reader, 0);
        reader.accept(new ClassRemapper(writer, new SimpleRemapper(officialInternal, intermediaryInternal)), 0);
        return writer.toByteArray();
    }
}
