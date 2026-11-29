package net.minecraftforge.eventbus.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Objects;

/**
 * Forge 事件基类。
 *
 * <h2>上游 eventbus 6.2.33（{@code eventbus-6.2.33.jar}，Forge 47.4.28 的版本清单实际随包的就是它）</h2>
 *
 * <p>为什么对齐 6.2.33 而不是 6.0.5：我们要答的是「玩家装的 Forge 1.20.1 模组链接的是哪一版 API」。
 * 6.0.5 → 6.2.33 之间上游加了 {@link #cancel()}、{@link #getPhase()}、
 * {@code EventPriority.MONITOR}、{@code Event.Result.isAllowed/isDenied/isDefault} {@code IEventBus#fire}，
 * 而 {@code MONITOR} 是 Forge 模组里最常见的优先级——缺它就是链接期 {@code NoSuchFieldError}。
 *
 * <p><b>已实现</b>（与上游同名同描述符，语义按 {@code javap -c} 的字节码逐条落）：
 * <ul>
 *   <li>{@code Event()}：{@code isCanceled=false}、{@code result=DEFAULT}、{@code phase=null}（上游 {@code <init>} 原文）；</li>
 *   <li>{@link #isCancelable()} / {@link #hasResult()}：<b>不看构造参数</b>，按类上的注解回答
 *       （{@code EventListenerHelper.isCancelable/hasResult}：{@code isAnnotationPresent} 命中本类即真，
 *       否则沿 {@code getSuperclass()} 向上找；{@code Event} 与 {@code Object} 恒假）。
 *       所以必须提供 {@link Cancelable} 与 {@link HasResult} 两个注解，否则「模组的事件是可取消的」这件事
 *       在我们这里永远答否；</li>
 *   <li>{@link #setCanceled(boolean)}：不可取消 → {@code UnsupportedOperationException}（报文带上类的
 *       {@code getCanonicalName()}）；已过 {@code MONITOR} 阶段 → {@code IllegalStateException}
 *       「Attempted to call Event#setCanceled() after the MONITOR phase」；否则写入；</li>
 *   <li>{@link #cancel()}：就是 {@code setCanceled(true)}（上游字节码三行）；</li>
 *   <li>{@link #getResult()} / {@link #setResult(Result)}：6.2.33 的 {@code setResult} <b>只写字段、不校验</b>
 *       （旧口径「不可取消就抛」是 6.0.5 的形态，会把正常模组判死）；</li>
 *   <li>{@link #getPhase()} / {@link #setPhase(EventPriority)}：{@code setPhase} 先 {@code requireNonNull}，
 *       再按 {@code seenPhase} 拒绝「往回走」的阶段（{@code IllegalArgumentException}）；</li>
 *   <li>{@link Result} 三个判定 {@code isDefault/isDenied/isAllowed}。</li>
 * </ul>
 *
 * <p><b>未实现</b>（上游有、我们没有）：
 * <ul>
 *   <li>{@code public ListenerList getListenerList()}——返回类型 {@code net.minecraftforge.eventbus.ListenerList}
 *       是上游派发机内部的监听器链表与性能计数器。我们还没有派发机，造一个假的链表只会让读到它的模组
 *       以为自己的监听器挂上了。缺这个方法时，模组若调它得到 {@code NoSuchMethodError}，不是假值。
 *       同一族的 {@code EventListenerHelper} 也因此只有注解判据、没有 {@code ListenerList} 缓存。</li>
 * </ul>
 */
public class Event {

    private boolean isCanceled;
    private Result result = Result.DEFAULT;
    private EventPriority phase;

    /** 上游 {@code <init>} 的三行赋值：{@code isCanceled=false}、{@code result=DEFAULT}、{@code phase=null}。 */
    public Event() {
    }

    /**
     * 事件是否可以取消：由类上的 {@link Cancelable} 决定（沿父类向上找）。
     *
     * <p>上游 {@code EventListenerHelper.isCancelable}：{@code Event} 与 {@code Object} 恒假，
     * 其余按 {@code isAnnotationPresent(Cancelable.class)}，未命中则递归 {@code getSuperclass()}。
     */
    public boolean isCancelable() {
        return hasAnnotation(getClass(), Cancelable.class);
    }

    public boolean isCanceled() {
        return isCanceled;
    }

    public void setCanceled(boolean value) {
        if (!isCancelable()) {
            throw new UnsupportedOperationException(
                    "Attempted to set the cancelation state on " + getClass().getCanonicalName()
                            + " which is not cancelable! Are you missing a @Cancelable annotation?");
        }
        if (seenPhase(EventPriority.MONITOR)) {
            throw new IllegalStateException("Attempted to call Event#setCanceled() after the MONITOR phase");
        }
        this.isCanceled = value;
    }

    /** 上游 {@code cancel()} 就是 {@code setCanceled(true)}。 */
    public void cancel() {
        setCanceled(true);
    }

    /** 事件是否带结果：由类上的 {@link HasResult} 决定（沿父类向上找）。 */
    public boolean hasResult() {
        return hasAnnotation(getClass(), HasResult.class);
    }

    public Result getResult() {
        return result;
    }

    /** 6.2.33 的 {@code setResult} 只写字段：上游字节码只有 {@code putfield}，没有可取消性校验。 */
    public void setResult(Result value) {
        this.result = value;
    }

    public EventPriority getPhase() {
        return phase;
    }

    public void setPhase(EventPriority priority) {
        Objects.requireNonNull(priority, "setPhase argument must not be null");
        if (seenPhase(priority)) {
            throw new IllegalArgumentException("Cannot set phase to " + priority + " after phase " + phase
                    + " has already been seen");
        }
        this.phase = priority;
    }

    /**
     * 上游 {@code seenPhase}：{@code phase == null} 视作 {@code -1}，其余取其 {@code ordinal()},
     * 返回 {@code current >= candidate.ordinal()}，也就是「已经走到这一步或更后」。
     */
    private boolean seenPhase(EventPriority candidate) {
        int current = phase == null ? -1 : phase.ordinal();
        return current >= candidate.ordinal();
    }

    /** 沿父类向上找注解；{@code Event} 与 {@code Object} 恒假（上游 {@code hasAnnotation} 的早退两行）。 */
    private static boolean hasAnnotation(Class<?> type, Class<? extends java.lang.annotation.Annotation> annotation) {
        if (type == Event.class || type == Object.class) {
            return false;
        }
        Class<?> current = type;
        while (current != null && current != Object.class) {
            if (current.isAnnotationPresent(annotation)) {
                return true;
            }
            current = current.getSuperclass();
        }
        return false;
    }

    /** 事件结果；与上游同名同序（{@code DENY, DEFAULT, ALLOW}）。 */
    public enum Result {
        /** 否决。 */
        DENY,
        /** 默认（等于不干预）。 */
        DEFAULT,
        /** 允许。 */
        ALLOW;

        /** 上游 {@code Result.isDefault()}。 */
        public boolean isDefault() {
            return this == DEFAULT;
        }

        /** 上游 {@code Result.isDenied()}。 */
        public boolean isDenied() {
            return this == DENY;
        }

        /** 上游 {@code Result.isAllowed()}。 */
        public boolean isAllowed() {
            return this == ALLOW;
        }
    }

    /**
     * 标记事件带结果（上游是 {@code Event} 的嵌套注解 {@code Event$HasResult}，
     * {@code @Retention(RUNTIME) @Target(TYPE)}，{@code javap -v} 逐项对齐）。
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    public @interface HasResult {
    }
}
