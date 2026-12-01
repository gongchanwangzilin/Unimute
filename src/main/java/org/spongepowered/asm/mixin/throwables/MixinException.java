package org.spongepowered.asm.mixin.throwables;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.throwables.MixinException}：
 * mixin 引擎的统一受检失败（语料 28 个制品 import 它做 catch 分支）。
 *
 * <p>上游它是 {@link RuntimeException} 的子类，消息即人话；这里逐字一致。**没有**任何未实现成员：
 * 消息、cause 与继承关系就是它的全部语义。
 */
public class MixinException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MixinException() {
        super();
    }

    public MixinException(String message) {
        super(message);
    }

    public MixinException(Throwable cause) {
        super(cause);
    }

    public MixinException(String message, Throwable cause) {
        super(message, cause);
    }
}
