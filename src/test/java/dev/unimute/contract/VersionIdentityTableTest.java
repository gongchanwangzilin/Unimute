package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 版本声明表的护栏（2026-11-29 主导者定）。
 *
 * <p>模组会问「加载器是什么版本」，按唯一主导原则这个答案由我们给。答案错了两个方向都是事故：
 * **答得太低，正常模组被我们判成不兼容**（误杀，玩家以为是模组坏了）；**答得太高，本该拒的模组被放进来、
 * 在运行期崩**（后置崩溃，日志会指向与模组无关的地方）。所以每个数字都必须能说出依据——
 * 「我们实现了它那一版的什么」——说不出依据的数字就是编的，编的数字比没有数字更糟。
 *
 * <p>这张表是唯一来源：区间求值取它，兼容垫片的 {@code getVersion()} 也取它，不许两处各写一份。
 */
class VersionIdentityTableTest {

    private static final Path TABLE = Path.of("contracts", "version-identity.json");
    private static final List<String> REQUIRED_IDENTITIES =
            List.of("minecraft", "forge", "neoforge", "fabricloader", "fabric");

    private static List<String> identitiesOf(com.fasterxml.jackson.databind.JsonNode root) {
        List<String> ids = new ArrayList<>();
        for (var entry : root.path("identities")) {
            ids.add(entry.path("id").asText(""));
        }
        return ids;
    }

    @Test
    void everyIdentityWeAnswerForIsDeclaredExactlyOnce() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        List<String> ids = identitiesOf(root);

        assertEquals(REQUIRED_IDENTITIES.size(), ids.size(),
                () -> "身份数量与约定不符（一个身份一行，不许重复登记）: " + ids);
        for (String required : REQUIRED_IDENTITIES) {
            assertEquals(1, ids.stream().filter(required::equals).count(),
                    () -> "身份 " + required + " 必须恰好登记一次，实际: " + ids);
        }
    }

    @Test
    void everyNumberCarriesABasisAndBothFailureDirections() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        for (var entry : root.path("identities")) {
            String id = entry.path("id").asText("");
            String version = entry.path("version").asText("");
            String basis = entry.path("basis").asText("");

            assertFalse(version.isBlank(), () -> "身份 " + id + " 必须给出具体版本，不许留空");
            assertTrue(basis.strip().length() >= 20,
                    () -> "身份 " + id + " 的依据写不出「我们实现了它那一版的什么」，那这个数字就是编的: " + basis);
            assertFalse(entry.path("tooLowMeans").asText("").isBlank(),
                    () -> "身份 " + id + " 必须写清答低了的后果（误杀）");
            assertFalse(entry.path("tooHighMeans").asText("").isBlank(),
                    () -> "身份 " + id + " 必须写清答高了的后果（后置崩溃）");
        }
    }

    @Test
    void unverifiedNumbersAreMarkedAsSuch() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        for (var entry : root.path("identities")) {
            String id = entry.path("id").asText("");
            String basis = entry.path("basis").asText("");
            // 没有真实制品/真实 jar 验证过的数字必须自己说出来，不许让人以为已经核过。
            if (id.equals("neoforge") || id.equals("fabric") || id.equals("fabricloader")) {
                assertTrue(basis.contains("未") || basis.contains("仅"),
                        () -> "身份 " + id + " 的数字未经真实验证，依据里必须写明这一点（「未验证」/「仅用于」）: " + basis);
            }
        }
    }
}
