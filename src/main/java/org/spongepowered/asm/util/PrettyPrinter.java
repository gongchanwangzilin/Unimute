package org.spongepowered.asm.util;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.util.PrettyPrinter}：注入引擎与插件的
 * 诊断表格打印器（语料 29 个制品）。上游把它当「多行 kv + 分隔线」的字符串工具用。
 *
 * <p><b>已实现</b>：{@code kv}（两个重载）、{@code kvWidth}、{@code hr}、{@code add}（字符串与
 * {@link IPrettyPrintable}）、{@code print}、{@code printTo}、{@code toString}。
 *
 * <p><b>与上游的差别</b>：上游还有带方框字符的 {@code box()} 与颜色标记（JAnsi）；我们只做纯文本对齐，
 * 因为宿主日志里不认 ANSI 颜色。没声明 {@code box}/{@code add(PrettyPrinter)} 之外的装饰成员——
 * 模组调它们会拿到 {@code NoSuchMethodError}，而不是一个空表格。
 */
public class PrettyPrinter {

    private final List<String> lines = new ArrayList<>();

    private int kvWidth = 40;

    /** 上游: 可以被 {@link PrettyPrinter#add(IPrettyPrintable)} 打印的对象。 */
    public interface IPrettyPrintable {

        void print(PrettyPrinter printer);
    }

    /** 上游: 一条分隔线。 */
    public PrettyPrinter hr() {
        this.lines.add("--------------------------------------------------");
        return this;
    }

    /** 上游: 设置键列宽度。 */
    public PrettyPrinter kvWidth(int width) {
        this.kvWidth = width;
        return this;
    }

    /** 上游: 打一行键值。 */
    public PrettyPrinter kv(String key, String format, Object... args) {
        return kv(key, String.format(format, args));
    }

    /** 上游: 打一行键值（值为对象，按其 {@code toString()}）。 */
    public PrettyPrinter kv(String key, Object value) {
        String text = String.valueOf(value);
        StringBuilder sb = new StringBuilder();
        sb.append(key);
        for (int index = key.length(); index < this.kvWidth; index++) {
            sb.append(' ');
        }
        sb.append(text);
        this.lines.add(sb.toString());
        return this;
    }

    /** 上游: 打一段格式化文本。 */
    public PrettyPrinter add(String format, Object... args) {
        this.lines.add(String.format(format, args));
        return this;
    }

    /** 上游: 交给可打印对象自己往里写。 */
    public PrettyPrinter add(IPrettyPrintable printable) {
        if (printable != null) {
            printable.print(this);
        }
        return this;
    }

    /** 上游: 打到 stdout。 */
    public PrettyPrinter print() {
        return print(System.out);
    }

    /** 上游: 打到指定输出流。 */
    public PrettyPrinter print(PrintStream out) {
        out.println(this);
        return this;
    }

    /** 上游: 打到指定输出流（显式名字的重载）。 */
    public PrettyPrinter printTo(PrintStream out) {
        return print(out);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (String line : this.lines) {
            sb.append(line).append('\n');
        }
        return sb.toString();
    }
}
