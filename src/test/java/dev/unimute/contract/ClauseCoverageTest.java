package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.check.RuleId;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * CLS-013 的执行证据：每一条契约条款的 enforcedBy 都必须解析到真实存在的
 * 测试方法 / 静态检查规则 / schema 指针。条款一旦脱离执行器，这里立刻失败。
 */
class ClauseCoverageTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();

    @Test
    void everyClauseResolvesToExistingEnforcer() throws Exception {
        ClauseRegistry registry = ClauseRegistry.forRepository(REPOSITORY_ROOT);
        List<String> problems = new ArrayList<>();

        for (Clause clause : registry.clauses()) {
            assertTrue(clause.id().matches("CLS-[0-9]{3}"), "条款编号格式必须为 CLS-NNN: " + clause.id());
            for (Clause.Enforcer enforcer : clause.enforcedBy()) {
                String problem = resolve(enforcer);
                if (problem != null) {
                    problems.add(clause.id() + " -> " + enforcer.kind() + ":" + enforcer.ref() + " " + problem);
                }
            }
        }

        assertEquals(List.of(), problems, "存在无法解析的执行器引用，条款退化为纯自然语言");
    }

    @Test
    void clauseIdsAreUniqueAndCoverAllRules() throws IOException {
        ClauseRegistry registry = ClauseRegistry.forRepository(REPOSITORY_ROOT);
        Set<String> ids = new HashSet<>();
        for (Clause clause : registry.clauses()) {
            assertTrue(ids.add(clause.id()), "条款编号重复: " + clause.id());
            assertNotNull(clause.title());
            assertTrue(clause.title().length() >= 4, "条款标题过短: " + clause.id());
        }
        assertEquals(RuleId.values().length,
                countRuleEnforcers(registry),
                "每条静态检查规则应恰好挂接一次条款，避免规则游离于契约之外");
    }

    @Test
    void registryIsLoadableFromDisk() throws IOException {
        JsonNode json = new ObjectMapper().readTree(Files.readString(REPOSITORY_ROOT.resolve("contracts/clauses.json")));
        assertTrue(json.get("clauses").size() >= 10, "第一轮至少应有 10 条可执行条款");
        for (JsonNode clause : json.get("clauses")) {
            assertTrue(clause.has("enforcedBy"), "条款缺少 enforcedBy: " + clause.get("id"));
            assertTrue(clause.get("enforcedBy").size() >= 1);
        }
    }

    private static int countRuleEnforcers(ClauseRegistry registry) {
        int count = 0;
        for (Clause clause : registry.clauses()) {
            for (Clause.Enforcer enforcer : clause.enforcedBy()) {
                if ("RULE".equals(enforcer.kind())) {
                    count++;
                }
            }
        }
        return count;
    }

    /** @return 问题描述；null 表示解析成功。 */
    private static String resolve(Clause.Enforcer enforcer) throws Exception {
        switch (enforcer.kind()) {
            case "TEST":
                return resolveTest(enforcer.ref());
            case "RULE":
                return resolveRule(enforcer.ref());
            case "SCHEMA":
                return resolveSchema(enforcer.ref());
            default:
                return "未知的执行器类型（只允许 TEST/RULE/SCHEMA）";
        }
    }

    private static String resolveTest(String reference) throws Exception {
        int separator = reference.indexOf('#');
        if (separator < 0) {
            return "TEST 引用必须形如 全限定类名#方法名";
        }
        String className = reference.substring(0, separator);
        String methodName = reference.substring(separator + 1);
        Class<?> testClass;
        try {
            testClass = Class.forName(className);
        } catch (ClassNotFoundException e) {
            return "测试类不存在: " + className;
        }
        for (Method method : testClass.getDeclaredMethods()) {
            if (method.getName().equals(methodName)) {
                boolean annotated = false;
                for (java.lang.annotation.Annotation annotation : method.getAnnotations()) {
                    if (annotation.annotationType().getName().equals("org.junit.jupiter.api.Test")
                            || annotation.annotationType().getName().equals("org.junit.jupiter.api.ParameterizedTest")) {
                        annotated = true;
                        break;
                    }
                }
                if (!annotated) {
                    fail(reference + " 存在但未标注为测试方法");
                }
                return null;
            }
        }
        return "测试方法不存在: " + reference + nearestTestMethodHint(testClass, methodName);
    }

    /**
     * 方法名对不上时，把「最接近的现存测试方法」一起打出来。
     *
     * <p>条款引用是精确到方法名的字符串，改名会让条款静默退化成自然语言，而报错只显示「方法不存在」——
     * 下一个看日志的人得自己去猜是名字写错了还是条款写错了。实测踩过：补执行器时给用例加了个前缀词，
     * 条款引用就落空了，症状看起来却像合并事故。这里给出编辑距离最近的同名族方法，一眼能看出是改名。
     */
    private static String nearestTestMethodHint(Class<?> testClass, String methodName) {
        String nearest = "";
        int best = Integer.MAX_VALUE;
        for (Method method : testClass.getDeclaredMethods()) {
            if (!isTestMethod(method)) {
                continue;
            }
            int distance = editDistance(method.getName(), methodName);
            if (distance < best) {
                best = distance;
                nearest = method.getName();
            }
        }
        if (nearest.isEmpty() || best > 12) {
            return "";
        }
        return "；该类最接近的现存测试方法: " + nearest + "（编辑距离 " + best + "）";
    }

    /** 与 {@link #resolve} 同一判据：@Test 或 @ParameterizedTest 才算测试方法（按注解全名判断，不引额外依赖）。 */
    private static boolean isTestMethod(Method method) {
        for (java.lang.annotation.Annotation annotation : method.getAnnotations()) {
            String name = annotation.annotationType().getName();
            if (name.equals("org.junit.jupiter.api.Test")
                    || name.equals("org.junit.jupiter.api.ParameterizedTest")) {
                return true;
            }
        }
        return false;
    }

    /** 两个方法名的 Levenshtein 距离：用来提示「是不是改了名字」。 */
    private static int editDistance(String left, String right) {
        int[] previous = new int[right.length() + 1];
        int[] current = new int[right.length() + 1];
        for (int column = 0; column <= right.length(); column++) {
            previous[column] = column;
        }
        for (int row = 1; row <= left.length(); row++) {
            current[0] = row;
            for (int column = 1; column <= right.length(); column++) {
                int cost = left.charAt(row - 1) == right.charAt(column - 1) ? 0 : 1;
                current[column] = Math.min(
                        Math.min(current[column - 1] + 1, previous[column] + 1), previous[column - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[right.length()];
    }

    private static String resolveRule(String ruleId) {
        for (RuleId rule : RuleId.values()) {
            if (rule.name().equals(ruleId)) {
                return null;
            }
        }
        return "静态检查规则未注册: " + ruleId;
    }

    private static String resolveSchema(String reference) throws IOException {
        int separator = reference.indexOf('#');
        String relativePath = separator < 0 ? reference : reference.substring(0, separator);
        Path schemaFile = REPOSITORY_ROOT.resolve(relativePath);
        if (!Files.isRegularFile(schemaFile)) {
            return "schema 文件不存在: " + relativePath;
        }
        if (separator < 0) {
            return null;
        }
        JsonNode node = JsonSchemaLite.readJson(schemaFile);
        String pointer = reference.substring(separator + 1);
        if (!pointer.startsWith("/")) {
            return "JSON 指针必须以 / 开头: " + pointer;
        }
        for (String token : pointer.substring(1).split("/")) {
            node = node.path(token);
            if (node.isMissingNode()) {
                return "schema 中不存在该指针路径: " + pointer;
            }
        }
        return null;
    }
}
