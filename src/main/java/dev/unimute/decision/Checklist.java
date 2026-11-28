package dev.unimute.decision;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 固定监测清单（schema/decision/checklist-v1.json / -v2.json / -v3.json）。清单内容来自提示词，不由主 AI 决定；
 * 监测记录必须逐项按此顺序覆盖。
 */
public final class Checklist {

    private static final String CHECKLIST_PATH_PATTERN = "schema/decision/checklist-%s.json";

    private final String version;
    private final List<Item> items;

    public record Item(String id, String title) {}

    private Checklist(String version, List<Item> items) {
        if (items.isEmpty()) {
            throw new IllegalStateException("固定监测清单为空");
        }
        this.version = version;
        this.items = List.copyOf(items);
    }

    /** 按版本加载：v1 为第一轮四项，v2 增加契约篡改监测项（M5），v3 增加缺口拒绝独立计数项（M6）。 */
    public static Checklist forVersion(Path repositoryRoot, String version) {
        if (!version.matches("v[0-9]+")) {
            throw new IllegalArgumentException("非法的监测清单版本: " + version);
        }
        Path file = repositoryRoot.resolve(CHECKLIST_PATH_PATTERN.formatted(version));
        try {
            JsonNode root = JsonSchemaLite.readJson(file);
            List<Item> items = new ArrayList<>();
            for (JsonNode item : root.get("items")) {
                items.add(new Item(item.get("id").asText(), item.get("title").asText()));
            }
            return new Checklist(root.get("checklistVersion").asText(), items);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("无法读取固定监测清单: " + file, e);
        }
    }

    public String version() {
        return version;
    }

    public List<Item> items() {
        return items;
    }
}
