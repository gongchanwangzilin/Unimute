package dev.unimute.decision;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 决策记录里的引用解析器：记录中写出的“已通过部分”“交接文件”必须落在仓库里真实存在的对象上，
 * 否则清单只是文字。两种证据引用形态各有唯一的核对方式：
 *
 * <ul>
 *   <li>{@code 全限定类名#方法名}（也接受同目录内唯一的简单类名）——反射加载该类并找到同名方法；
 *       类不在当前 classpath 上即视为无法核对，按默认拒绝处理，不猜；
 *   <li>仓库相对路径——在仓库根下必须真实存在（可带 {@code :行号} 后缀，行号本身不核对）。
 * </ul>
 *
 * <p>解析结果只有两种：解析成功（带依据）或解析失败（带原因）。没有“解析不了就跳过”的第三种出路。
 */
final class RecordReferenceResolver {

    private static final List<String> SOURCE_ROOTS = List.of("src/main/java", "src/test/java");
    private static final Pattern METHOD_NAME = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");
    private static final Pattern LINE_SUFFIX = Pattern.compile(":\\d+$");
    private static final Pattern ABSOLUTE_WINDOWS = Pattern.compile("^[A-Za-z]:[\\\\/].*");
    private static final Pattern FILE_NAME = Pattern.compile(".*\\.[A-Za-z0-9]{1,8}$");

    private RecordReferenceResolver() {}

    /** 类不在源码范围内时的 detail 前缀：调用方据此把外部/JDK 引用跳过，而不是判失败。 */
    static final String UNKNOWN_CLASS_PREFIX = "UNKNOWN_CLASS:";

    /** 解析结果：resolved 为真时 detail 说明依据，为假时 detail 说明失败原因。 */
    record Resolution(boolean resolved, String detail) {}

    /**
     * 解析 {@code passedInventory[].evidenceRef}。含 {@code #} 的按测试方法引用核对，其余按仓库内路径核对。
     */
    static Resolution resolveEvidence(Path repositoryRoot, String reference) {
        String trimmed = reference.trim();
        if (trimmed.isEmpty()) {
            return new Resolution(false, "引用为空");
        }
        if (trimmed.contains("#")) {
            return resolveMethodReference(repositoryRoot, trimmed);
        }
        String candidate = firstToken(trimmed);
        if (candidate.isEmpty()) {
            return new Resolution(false, "引用为空");
        }
        return resolveRepositoryPath(repositoryRoot, candidate, true);
    }

    /** 解析 {@code carryOver.files}：必须是仓库根下的真实文件，不做行号剥离，也不接受绝对路径。 */
    static Resolution resolveCarryOverFile(Path repositoryRoot, String reference) {
        String trimmed = reference.trim();
        if (trimmed.isEmpty()) {
            return new Resolution(false, "引用为空");
        }
        return resolveRepositoryPath(repositoryRoot, trimmed, false);
    }

    /**
     * 解析 {@code 路径#方法}：文件必须存在，且文件文本里出现 {@code 方法(}。
     * 记录里用「文件#方法」定位比裸类名更精确，也必须同样可核对。
     */
    static Resolution resolveFileMember(Path repositoryRoot, String pathText, String method) {
        String raw = pathText.strip();
        if (!raw.contains("/")) {
            // 只写了文件名（NeoForgeModsToml.java#decodeEscapes）：在源码根下按文件名唯一定位。
            List<Path> matches = new ArrayList<>();
            for (String root : SOURCE_ROOTS) {
                Path sourceRoot = repositoryRoot.resolve(root);
                if (!Files.isDirectory(sourceRoot)) {
                    continue;
                }
                for (Path file : javaSources(sourceRoot)) {
                    if (file.getFileName().toString().equals(raw)) {
                        matches.add(file);
                    }
                }
            }
            if (matches.isEmpty()) {
                return new Resolution(false, "仓库源码中找不到文件 " + raw);
            }
            if (matches.size() > 1) {
                return new Resolution(false, "文件名 " + raw + " 不唯一，请写完整相对路径");
            }
            Path file = matches.get(0);
            if (!mentionsMethodInSource(file, method.strip())) {
                return new Resolution(false, relativeName(repositoryRoot, file) + " 中没有方法 " + method.strip());
            }
            return new Resolution(true, "文件内方法存在: " + relativeName(repositoryRoot, file) + "#" + method.strip());
        }
        Resolution file = resolveRepositoryPath(repositoryRoot, pathText.strip(), true);
        if (!file.resolved()) {
            return file;
        }
        if (!METHOD_NAME.matcher(method.strip()).matches()) {
            return new Resolution(false, "方法名不是合法标识符: \"" + method + "\"");
        }
        Path file2 = repositoryRoot.resolve(pathText.strip()).normalize();
        if (!mentionsMethodInSource(file2, method.strip())) {
            return new Resolution(false, relativeName(repositoryRoot, file2) + " 中没有方法 " + method.strip());
        }
        return new Resolution(true, "文件内方法存在: " + pathText.strip() + "#" + method.strip());
    }

    /**
     * 解析记录文本里出现的 {@code 类#方法}：类必须在源码范围内且该方法真实存在。
     *
     * <p>类不在源码范围内时不判失败，而是返回带 {@link #UNKNOWN_CLASS_PREFIX} 的结果，由调用方跳过——
     * 记录里引用 JDK 或第三方类型是合法的，我们不能因此误报。类在源码范围内却找不到方法，才是伪造锚点。
     */
    static Resolution resolveSymbol(Path repositoryRoot, String reference) {
        int hash = reference.lastIndexOf('#');
        if (hash <= 0) {
            return new Resolution(false, "引用不是 类#方法 形态: \"" + reference + "\"");
        }
        String classPart = reference.substring(0, hash).trim();
        if (classSources(repositoryRoot, classPart).isEmpty()) {
            return new Resolution(false, UNKNOWN_CLASS_PREFIX + " 源码范围内没有类 " + classPart + "（按外部引用跳过）");
        }
        return resolveMethodReference(repositoryRoot, reference);
    }

    private static Resolution resolveMethodReference(Path repositoryRoot, String reference) {
        int hash = reference.lastIndexOf('#');
        String classPart = reference.substring(0, hash).trim();
        String methodPart = reference.substring(hash + 1).trim();
        String method = methodPart.endsWith("()") ? methodPart.substring(0, methodPart.length() - 2) : methodPart;
        if (classPart.isEmpty()) {
            return new Resolution(false, "缺少 # 前面的类名");
        }
        if (!METHOD_NAME.matcher(method).matches()) {
            return new Resolution(false, "方法名不是合法标识符: \"" + methodPart + "\"");
        }
        if (classPart.contains(" ") || classPart.contains("/") || classPart.contains(".java")) {
            return new Resolution(false, "类引用不是类名: \"" + classPart + "\"");
        }
        List<Path> candidates = classSources(repositoryRoot, classPart);
        if (candidates.isEmpty()) {
            return new Resolution(false, "在 src/main/java 与 src/test/java 中找不到类 " + classPart);
        }
        if (candidates.size() > 1) {
            List<String> names = new ArrayList<>();
            for (Path candidate : candidates) {
                names.add(relativeName(repositoryRoot, candidate));
            }
            return new Resolution(false, "简单类名 " + classPart + " 不唯一，请写全限定类名，命中: " + names);
        }
        Path source = candidates.get(0);
        String qualifiedName = qualifiedName(repositoryRoot, source);
        Class<?> type;
        try {
            type = Class.forName(qualifiedName, false, RecordReferenceResolver.class.getClassLoader());
        } catch (ClassNotFoundException notOnClasspath) {
            return refuseUnverifiableClass(qualifiedName, relativeName(repositoryRoot, source), notOnClasspath);
        }
        if (!declaresMethod(type, method) && !mentionsMethodInSource(source, method)) {
            return new Resolution(false, qualifiedName + " 中不存在方法 " + method + "（反射与源码文本均未命中）");
        }
        return new Resolution(true, "解析到 " + qualifiedName + "#" + method);
    }

    /**
     * 类不在当前 classpath 上时无法反射核对方法是否存在。这不是“跳过”，而是拒绝接受该引用：
     * 结果按未解析返回，由调用方汇入问题列表。
     */
    private static Resolution refuseUnverifiableClass(
            String qualifiedName, String sourceFile, ClassNotFoundException failure) {
        return new Resolution(
                false,
                "类 " + qualifiedName + "（源码 " + sourceFile + "）不在当前 classpath 上，无法反射核对方法: "
                        + failure.getMessage());
    }

    /**
     * 反射之外的第二重核对：私有方法、内部类方法、测试方法都可能不在反射可见范围里，
     * 但源码里出现 {@code name(} 就证明它真实存在。反射找不到且源码里也没有，才判失败。
     */
    private static boolean mentionsMethodInSource(Path source, String method) {
        try {
            String text = Files.readString(source);
            return Pattern.compile("\\b" + Pattern.quote(method) + "\\s*\\(").matcher(text).find();
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取源码以核对方法引用: " + source, e);
        }
    }

    private static boolean declaresMethod(Class<?> type, String method) {
        for (Method declared : type.getDeclaredMethods()) {
            if (declared.getName().equals(method)) {
                return true;
            }
        }
        for (Method declared : type.getMethods()) {
            if (declared.getName().equals(method)) {
                return true;
            }
        }
        return false;
    }

    private static List<Path> classSources(Path repositoryRoot, String classPart) {
        boolean qualified = classPart.contains(".");
        String fileName = (qualified ? classPart.substring(classPart.lastIndexOf('.') + 1) : classPart) + ".java";
        String expectedRelative = qualified ? classPart.replace('.', '/') + ".java" : "";
        List<Path> matches = new ArrayList<>();
        for (String root : SOURCE_ROOTS) {
            Path sourceRoot = repositoryRoot.resolve(root);
            if (!Files.isDirectory(sourceRoot)) {
                continue;
            }
            List<Path> files = javaSources(sourceRoot);
            for (Path file : files) {
                if (!file.getFileName().toString().equals(fileName)) {
                    continue;
                }
                String relative = sourceRoot.relativize(file).toString().replace('\\', '/');
                if (!qualified || relative.equals(expectedRelative)) {
                    matches.add(file);
                }
            }
        }
        return matches;
    }

    private static List<Path> javaSources(Path root) {
        try (Stream<Path> stream = Files.walk(root)) {
            return stream.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("无法遍历源码目录以解析记录引用: " + root, e);
        }
    }

    private static String qualifiedName(Path repositoryRoot, Path sourceFile) {
        for (String root : SOURCE_ROOTS) {
            Path sourceRoot = repositoryRoot.resolve(root);
            if (sourceFile.startsWith(sourceRoot)) {
                String relative = sourceRoot.relativize(sourceFile).toString().replace('\\', '/');
                return relative.substring(0, relative.length() - ".java".length()).replace('/', '.');
            }
        }
        return sourceFile.getFileName().toString().replace(".java", "");
    }

    private static Resolution resolveRepositoryPath(Path repositoryRoot, String reference, boolean allowLineSuffix) {
        String raw = reference;
        if (allowLineSuffix) {
            Matcher suffix = LINE_SUFFIX.matcher(raw);
            if (suffix.find()) {
                raw = raw.substring(0, suffix.start());
            }
        }
        if (raw.isEmpty()) {
            return new Resolution(false, "路径引用为空");
        }
        if (raw.startsWith("/") || raw.startsWith("\\") || ABSOLUTE_WINDOWS.matcher(raw).matches()) {
            return new Resolution(false, "引用是绝对路径，记录只能引用相对仓库根的路径: \"" + reference + "\"");
        }
        if (!raw.contains("/") && !FILE_NAME.matcher(raw).matches()) {
            return new Resolution(false, "既不是 类#方法 引用，也不是仓库内路径: \"" + reference + "\"");
        }
        Path root = repositoryRoot.toAbsolutePath().normalize();
        Path resolved = root.resolve(raw).normalize();
        if (!resolved.startsWith(root)) {
            return new Resolution(false, "引用越出仓库根: \"" + reference + "\"");
        }
        boolean exists = allowLineSuffix ? Files.exists(resolved) : Files.isRegularFile(resolved);
        if (!exists) {
            return new Resolution(
                    false,
                    (allowLineSuffix ? "仓库中不存在该路径: " : "仓库中不存在该文件: ") + relativeName(root, resolved));
        }
        return new Resolution(true, "仓库内路径存在: " + relativeName(root, resolved));
    }

    private static String relativeName(Path repositoryRoot, Path path) {
        Path root = repositoryRoot.toAbsolutePath().normalize();
        Path absolute = path.toAbsolutePath().normalize();
        if (!absolute.startsWith(root)) {
            return absolute.toString();
        }
        return root.relativize(absolute).toString().replace('\\', '/');
    }

    private static String firstToken(String reference) {
        int split = 0;
        while (split < reference.length() && !Character.isWhitespace(reference.charAt(split))) {
            split++;
        }
        return reference.substring(0, split);
    }
}
