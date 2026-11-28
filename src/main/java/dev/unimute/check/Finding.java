package dev.unimute.check;

/** 一条静态检查发现。行号与列号基于源文件（1 起）。 */
public record Finding(RuleId rule, String file, long line, long column, String message) {

    @Override
    public String toString() {
        return file + ":" + line + ":" + column + " [" + rule.name() + "] " + message;
    }
}
