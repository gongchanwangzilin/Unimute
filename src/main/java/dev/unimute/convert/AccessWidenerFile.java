package dev.unimute.convert;

import dev.unimute.ir.UmIr;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Access Widener 文件解析：{@code .accesswidener} 是**生效声明**（宿主据此放宽访问），不是台账。
 *
 * <p>语法（Fabric AW v1/v2 的子集）：首行 {@code accesswidener v1 named}，随后每行
 * {@code <modifier> <kind> <target...>}，{@code #} 起注释，空行忽略。
 *
 * <ul>
 *   <li>{@code accessible|extendable|mutable class <内部名>} → 目标就是类名；</li>
 *   <li>{@code accessible method <owner> <name> <descriptor>} → 目标 {@code owner#name} 加描述符；</li>
 *   <li>{@code accessible field <owner> <name> <descriptor>} → 目标 {@code owner#name} 加描述符。</li>
 * </ul>
 *
 * <p>{@code transitive-*} 前缀（v2）与其它未知修饰符**不猜**：逐条记成待评审的声明，由调用方决定
 * 是进能力缺口台账还是拒绝。解析失败同样不吞——返回 {@link Outcome.Refused}，理由带行号与原文。
 */
public final class AccessWidenerFile {

    /** 一个 AW 文件的读取结果。 */
    public sealed interface Outcome {

        /** 解析成功：逐条生效声明 + 本加载器不认识的修饰符行（原样，带行号）。 */
        record Parsed(List<UmIr.AccessWidenerDeclaration> declarations, List<String> unsupportedLines)
                implements Outcome {
            public Parsed {
                declarations = List.copyOf(declarations);
                unsupportedLines = List.copyOf(unsupportedLines);
            }
        }

        /** 文件本身不可用（没有头部、行数不对、目标段缺失）。 */
        record Refused(String detail, int line) implements Outcome {}
    }

    private AccessWidenerFile() {}

    /**
     * 解析 AW 文本。
     *
     * @param entry 该文件在制品内的条目路径，只用于错误信息
     * @param text  文件原文
     */
    public static Outcome parse(String entry, String text) {
        List<UmIr.AccessWidenerDeclaration> declarations = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        String[] lines = new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).split("\n", -1);
        boolean headerSeen = false;
        for (int index = 0; index < lines.length; index++) {
            String raw = lines[index];
            String line = raw.contains("#") ? raw.substring(0, raw.indexOf('#')) : raw;
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!headerSeen) {
                if (!trimmed.startsWith("accesswidener ")) {
                    return new Outcome.Refused(
                            entry + " 第 " + (index + 1) + " 行不是 accesswidener 头部: " + trimmed, index + 1);
                }
                headerSeen = true;
                continue;
            }
            Outcome parsed = parseLine(entry, trimmed, index + 1, declarations, unsupported);
            if (parsed != null) {
                return parsed;
            }
        }
        if (!headerSeen) {
            return new Outcome.Refused(entry + " 没有 accesswidener 头部行，文件为空或只有注释", 1);
        }
        return new Outcome.Parsed(declarations, unsupported);
    }

    /** 解析一行；返回非空表示这一行不可用（要拒绝）。 */
    private static Outcome parseLine(
            String entry,
            String line,
            int lineNumber,
            List<UmIr.AccessWidenerDeclaration> declarations,
            List<String> unsupported) {
        String[] parts = line.split("\\s+");
        if (parts.length < 3) {
            return new Outcome.Refused(entry + " 第 " + lineNumber + " 行少于三段: " + line, lineNumber);
        }
        UmIr.AccessModifier modifier = modifierOf(parts[0]);
        if (modifier == null) {
            // v2 的 transitive-* 与未来扩展：不猜语义，原样交给调用方记缺口。
            unsupported.add(line);
            return null;
        }
        UmIr.AccessTargetKind kind = kindOf(parts[1]);
        if (kind == null) {
            return new Outcome.Refused(
                    entry + " 第 " + lineNumber + " 行的目标种类不是 class/method/field: " + parts[1], lineNumber);
        }
        String target = targetOf(kind, parts, line, lineNumber, entry);
        if (target == null) {
            return new Outcome.Refused(entry + " 第 " + lineNumber + " 行的目标段不完整: " + line, lineNumber);
        }
        declarations.add(new UmIr.AccessWidenerDeclaration(modifier, kind, target));
        return null;
    }

    private static String targetOf(
            UmIr.AccessTargetKind kind, String[] parts, String line, int lineNumber, String entry) {
        if (kind == UmIr.AccessTargetKind.CLASS) {
            return parts.length >= 3 ? parts[2] : null;
        }
        if (parts.length < 5) {
            return null;
        }
        return parts[2] + "#" + parts[3] + parts[4];
    }

    private static UmIr.AccessModifier modifierOf(String text) {
        return switch (text) {
            case "accessible" -> UmIr.AccessModifier.ACCESSIBLE;
            case "extendable" -> UmIr.AccessModifier.EXTENDABLE;
            case "mutable" -> UmIr.AccessModifier.MUTABLE;
            default -> null;
        };
    }

    private static UmIr.AccessTargetKind kindOf(String text) {
        return switch (text) {
            case "class" -> UmIr.AccessTargetKind.CLASS;
            case "method" -> UmIr.AccessTargetKind.METHOD;
            case "field" -> UmIr.AccessTargetKind.FIELD;
            default -> null;
        };
    }
}
