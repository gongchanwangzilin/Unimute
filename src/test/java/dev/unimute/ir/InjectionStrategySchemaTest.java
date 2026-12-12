package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 「IR 说得出口」的机械证明：{@link UmIr.InjectionStrategy} 的每个值都必须出现在 schema 的策略枚举里。
 *
 * <p>为什么需要这一条：策略是转换器写进 IR、预检与报表按它分档的那个字段。枚举里加了值而 schema 没加，
 * 结果就是「我们能写出一份自己认不了的文档」——而两种失效方向都很贵：
 * 写得出来读不了，等于把一条已经承载的注入在序列化边界上抹掉；反过来 schema 里有的值枚举里没有，
 * 则没人能产出它、它只是文档里的一句愿望。
 *
 * <p>这次的坑正是这一类：{@code @ModifyConstant} 在注入层早已能改写字节，却因为 IR 的策略枚举里
 * 没有这个值而只能在转换期记成 {@code MIXIN_INJECTOR_UNSUPPORTED} 缺口——同一处注入在账上记「没承载」、
 * 在运行期又真的改了字节。加值时同时钉住 schema，才不会再退回那个形态。
 *
 * <p>只校验 {@code VERSION} 指向的那份 schema：我们目前只产出 v1 文档，给 v2 提前加值是另一件事
 * （v2 的枚举同样需要同步，但那是它成为产出格式时的动作，写在这里会被误读成「v1 与 v2 必须永远同形」）。
 */
class InjectionStrategySchemaTest {

    @Test
    void everyInjectionStrategyValueIsAcceptedByTheEmittedSchema() throws IOException {
        Set<String> schemaValues = strategyEnumOf(schemaFor(UmIr.VERSION));

        Set<String> missing = new LinkedHashSet<>();
        for (UmIr.InjectionStrategy strategy : UmIr.InjectionStrategy.values()) {
            if (!schemaValues.contains(strategy.name())) {
                missing.add(strategy.name());
            }
        }
        assertTrue(
                missing.isEmpty(),
                "这些策略在枚举里有、schema 里没有，等于我们能写出自己认不了的 IR："
                        + missing + "（schema 现有值 " + schemaValues + "）");
    }

    @Test
    void strategyEnumMatchesTheSchemaExactlySoNeitherSideDriftsSilently() throws IOException {
        Set<String> schemaValues = strategyEnumOf(schemaFor(UmIr.VERSION));
        Set<String> enumValues = new LinkedHashSet<>();
        for (UmIr.InjectionStrategy strategy : UmIr.InjectionStrategy.values()) {
            enumValues.add(strategy.name());
        }
        assertTrue(
                schemaValues.equals(enumValues),
                "schema 与枚举必须一一对应；多出来的一侧没人产出/没人认（schema=" + schemaValues
                        + " enum=" + enumValues + "）");
    }

    /** 按 {@code umirVersion} 取它归属的那份 schema，不猜「最新」。 */
    private static JsonNode schemaFor(String version) throws IOException {
        Path file = Path.of("schema", "umir-v" + version.charAt(0) + ".schema.json");
        return new ObjectMapper().readTree(Files.readString(file));
    }

    /** 在 schema 里找出策略枚举：{@code injectionTarget.properties.strategy.enum}。 */
    private static Set<String> strategyEnumOf(JsonNode schema) {
        List<JsonNode> candidates = new ArrayList<>();
        collect(schema, "strategy", candidates);
        assertTrue(
                !candidates.isEmpty(),
                "schema 里找不到 injectionTarget.properties.strategy.enum —— 这份 schema 的形状变了，"
                        + "本用例不能靠猜路径继续");
        Set<String> values = new LinkedHashSet<>();
        for (JsonNode candidate : candidates) {
            JsonNode enumNode = candidate.get("enum");
            if (enumNode != null && enumNode.isArray()) {
                for (JsonNode value : enumNode) {
                    values.add(value.asText());
                }
            }
        }
        assertTrue(!values.isEmpty(), "strategy 节点上没有 enum —— 枚举一侧的判据失效了");
        return values;
    }

    private static void collect(JsonNode node, String fieldName, List<JsonNode> found) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                if (entry.getKey().equals(fieldName) && entry.getValue().isObject()) {
                    found.add(entry.getValue());
                }
                collect(entry.getValue(), fieldName, found);
            });
        } else if (node.isArray()) {
            node.forEach(element -> collect(element, fieldName, found));
        }
    }
}
