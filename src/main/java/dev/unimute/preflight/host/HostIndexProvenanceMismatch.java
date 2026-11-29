package dev.unimute.preflight.host;

import dev.unimute.failure.LoadRefusal;

/**
 * 读到的宿主索引自称是我们的产物，但自证指纹对不上当前生成器：**我们拿着过期索引在作答**。
 *
 * <p>为什么是一个异常而不是一个布尔：能走到这里的调用点都没有「拒绝记录」这个返回值，
 * 而这条拒绝必须带码出去（{@code HOST_INDEX_PROVENANCE_MISMATCH}），不能悄悄降级成空索引——
 * 空索引的后果是每一条目标都变成「模组声明不存在」，那是把我们的账记到模组头上，
 * 也正是这个仓库记过多次的那个坑。
 *
 * <p>携带 {@link LoadRefusal} 而不只是文本：调用方的拒绝汇要能原样收下这条记录（码、subject、clause、detail），
 * 而不是从异常消息里再解析一遍。
 */
public final class HostIndexProvenanceMismatch extends RuntimeException {

    private final LoadRefusal refusal;

    public HostIndexProvenanceMismatch(LoadRefusal refusal, Throwable cause) {
        super(refusal.code() + ": " + refusal.detail(), cause);
        this.refusal = refusal;
    }

    /** 这条拒绝的结构化记录：码、subject、clause、detail、归因，一个字段都不少。 */
    public LoadRefusal refusal() {
        return refusal;
    }
}
