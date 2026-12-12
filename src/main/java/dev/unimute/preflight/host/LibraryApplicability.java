package dev.unimute.preflight.host;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/**
 * 版本 json 的库规则求值：**一份实现，两处调用**（{@code LoaderMain} 与 {@code HostIndexJarMain}）。
 *
 * <p>为什么必须只有一份：库清单的「声明几条」会直接决定 coverage 能不能说 COMPLETE。两处各写一份规则，
 * 症状会是「生成索引时算 126、运行期算 150」，而那正好让 coverage 永远 INCOMPLETE——把它记成我方债。
 *
 * <p>口径（Mojang 启动器）：{@code rules} 缺席 = 适用；在场按顺序求值，**最后一条命中的规则说了算**，
 * 一条都没命中 = 不适用。只看 {@code os.name} / {@code os.arch} / {@code features}；我们不提供任何
 * features，所以「特性为真才适用」的规则一律不命中（不命中是安全方向：宁可少算一条库，
 * 也不把它算成本版本必须要有）。
 */
public final class LibraryApplicability {

    private LibraryApplicability() {}

    /** 这条库在本平台适不适用。 */
    public static boolean appliesOnThisPlatform(JsonNode library) {
        JsonNode rules = library.path("rules");
        if (!rules.isArray() || rules.isEmpty()) {
            return true;
        }
        boolean applicable = false;
        for (JsonNode rule : rules) {
            if (!matchesPlatform(rule)) {
                continue;
            }
            applicable = "allow".equals(rule.path("action").asText(""));
        }
        return applicable;
    }

    private static boolean matchesPlatform(JsonNode rule) {
        JsonNode os = rule.path("os");
        if (os.isObject()) {
            String name = os.path("name").asText("");
            if (!name.isEmpty() && !name.equalsIgnoreCase(currentOsName())) {
                return false;
            }
            String arch = os.path("arch").asText("");
            if (!arch.isEmpty() && !arch.equalsIgnoreCase(System.getProperty("os.arch", ""))) {
                return false;
            }
        }
        JsonNode features = rule.path("features");
        if (features.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = features.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (entry.getValue().asBoolean(false)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 版本 json 里的 {@code os.name} 拼写：windows / osx / linux。 */
    public static String currentOsName() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("win")) {
            return "windows";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "osx";
        }
        return "linux";
    }
}
