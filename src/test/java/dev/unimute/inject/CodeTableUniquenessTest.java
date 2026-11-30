package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 同一个码不许在两张表里各定义一次：两份字面量改名一次就静默分叉，报表按码聚合时看不出来。
 *
 * <p>今天的实例：`dev.unimute.failure.LedgerCodes` 与 `dev.unimute.inject.LedgerCodes` 曾经各定义 12 个同名码，
 * 人类可读标签只写在其中一份里——改一处名字，另一处就成了「未登记码」，而那个码对应的真实放弃会从摘要里消失。
 *
 * <p>这条守卫扫 `src/main/java` 里所有 {@code public static final String X = "ALLCAPS";}，
 * **同名串在两个及以上文件里各定义一次即判失败**。
 *
 * <p>下方 {@link #KNOWN_DUPLICATES} 是已登记的存量（不属本层，逐条标了归属），只允许它里面的配对存在：
 * 存量清掉之后这里必须同步删掉，新增任何一对都会被打红。
 */
class CodeTableUniquenessTest {

    private static final Pattern DEFINITION =
            Pattern.compile("public static final String ([A-Z][A-Z0-9_]*) = \"([A-Z][A-Z0-9_]{4,})\";");

    /**
     * 已登记的存量重复：**每条都归别的层**，本层不修；清掉之后从这里删除。
     *
     * <p>键是码串，值是允许它出现的文件名集合（同一组内的文件都在允许范围里）。
     */
    private static final Map<String, Set<String>> KNOWN_DUPLICATES = Map.ofEntries(
            Map.entry("CLASSIFY_CHOICE", Set.of("EventCodes.java", "LoaderClaims.java")),
            Map.entry("CLASSIFY_TIE", Set.of("EventCodes.java", "LoaderClaims.java")),
            Map.entry("CLASSIFY_UNKNOWN", Set.of("EventCodes.java", "LoaderClaims.java")),
            Map.entry("LAUNCHER_CONTRADICTS_ARTIFACT", Set.of("EventCodes.java", "LoaderClaims.java")),
            Map.entry("DEPENDENCY_CYCLE", Set.of("DependencyGraph.java", "Refusals.java")),
            Map.entry("PROVIDES_IMPERSONATES", Set.of("DependencyGraph.java", "Refusals.java")),
            Map.entry("UNMAPPED_DECLARATIONS", Set.of("DependencyMappingResult.java", "Refusals.java")),
            Map.entry("ENTRYPOINT_DESCRIPTOR_MALFORMED",
                    Set.of("EntrypointArgumentPreflight.java", "HostFailure.java")),
            Map.entry("FABRIC", Set.of("FabricConverter.java", "FabricDependencyMapper.java")),
            Map.entry("INJECT_PLAN_UNRESOLVED_AT_ARBITRATION",
                    Set.of("LedgerCodes.java", "UnresolvedDescriptorException.java")));

    @Test
    void aCodeIsDefinedInExactlyOnePlace() throws IOException {
        Path root = Path.of("src", "main", "java");
        assertTrue(Files.isDirectory(root),
                "找不到 " + root.toAbsolutePath() + "：守卫扫的是源码树，扫不到就是没跑，不许当成通过");

        Map<String, Set<String>> byValue = new TreeMap<>();
        List<Path> sources = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(path -> path.toString().endsWith(".java")).forEach(sources::add);
        }
        assertTrue(sources.size() > 100, "扫到的源文件只有 " + sources.size() + " 个，路径大概不对");

        for (Path source : sources) {
            Matcher matcher = DEFINITION.matcher(Files.readString(source, StandardCharsets.UTF_8));
            while (matcher.find()) {
                byValue.computeIfAbsent(matcher.group(2), unused -> new TreeSet<>())
                        .add(source.getFileName().toString());
            }
        }

        Map<String, Set<String>> offenders = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> entry : byValue.entrySet()) {
            if (entry.getValue().size() < 2) {
                continue;
            }
            Set<String> known = KNOWN_DUPLICATES.get(entry.getKey());
            if (known != null && known.containsAll(entry.getValue())) {
                continue;
            }
            offenders.put(entry.getKey(), entry.getValue());
        }

        assertTrue(offenders.isEmpty(),
                "同一个码在多个文件里各定义一次，改名时会静默分叉（报表里那个码会变成未登记码）：" + offenders);
    }
}
