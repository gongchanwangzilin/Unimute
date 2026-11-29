package net.minecraftforge.eventbus.api;

/**
 * Forge 事件基类（对标 Forge 1.20.1 的 {@code net.minecraftforge.eventbus.api.Event}）。
 *
 * <p>模组的监听器签名里带着这个类型，所以它必须能被解析。语义按上游实现的部分：{@link #getResult()}、
 * {@link #setResult(Result)}、{@link #hasResult()}、{@link #isCancelable()}、{@link #isCanceled()}、
 * {@link #setCanceled(boolean)}；**未实现**：{@link #setPhase(EventPriority)}——上游按阶段校验投递顺序，
 * 我们没有那套阶段机，所以它抛 {@link UnsupportedOperationException}，绝不假装设置成功。
 *
 * <p>{@code setResult} 在不可取消的事件上必须抛（上游如此），模组会据此判断自己能不能改结果。
 */
public class Event {

    /** 事件结果；与上游同名同序。 */
    public enum Result {
        /** 否决。 */
        DENY,
        /** 默认（默认值，等于不干预）。 */
        DEFAULT,
        /** 允许。 */
        ALLOW
    }

    private final boolean cancelable;
    private boolean canceled;
    private Result result = Result.DEFAULT;

    /** 上游的无参构造器：不可取消事件。 */
    public Event() {
        this(false);
    }

    /** 上游的带参构造器：{@code cancelable} 决定 {@link #setResult(Result)} 是否合法。 */
    public Event(boolean cancelable) {
        this.cancelable = cancelable;
    }

    public Result getResult() {
        return result;
    }

    /** 设置结果；不可取消的事件上不许设置，上游同样抛。 */
    public void setResult(Result value) {
        if (!cancelable) {
            throw new UnsupportedOperationException(
                    "不可取消的事件不能设置结果，这是 Forge 1.20.1 的语义: " + getClass().getName());
        }
        // 上游语义：不可取消时抛；可取消时允许任意 Result（含 DEFAULT）。
        this.result = value;
    }

    public boolean hasResult() {
        return result != Result.DEFAULT;
    }

    public boolean isCancelable() {
        return cancelable;
    }

    public boolean isCanceled() {
        return canceled;
    }

    /** 取消/恢复；不可取消的事件上取消同样非法，与上游一致。 */
    public void setCanceled(boolean value) {
        if (!cancelable && value) {
            throw new UnsupportedOperationException(
                    "不可取消的事件不能被取消，这是 Forge 1.20.1 的语义: " + getClass().getName());
        }
        this.canceled = value;
    }

    /**
     * 投递阶段。
     *
     * <p>未实现：我们没有上游那套「按优先级分阶段、可中途改阶段」的投递机，所以这里抛而不是静默接受——
     * 假装设置成功会让模组以为自己的阶段生效。
     */
    public void setPhase(EventPriority priority) {
        throw new UnsupportedOperationException(
                "本加载器尚未实现 Forge 事件阶段机（setPhase），不接受该调用: " + priority);
    }
}
