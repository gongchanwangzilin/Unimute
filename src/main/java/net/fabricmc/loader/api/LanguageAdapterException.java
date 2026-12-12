package net.fabricmc.loader.api;

/**
 * 上游 {@code fabric-loader 0.15.11} 的 {@code LanguageAdapterException}：语言适配器在造对象时抛的异常。
 *
 * <p><b>依据</b>：{@code fabric-loader-0.15.11.jar} 的 {@code javap -p -s}——三个构造器
 * {@code (String)}、{@code (Throwable)}、{@code (String, Throwable)}，无其它成员。上游标注了
 * {@code @SuppressWarnings("serial")} 而不写 {@code serialVersionUID}，这里照抄：加了序列号就与上游
 * 的隐式值不一致，跨版本反序列化会静默失败。
 *
 * <p>实现情况：三个构造器全部实现，语义就是 {@link Exception} 对应的转发。
 */
@SuppressWarnings("serial")
public class LanguageAdapterException extends Exception {

    /** 只给一句话原因。 */
    public LanguageAdapterException(String s) {
        super(s);
    }

    /** 只给根因；消息取根因的 {@code toString()}（上游用 {@code super(Throwable)} 的同一个语义）。 */
    public LanguageAdapterException(Throwable t) {
        super(t);
    }

    /** 一句话原因 + 根因。 */
    public LanguageAdapterException(String s, Throwable t) {
        super(s, t);
    }
}
