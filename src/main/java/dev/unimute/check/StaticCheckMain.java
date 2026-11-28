package dev.unimute.check;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 命令行入口：{@code StaticCheckMain <目录或文件>... [--fail-on-findings]}。
 *
 * <p>输出格式固定为 {@code file:line:column [RULE] message}，便于在 CI 日志与机器解析之间复用。
 */
public final class StaticCheckMain {

    private StaticCheckMain() {}

    public static void main(String[] args) throws IOException {
        List<Path> roots = new ArrayList<>();
        boolean failOnFindings = false;
        for (String arg : args) {
            if ("--fail-on-findings".equals(arg)) {
                failOnFindings = true;
            } else {
                roots.add(Path.of(arg));
            }
        }
        if (roots.isEmpty()) {
            throw new IllegalArgumentException("用法: StaticCheckMain <目录或文件>... [--fail-on-findings]");
        }
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        List<Finding> findings = StaticCheckRunner.checkAll(roots);
        if (findings.isEmpty()) {
            out.println("OK: 0 findings — 规则 " + describeRules() + " 全部通过，检查范围 " + roots);
            return;
        }
        for (Finding finding : findings) {
            out.println(finding);
        }
        out.println("FAIL: " + findings.size() + " findings — 规则 " + describeRules());
        if (failOnFindings) {
            System.exit(1);
        }
    }

    private static String describeRules() {
        StringBuilder description = new StringBuilder();
        for (RuleId rule : RuleId.values()) {
            if (!description.isEmpty()) {
                description.append(',');
            }
            description.append(rule.name());
        }
        return description.toString();
    }
}
