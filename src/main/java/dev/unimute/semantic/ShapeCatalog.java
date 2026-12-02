package dev.unimute.semantic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.ir.semantic.RegistrationIntent;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 形状档案的读取入口：{@code semantic/shape/<mcVersion>/<family>.json}。
 *
 * <p>两条截然不同的读失败，必须分开（合起来就是一份假绿）：
 * <ul>
 *   <li><b>文件不存在</b> → {@link Optional#empty()}：这一族这一版我们**还没描述**，
 *       调用方记 {@link GapKind#NO_ADAPTER}，属我方债，不是模组的问题；</li>
 *   <li><b>文件在但读不懂</b>（未知键、字段类型不对、idFrom 与槽位对不上）→ 抛：写档案的人以为某个键会生效，
 *       静默忽略等于让那条形状消失，而报表上看起来"已覆盖"。</li>
 * </ul>
 *
 * <p>未知键一律拒绝的口径与 {@code MappingProfile.load}、{@code VersionTables} 一致：这三处都是
 * "写进去的人以为它生效"的地方。
 */
public final class ShapeCatalog {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Set<String> ROOT_KEYS = Set.of(
            "formatVersion", "family", "minecraftVersion", "provenance",
            "registryConstants", "valueClasses", "shapes");
    private static final Set<String> SHAPE_KEYS = Set.of("registryKey", "carrier", "entry", "idFrom", "phase");
    private static final Set<String> CALL_KEYS = Set.of("owner", "name", "descriptor", "slots");

    private ShapeCatalog() {}

    /** 形状档案在 classpath 上的位置。 */
    public static String resourceName(String minecraftVersion, String family) {
        return "/semantic/shape/" + minecraftVersion + "/" + family + ".json";
    }

    /**
     * 读一份形状档案。
     *
     * @return 档案；这一族这一版没有描述时为空（记 {@link GapKind#NO_ADAPTER}，不是错误）
     * @throws IllegalStateException 档案存在但读不懂——这是我们的数据坏了，必须响
     */
    public static Optional<ShapeProfile> load(String minecraftVersion, String family) {
        String resource = resourceName(minecraftVersion, family);
        return Optional.ofNullable(ShapeCatalog.class.getResourceAsStream(resource))
                .map(stream -> read(stream, resource));
    }

    /** 读一份已经在手上的档案流；读不懂是我们的数据坏了，必须响而不是降级成空档案。 */
    private static ShapeProfile read(InputStream stream, String resource) {
        try (InputStream in = stream) {
            return parse(MAPPER.readTree(in), resource);
        } catch (IOException e) {
            throw new IllegalStateException("形状档案读不进来: " + resource, e);
        }
    }

    /** 从已解析的 JSON 建档案，逐层拒绝未知键。包可见：用例可以拿内存里的 JSON 打它。 */
    static ShapeProfile parse(JsonNode root, String where) {
        rejectUnknown(root, ROOT_KEYS, where);
        List<ShapeProfile.RegistrationShape> shapes = new ArrayList<>();
        JsonNode shapesNode = required(root, "shapes", where);
        if (!shapesNode.isArray() || shapesNode.isEmpty()) {
            throw new IllegalStateException(where + ": shapes 必须是非空数组");
        }
        for (JsonNode shapeNode : shapesNode) {
            shapes.add(parseShape(shapeNode, where));
        }
        Map<String, String> constants = stringMap(root.get("registryConstants"), where + ": registryConstants");
        Map<String, String> valueClasses = stringMap(required(root, "valueClasses", where), where + ": valueClasses");
        return new ShapeProfile(
                required(root, "formatVersion", where).asInt(),
                required(root, "family", where).asText(),
                required(root, "minecraftVersion", where).asText(),
                required(root, "provenance", where).asText(),
                constants,
                valueClasses,
                shapes);
    }

    /** 一个「字符串 → 字符串」的对象节点；缺省视为空表，数组/标量一律拒。 */
    private static Map<String, String> stringMap(JsonNode node, String where) {
        Map<String, String> values = new LinkedHashMap<>();
        if (node == null || node.isNull()) {
            return values;
        }
        if (!node.isObject()) {
            throw new IllegalStateException(where + " 必须是对象");
        }
        for (Iterator<String> it = node.fieldNames(); it.hasNext(); ) {
            String key = it.next();
            JsonNode value = node.get(key);
            if (!value.isTextual()) {
                throw new IllegalStateException(where + ": " + key + " 的值必须是字符串");
            }
            values.put(key, value.asText());
        }
        return values;
    }

    private static ShapeProfile.RegistrationShape parseShape(JsonNode node, String where) {
        rejectUnknown(node, SHAPE_KEYS, where + ": shapes[]");
        JsonNode carrierNode = node.get("carrier");
        return new ShapeProfile.RegistrationShape(
                required(node, "registryKey", where).asText(),
                carrierNode == null || carrierNode.isNull() ? null : parseCall(carrierNode, where + ": carrier"),
                parseCall(required(node, "entry", where), where + ": entry"),
                parseSlots(required(node, "idFrom", where), where + ": idFrom"),
                ShapeProfile.Phase.parse(required(node, "phase", where).asText()));
    }

    private static ShapeProfile.CallSite parseCall(JsonNode node, String where) {
        rejectUnknown(node, CALL_KEYS, where);
        Map<RegistrationIntent.Slot, Integer> slots = new LinkedHashMap<>();
        JsonNode slotsNode = required(node, "slots", where);
        for (Iterator<String> it = slotsNode.fieldNames(); it.hasNext(); ) {
            String slot = it.next();
            slots.put(parseSlot(slot, where), slotsNode.get(slot).asInt());
        }
        return new ShapeProfile.CallSite(
                required(node, "owner", where).asText(),
                required(node, "name", where).asText(),
                required(node, "descriptor", where).asText(),
                slots);
    }

    private static List<RegistrationIntent.Slot> parseSlots(JsonNode node, String where) {
        if (!node.isArray() || node.isEmpty()) {
            throw new IllegalStateException(where + " 必须是非空数组");
        }
        List<RegistrationIntent.Slot> slots = new ArrayList<>();
        for (JsonNode slot : node) {
            slots.add(parseSlot(slot.asText(), where));
        }
        return slots;
    }

    private static RegistrationIntent.Slot parseSlot(String text, String where) {
        for (RegistrationIntent.Slot slot : RegistrationIntent.Slot.values()) {
            if (slot.name().equals(text)) {
                return slot;
            }
        }
        throw new IllegalStateException(where + ": 未知槽位 " + text + "，只认 " + List.of(RegistrationIntent.Slot.values()));
    }

    private static JsonNode required(JsonNode node, String key, String where) {
        JsonNode value = node.get(key);
        if (value == null || value.isNull()) {
            throw new IllegalStateException(where + ": 缺必填键 " + key);
        }
        return value;
    }

    private static void rejectUnknown(JsonNode node, Set<String> allowed, String where) {
        for (Iterator<String> it = node.fieldNames(); it.hasNext(); ) {
            String key = it.next();
            if (!allowed.contains(key)) {
                throw new IllegalStateException(where + ": 不认识的键 " + key + "（认识的有 " + allowed + "）");
            }
        }
    }


}
