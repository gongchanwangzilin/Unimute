package dev.unimute.depend;

import dev.unimute.depend.DependencyMappingResult.Unmapped;
import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code META-INF/neoforge.mods.toml} 的依赖声明子集 → 与加载器无关的依赖声明。
 *
 * <p>只解析下列形态，别的形态一律记未映射并拒绝（默认拒绝，不用正则猜嵌套结构）：
 *
 * <pre>
 * modLoader="javafml"
 * loaderVersion="[1,)"
 * [[dependencies.examplemod]]
 * modId="neoforge"
 * type="required"          # required / optional / incompatible / discouraged
 * versionRange="[21.1,22)"
 * </pre>
 *
 * <p>type 的映射依据（NeoForge 的四个枚举语义）：
 * <ul>
 *   <li>{@code required} —— 缺了就加载失败 → {@link UmIr.DependencyKind#REQUIRED}</li>
 *   <li>{@code optional} —— 缺了不影响，装了会扩展 → {@link UmIr.DependencyKind#RECOMMENDS}</li>
 *   <li>{@code incompatible} —— 同时存在即失败 → {@link UmIr.DependencyKind#BREAKS}</li>
 *   <li>{@code discouraged} —— 同时存在会退化但通常不崩，属于“软性不推荐共存” → {@link UmIr.DependencyKind#SUGGESTS}</li>
 * </ul>
 *
 * <p>{@code ordering}、{@code side} 等字段携带行为语义（加载顺序、单侧限定），UMIR v1 没有等价表达，
 * 因此记 {@link FailureKind#LOADER_DEFECT} 并拒绝，而不是丢弃。块结构本身违反平台格式
 * （缺 modId 或 type、type 取值非法、版本范围不是字符串、行内缺 {@code =}、非法转义）记
 * {@link FailureKind#MOD_DEFECT}。非依赖块（{@code [[mixins]]}、{@code [[accessTransformers]]} 等）
 * 同样拒绝：本子集没有它们的语义，忽略等于静默丢弃声明。
 *
 * <p>顶层标量键（{@code modLoader}、{@code loaderVersion}、{@code license} 这类）不是依赖声明，
 * 既不属于映射目标也不属于未映射声明；唯一例外是顶层 {@code dependencies}（内联/点号形式），它确实声明依赖，
 * 因此按未映射拒绝。
 *
 * <p>读取取值不做“要么值要么空”：{@link Literal} 与 {@link Header} 都把失败原因带出来，拒绝记录因此能写清
 * 哪一个字符、第几个位置出了问题，而不是笼统的“无法解码”。
 */
public final class NeoForgeModsToml {

    public static final String PATH = "META-INF/neoforge.mods.toml";
    public static final String COMPONENT = "neoforge-dependency-mapper";
    public static final String PLATFORM_SPEC = "neoforge.mods.toml ([[dependencies.<modid>]] 子集)";
    public static final String SOURCE_LOADER = "NEOFORGE";

    private static final String HEADER_PREFIX = "dependencies.";

    private static final Map<String, UmIr.DependencyKind> TYPES = Map.of(
            "required", UmIr.DependencyKind.REQUIRED,
            "optional", UmIr.DependencyKind.RECOMMENDS,
            "incompatible", UmIr.DependencyKind.BREAKS,
            "discouraged", UmIr.DependencyKind.SUGGESTS);

    private static final Set<String> MAPPED_KEYS = Set.of("modId", "type", "versionRange");

    private static final Map<String, String> UNMAPPED_FIELD_SEMANTICS = Map.of(
            "ordering",
            "它决定依赖的加载顺序（NONE/BEFORE/AFTER/BY_DEPENDENCY_ORDERING），UMIR v1 没有顺序插槽",
            "side",
            "它把依赖限定到客户端或服务端单侧（BOTH/CLIENT/SERVER），UMIR v1 的 dependency 没有 side 字段");

    private static final String GENERIC_FIELD_SEMANTICS = "v1 没有该字段的映射，其行为语义会随搬运丢失";

    /** TOML 标量的读取结果：要么是字符串值，要么是一条含非法字符与位置的具体问题。 */
    private sealed interface Literal {

        record Text(String value) implements Literal {}

        record Invalid(String problem) implements Literal {}
    }

    /** {@code [[...]]} 表头的读取结果：要么是依赖块，要么是一条带归因的具体问题。 */
    private sealed interface Header {

        record Dependencies(String modId) implements Header {}

        record Unsupported(String name, String problem, FailureKind kind) implements Header {}
    }

    /** 一行 TOML 赋值的读取结果：要么是裸键与字符串值，要么是一条含位置的具体问题。 */
    public sealed interface Assignment {

        record Values(String key, String value) implements Assignment {}

        record Invalid(String problem) implements Assignment {}
    }

    /**
     * 读取一行 TOML 赋值（{@code 键 = "字符串"}），供本类之外的区块消费者复用同一套字面量规则。
     *
     * <p>{@link #parse(String)} 只解析 {@code [[dependencies.<modid>]]}；{@code [[mods]]}、{@code [[mixins]]}
     * 与顶层标量由转换器负责，但它们必须与依赖解析对同一个取值得到同一个结论——两边各写一份转义规则迟早分叉，
     * 因此这里把「去注释 + 找 '=' + 读字符串字面量」暴露成唯一入口。
     *
     * <p>不认识的写法（缺 '='、非字符串取值、多行字符串、内联结构）一律返回 {@link Assignment.Invalid}，
     * 由调用方决定定责；本方法不返回默认值。
     */
    public static Assignment readAssignment(String rawLine) {
        String line = stripComment(rawLine).strip();
        if (line.isEmpty()) {
            return new Assignment.Invalid("该行去掉注释后为空，不是键值对");
        }
        int separator = line.indexOf('=');
        if (separator < 0) {
            return new Assignment.Invalid("行内缺少 '='，无法解析为键值对：" + line);
        }
        String key = line.substring(0, separator).strip();
        if (key.isEmpty()) {
            return new Assignment.Invalid("'=' 左侧缺少键名：" + line);
        }
        if (key.indexOf('"') >= 0 || key.indexOf('\'') >= 0 || key.indexOf('[') >= 0 || key.indexOf(']') >= 0) {
            return new Assignment.Invalid("键名 " + key + " 含引号或方括号，引号键/内联表不在 v1 子集内，不做形式推断");
        }
        String value = line.substring(separator + 1).strip();
        return switch (literalString(value)) {
            case Literal.Text text -> new Assignment.Values(key, text.value());
            case Literal.Invalid invalid ->
                new Assignment.Invalid("取值 " + value + " 无法作为 TOML 字符串字面量读取：" + invalid.problem());
        };
    }

    /** 解析一整份 {@code neoforge.mods.toml} 文本。 */
    public DependencyMappingResult parse(String toml) {
        if (toml == null) {
            throw new IllegalArgumentException("neoforge.mods.toml 文本不得为空");
        }
        List<DependencyDeclaration> mapped = new ArrayList<>();
        List<Unmapped> unmapped = new ArrayList<>();
        List<String> lines = toml.lines().toList();
        Block block = null;
        int nextIndex = 0;
        for (int index = 0; index < lines.size(); index++) {
            int lineNumber = index + 1;
            String line = stripComment(lines.get(index)).strip();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[[")) {
                if (block != null) {
                    flush(block, mapped, unmapped);
                    block = null;
                }
                nextIndex++;
                block = openBlock(line, lineNumber, nextIndex, unmapped);
            } else if (line.startsWith("[")) {
                if (block != null) {
                    flush(block, mapped, unmapped);
                    block = null;
                }
                unmapped.add(new Unmapped(
                        line,
                        PATH + "#line " + lineNumber,
                        "单表形式 " + line + " 不在 v1 子集内（NeoForge 依赖用 [[dependencies.<modid>]] 数组表），"
                                + "不猜测其语义，按默认拒绝处理",
                        FailureKind.LOADER_DEFECT));
            } else {
                assignBlockLine(block, line, lineNumber, unmapped);
            }
        }
        if (block != null) {
            flush(block, mapped, unmapped);
        }
        return new DependencyMappingResult(COMPONENT, PLATFORM_SPEC, mapped, unmapped);
    }

    /** 打开一个 {@code [[...]]} 表；非依赖表把问题记进拒绝汇，并让后续键值行脱离依赖域。 */
    private Block openBlock(String line, int lineNumber, int index, List<Unmapped> unmapped) {
        return switch (readHeader(line)) {
            case Header.Dependencies dependencies -> new Block(dependencies.modId(), index, lineNumber);
            case Header.Unsupported unsupported -> {
                unmapped.add(new Unmapped(
                        unsupported.name(),
                        PATH + "#line " + lineNumber,
                        unsupported.problem(),
                        unsupported.kind()));
                yield null;
            }
        };
    }

    private static Header readHeader(String line) {
        if (!line.endsWith("]]")) {
            return new Header.Unsupported(
                    line,
                    "表头 " + line + " 不完整（应为 [[名称]]），无法确定后续键值属于哪张表",
                    FailureKind.MOD_DEFECT);
        }
        String name = line.substring(2, line.length() - 2).strip();
        if (name.isEmpty() || name.startsWith("[") || name.indexOf(']') >= 0) {
            return new Header.Unsupported(
                    line,
                    "表头 " + line + " 不完整（名称缺失或含多余的 \"]\"），无法确定后续键值属于哪张表",
                    FailureKind.MOD_DEFECT);
        }
        if (!name.startsWith(HEADER_PREFIX)) {
            return new Header.Unsupported(
                    name,
                    "v1 只解析 [[dependencies.<modid>]] 块，[[" + name + "]] 的语义没有被映射；"
                            + "忽略它等于静默丢弃声明，因此按默认拒绝处理",
                    FailureKind.LOADER_DEFECT);
        }
        String modId = name.substring(HEADER_PREFIX.length()).strip();
        if (modId.isEmpty() || modId.indexOf('.') >= 0 || modId.indexOf('"') >= 0 || modId.indexOf('\'') >= 0) {
            return new Header.Unsupported(
                    name,
                    "表名 " + name + " 不是 v1 子集内的 [[dependencies.<modid>]] 形式（单级、无引号），不做形式推断",
                    FailureKind.LOADER_DEFECT);
        }
        return new Header.Dependencies(modId);
    }

    private void assignBlockLine(Block block, String line, int lineNumber, List<Unmapped> unmapped) {
        if (block != null) {
            block.lastContentLine = lineNumber;
        }
        int separator = line.indexOf('=');
        if (separator < 0) {
            unmapped.add(new Unmapped(
                    line,
                    PATH + "#line " + lineNumber,
                    "行内缺少 '='，无法解析为键值对：" + line + "，块结构违反平台格式",
                    FailureKind.MOD_DEFECT));
            return;
        }
        String key = line.substring(0, separator).strip();
        String value = line.substring(separator + 1).strip();
        if (block != null) {
            assign(block, key, value, lineNumber, unmapped);
        } else if ("dependencies".equals(key) || key.startsWith("dependencies.")) {
            unmapped.add(new Unmapped(
                    key,
                    PATH + "#line " + lineNumber,
                    "依赖以顶层 " + key + " = ... 的内联/点号形式出现，v1 只解析 [[dependencies.<modid>]] 数组表块，不做形式转换",
                    FailureKind.LOADER_DEFECT));
        }
    }

    private void assign(Block block, String key, String value, int lineNumber, List<Unmapped> unmapped) {
        String declaration = "[[" + HEADER_PREFIX + block.header + "]]." + key;
        String pointer = PATH + "#line " + lineNumber;
        if (!block.seen.add(key)) {
            unmapped.add(new Unmapped(
                    declaration,
                    pointer,
                    "同一块内重复声明字段 " + key + "，TOML 不允许同表重复键，无法确定生效取值",
                    FailureKind.MOD_DEFECT));
            return;
        }
        if ("mandatory".equals(key)) {
            assignMandatory(declaration, value, pointer, unmapped);
            return;
        }
        switch (literalString(value)) {
            case Literal.Invalid invalid -> {
                String problem = "字段 " + key + " 的取值 " + value + " 无法作为 TOML 字符串字面量读取：" + invalid.problem();
                unmapped.add(new Unmapped(declaration, pointer, problem, FailureKind.MOD_DEFECT));
                block.fieldDefects.add(problem);
            }
            case Literal.Text text -> assignLiteral(block, declaration, pointer, key, text.value(), unmapped);
        }
    }

    private void assignLiteral(
            Block block,
            String declaration,
            String pointer,
            String key,
            String value,
            List<Unmapped> unmapped) {
        if (MAPPED_KEYS.contains(key)) {
            switch (key) {
                case "modId" -> block.modId = value;
                case "type" -> block.type = value;
                case "versionRange" -> block.versionRange = value;
                default -> throw new IllegalStateException("未覆盖的依赖字段: " + key);
            }
            return;
        }
        unmapped.add(new Unmapped(
                declaration,
                pointer,
                "字段 " + key + "=\"" + value + "\" 携带行为语义："
                        + UNMAPPED_FIELD_SEMANTICS.getOrDefault(key, GENERIC_FIELD_SEMANTICS)
                        + "；v1 无等价表达，搬运即丢失语义",
                FailureKind.LOADER_DEFECT));
    }

    private void assignMandatory(String declaration, String value, String pointer, List<Unmapped> unmapped) {
        if (!"true".equals(value) && !"false".equals(value)) {
            unmapped.add(new Unmapped(
                    declaration,
                    pointer,
                    "字段 mandatory 的取值 " + value + " 不是布尔字面量，块结构违反平台格式",
                    FailureKind.MOD_DEFECT));
            return;
        }
        unmapped.add(new Unmapped(
                declaration,
                pointer,
                "Forge 布尔形式 mandatory=" + value + " 与 NeoForge type 枚举语义不同（false 没有任何 UMIR 对应），v1 不做推断",
                FailureKind.LOADER_DEFECT));
    }

    private void flush(Block block, List<DependencyDeclaration> mapped, List<Unmapped> unmapped) {
        String declaration = "[[" + HEADER_PREFIX + block.header + "]] #" + block.index;
        String pointer = PATH + "#lines " + block.startLine + "-" + block.lastContentLine;
        List<String> defects = new ArrayList<>(block.fieldDefects);
        if (block.modId == null || block.modId.isBlank()) {
            defects.add("块内缺少 modId（NeoForge 要求每个 [[dependencies.<modid>]] 块声明 modId），无法确定被依赖方");
        }
        UmIr.DependencyKind kind = block.type == null ? null : TYPES.get(block.type);
        if (block.type == null) {
            defects.add("块内缺少 type（NeoForge 要求 required/optional/incompatible/discouraged 之一）");
        } else if (kind == null) {
            defects.add("type=\"" + block.type + "\" 不在 NeoForge 允许的 required/optional/incompatible/discouraged 之内");
        }
        if (defects.isEmpty()) {
            mapped.add(new DependencyDeclaration(
                    block.modId,
                    kind,
                    block.versionRange,
                    new UmIr.Origin(
                            SOURCE_LOADER, PATH, "#[[dependencies." + block.header + "]] line " + block.startLine)));
        } else {
            unmapped.add(new Unmapped(declaration, pointer, String.join("；", defects), FailureKind.MOD_DEFECT));
        }
    }

    /** 解析 TOML 字符串字面量；问题描述包含非法字符与它在字面量内的位置。 */
    private static Literal literalString(String raw) {
        if (raw.length() < 2) {
            return new Literal.Invalid("取值 " + raw + " 太短，连引号都不成对");
        }
        char quote = raw.charAt(0);
        if (quote != '"' && quote != '\'') {
            return new Literal.Invalid("取值 " + raw + " 未以 \" 或 ' 开头，不是 TOML 字符串字面量");
        }
        int close = closingQuote(raw, quote);
        if (close < 0) {
            return new Literal.Invalid("字符串字面量 " + raw + " 缺少收尾引号 " + quote);
        }
        if (!raw.substring(close + 1).strip().isEmpty()) {
            return new Literal.Invalid(
                    "字符串字面量 " + raw + " 的收尾引号之后还有内容 " + raw.substring(close + 1).strip()
                            + "（多行字符串或内联结构不在 v1 子集内）");
        }
        String body = raw.substring(1, close);
        if (quote == '\'') {
            return new Literal.Text(body);
        }
        return decodeEscapes(body);
    }

    private static int closingQuote(String raw, char quote) {
        int position = 1;
        while (position < raw.length()) {
            char current = raw.charAt(position);
            if (current == '\\' && quote == '"') {
                position += 2;
                continue;
            }
            if (current == quote) {
                return position;
            }
            position++;
        }
        return -1;
    }

    private static Literal decodeEscapes(String body) {
        StringBuilder decoded = new StringBuilder(body.length());
        int position = 0;
        while (position < body.length()) {
            char current = body.charAt(position);
            if (current != '\\') {
                decoded.append(current);
                position++;
                continue;
            }
            if (position + 1 >= body.length()) {
                return new Literal.Invalid(
                        "字符串字面量第 " + (position + 1) + " 个字符处出现孤立的反斜杠（后面没有被转义的字符）");
            }
            char escaped = body.charAt(position + 1);
            char replacement;
            switch (escaped) {
                case '"' -> replacement = '"';
                case '\\' -> replacement = '\\';
                case 'n' -> replacement = '\n';
                case 't' -> replacement = '\t';
                case 'r' -> replacement = '\r';
                default -> {
                    return new Literal.Invalid("字符串字面量第 " + (position + 1) + " 个字符处出现 TOML 不支持的转义 \\"
                            + escaped + "（v1 只支持 \\\" \\\\ \\n \\t \\r，无法无损解码）");
                }
            }
            decoded.append(replacement);
            position += 2;
        }
        return new Literal.Text(decoded.toString());
    }

    /** 去掉行尾注释，但保留引号内的 {@code #}。 */
    private static String stripComment(String line) {
        char quote = 0;
        for (int position = 0; position < line.length(); position++) {
            char current = line.charAt(position);
            if (quote != 0) {
                if (current == '\\' && quote == '"') {
                    position++;
                } else if (current == quote) {
                    quote = 0;
                }
                continue;
            }
            if (current == '"' || current == '\'') {
                quote = current;
            } else if (current == '#') {
                return line.substring(0, position);
            }
        }
        return line;
    }

    /** 一个 {@code [[dependencies.<modid>]]} 块的累积状态。 */
    private static final class Block {

        private final String header;
        private final int index;
        private final int startLine;
        private final Set<String> seen = new HashSet<>();
        private final List<String> fieldDefects = new ArrayList<>();
        private int lastContentLine;
        private String modId;
        private String type;
        private String versionRange;

        Block(String header, int index, int startLine) {
            this.header = header;
            this.index = index;
            this.startLine = startLine;
            this.lastContentLine = startLine;
        }
    }
}
