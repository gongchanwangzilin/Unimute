package dev.unimute.host;

import java.util.List;
import java.util.Objects;
import org.objectweb.asm.ClassReader;

/**
 * 单类入口：输入一份原版 jar 里的混淆字节，返回写后的 intermediary 字节。
 *
 * <p>它<b>不自己改写</b>：引擎是 {@link GameClassRemap}（tiny-remapper），本类只做「按类名把整 jar
 * 重写结果里对应的那一份取回来」。留这个入口是因为夹具与 {@link RemappedGameClasses} 都按「一类一份
 * 字节」思考，而整份重写在语义上仍然是逐类可用的——同一个类不会因为还有别的类一起被重写而得到不同答案。
 *
 * <p>边界（明写，不静默）：传入的字节必须就是原版 jar 里那一份。传别处的同名类会拿到 jar 里那份，
 * 因为缓存按类名索引；产品路径不经过这里（走 {@link RemappedGameClasses}，它在取回之前先核对
 * 签名未丢、混淆名未残留）。
 */
public final class IntermediaryClassRewriter {

    private final IntermediaryNames names;

    public IntermediaryClassRewriter(IntermediaryNames names) {
        this.names = Objects.requireNonNull(names, "names");
    }

    /** 读入混淆字节，返回 intermediary 命名的字节；同一个类恒得同一份结果。 */
    public byte[] rewrite(byte[] officialBytes) {
        Objects.requireNonNull(officialBytes, "officialBytes");
        String official = new ClassReader(officialBytes).getClassName();
        String intermediary = names.mapClass(official);
        byte[] rewritten = names.remappedGameClasses(List.of()).get(intermediary);
        if (rewritten == null) {
            throw new IllegalStateException("重写结果里没有这个类: official=" + official
                    + " intermediary=" + intermediary + "（重写表大小="
                    + names.remappedGameClasses(List.of()).size() + "）");
        }
        return rewritten;
    }
}
