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

    /** AW v2 的传递前缀：{@code transitive-accessible} 这类。 */
    private static final String TRANSITIVE_PREFIX = "transitive-";

    /** 一个 AW 文件的读取结果。 */
    public sealed interface Outcome {

        /** 解析成功：逐条生效声明 + 本加载器不认识的修饰符行（原样，带行号）。 */
        record Parsed(List<UmIr.AccessWidenerDeclaration> declarations, List<String> unsupportedLines, String namespace)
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
        String normalized = text.startsWith("﻿") ? text.substring(1) : text;
        String[] lines = normalized.split("\r?\n", -1);
        boolean headerSeen = false;
        String namespace = "";
        for (int index = 0; index < lines.length; index++) {
            String raw = lines[index];
            String line = raw.contains("#") ? raw.substring(0, raw.indexOf('#')) : raw;
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!headerSeen) {
                if (!isHeader(trimmed)) {
                    return new Outcome.Refused(
                            entry + " 第 " + (index + 1) + " 行不是 accesswidener 头部: " + trimmed, index + 1);
                }
                headerSeen = true;
                namespace = namespaceOf(trimmed);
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
        return new Outcome.Parsed(declarations, unsupported, namespace);
    }

    /** 解析一行；返回非空表示这一行不可用（要拒绝）。 */
    private static Outcome parseLine(
            String entry,
            String line,
            int lineNumber,
            List<UmIr.AccessWidenerDeclaration> declarations,
            List<String> unsupported) {
        List<String> parts = tokens(line);
        if (parts.size() < 3) {
            return new Outcome.Refused(entry + " 第 " + lineNumber + " 行少于三段: " + line, lineNumber);
        }
        UmIr.AccessModifier modifier = modifierOf(parts.get(0));
        if (modifier == null) {
            // 未识别的修饰符：不猜语义，原样交给调用方记缺口。transitive-* 不在此列（见下面两行）。
            unsupported.add(line);
            return null;
        }
        boolean transitive = parts.get(0).startsWith(TRANSITIVE_PREFIX);
        UmIr.AccessTargetKind kind = kindOf(parts.get(1));
        if (kind == null) {
            return new Outcome.Refused(
                    entry + " 第 " + lineNumber + " 行的目标种类不是 class/method/field: " + parts.get(1), lineNumber);
        }
        String target = targetOf(kind, parts, line, lineNumber, entry);
        if (target == null) {
            return new Outcome.Refused(entry + " 第 " + lineNumber + " 行的目标段不完整: " + line, lineNumber);
        }
        declarations.add(new UmIr.AccessWidenerDeclaration(modifier, kind, target, transitive));
        return null;
    }

    private static String targetOf(
            UmIr.AccessTargetKind kind, List<String> parts, String line, int lineNumber, String entry) {
        if (kind == UmIr.AccessTargetKind.CLASS) {
            return parts.size() >= 3 ? parts.get(2) : null;
        }
        if (parts.size() < 5) {
            return null;
        }
        return parts.get(2) + "#" + parts.get(3) + parts.get(4);
    }

    /**
     * 头部判定：真实制品里写的是 {@code accessWidener	v1	intermediary}——大写的 W、制表符分隔、
     * 带 UTF-8 BOM 都出现过，所以按「切词后首词忽略大小写」判，不按字面前缀。
     */
    /**
     * 头部行里的命名空间（{@code accesswidener v1 intermediary} 的第三段）。
     *
     * <p>为什么必须读它：宿主索引按 intermediary 建，一份写成 {@code named} 的 AW 里的目标名在我们的索引里
     * 根本不存在——不看命名空间会把它当成「已经承载」，实际一条都应用不上。
     */
    private static String namespaceOf(String line) {
        String normalized = line.startsWith("﻿") ? line.substring(1) : line;
        List<String> parts = tokens(normalized);
        return parts.size() >= 3 ? parts.get(2).toLowerCase(java.util.Locale.ROOT) : "";
    }

    private static boolean isHeader(String line) {
        String normalized = line.startsWith("﻿") ? line.substring(1) : line;
        List<String> parts = tokens(normalized);
        return parts.size() >= 2 && parts.get(0).equalsIgnoreCase("accesswidener");
    }


    /**
     * 按任意空白切词。不用正则：Java 字符串里的 {@code \s} 是被转义的空格而不是空白类，
     * 写成 {@code split("\s+")} 会变成「只按空格切」，制表符分隔的真实 AW 文件整行读不出来——
     * 这正是上一版把 6 件真实制品的 AW 误判成不可解析的原因。
     */
    private static List<String> tokens(String line) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int index = 0; index < line.length(); index++) {
            char character = line.charAt(index);
            if (Character.isWhitespace(character)) {
                if (current.length() > 0) {
                    parts.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }
            current.append(character);
        }
        if (current.length() > 0) {
            parts.add(current.toString());
        }
        return parts;
    }

    private static UmIr.AccessModifier modifierOf(String text) {
        // transitive-*（AW v2）解析成基础修饰符 + 传递维：修饰符决定「放宽什么」，前缀决定「给谁」。
        // 前缀不折进枚举，是因为 {@code AccessWidenerView} 按 modifier.name() 建键，
        // 折成新枚举值会让查询静默不命中（放宽声明存在、查询查不到）。
        String base = text.startsWith(TRANSITIVE_PREFIX) ? text.substring(TRANSITIVE_PREFIX.length()) : text;
        return switch (base) {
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
