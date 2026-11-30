package dev.unimute.host.arbitration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * 领域账本：哪个领域（能量/流体/物品/网络）上「谁自称是唯一权威」。
 *
 * <h2>为什么要它，而不是再写一份双 API 扫描</h2>
 *
 * <p>「同一领域有两份权威实现」的判据属于契约（{@code contracts/**}，只有 主 能改），
 * 而且它必须与 {@code CRITICAL_DEPENDENCY_CONFLICT} 共用同一份事实——两边各扫一遍，
 * 一定会出现「预检说没有冲突、仲裁说有」这种两份真相。
 *
 * <p>所以这里<b>只读</b> {@code contracts/domain-ledgers.json}。文件不在时，这一路判据本次不生效，
 * 并且必须写一行 {@code domain-ledger-absent}——「没有账本」与「账本说有 0 个冲突」是两件事。
 *
 * <h2>使用判据（机械可执行）</h2>
 *
 * <p>一个权威「在用」＝本次加载里有制品的 modId 命中它的 {@code modIds}（它被装了），
 * 或者有制品把其中某个 id 声明成必需依赖（有人在用它的接口）。同一领域里有两个及以上权威在用，
 * 且领域标了 {@code bridgeable=false} → 出选择。可桥接的领域不出选择、只记一行。
 */
public final class DomainLedger {

    /** 一个权威实现。{@code modIds} 是它在制品层面的身份（被装了／被依赖了）。 */
    public record Authority(String id, List<String> modIds, List<String> classes) {
        public Authority {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("authority.id 不得为空");
            }
            modIds = List.copyOf(modIds);
            classes = List.copyOf(classes);
        }
    }

    /**
     * 一个领域。
     *
     * @param bridgeable 我们有没有把两套实现落到同一份账本上的能力。{@code false} 才出选择
     */
    public record Domain(String domain, boolean bridgeable, List<Authority> authorities) {
        public Domain {
            if (domain == null || domain.isBlank()) {
                throw new IllegalArgumentException("domain 不得为空");
            }
            authorities = List.copyOf(authorities);
        }
    }

    /**
     * 账本。
     *
     * @param present  文件在不在。{@code false} 时 {@code domains} 必为空，且 {@code problems} 必有一行
     * @param problems 读表发现的问题，一条一行
     */
    public record Ledger(List<Domain> domains, boolean present, List<String> problems) {
        public Ledger {
            domains = List.copyOf(domains);
            problems = List.copyOf(problems);
        }

        public static Ledger absent(String path) {
            return new Ledger(List.of(), false, List.of("domain-ledger-absent path=" + path));
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private DomainLedger() {}

    /** 读账本；文件不在时返回 {@link Ledger#absent}，不抛、不猜。 */
    public static Ledger load(Path json) {
        if (!Files.isRegularFile(json)) {
            return Ledger.absent(json.toString());
        }
        JsonNode root;
        try {
            root = JSON.readTree(Files.readString(json, StandardCharsets.UTF_8));
        } catch (IOException broken) {
            throw new IllegalStateException("领域账本读不出来（" + json + "）：" + broken.getMessage(), broken);
        }
        List<String> problems = new ArrayList<>();
        List<Domain> domains = new ArrayList<>();
        for (JsonNode node : root.path("domains")) {
            List<Authority> authorities = new ArrayList<>();
            for (JsonNode authority : node.path("authorities")) {
                List<String> modIds = new ArrayList<>();
                authority.path("modIds").forEach(id -> modIds.add(id.asText().toLowerCase(Locale.ROOT)));
                List<String> classes = new ArrayList<>();
                authority.path("classes").forEach(name -> classes.add(name.asText()));
                String id = authority.path("id").asText("");
                if (id.isBlank()) {
                    problems.add("domain=" + node.path("domain").asText("") + " 有一条权威没有 id（跳过这一条）");
                    continue;
                }
                authorities.add(new Authority(id, modIds, classes));
            }
            String name = node.path("domain").asText("").toUpperCase(Locale.ROOT);
            if (name.isBlank()) {
                problems.add("账本里有一条领域没有名字（跳过这一条）");
                continue;
            }
            domains.add(new Domain(name, node.path("bridgeable").asBoolean(false), authorities));
        }
        domains.sort(Comparator.comparing(Domain::domain));
        return new Ledger(domains, true, problems);
    }

    /** 某个权威是否在用：它的 modId 被装了，或者被某件制品声明成必需依赖。 */
    public static boolean inUse(Authority authority, List<ArbitrationArtifact> artifacts) {
        TreeSet<String> wanted = new TreeSet<>(authority.modIds());
        for (ArbitrationArtifact artifact : artifacts) {
            for (ArbitrationArtifact.Member member : artifact.members()) {
                if (wanted.contains(member.modId().toLowerCase(Locale.ROOT))) {
                    return true;
                }
                for (String required : member.requires()) {
                    if (wanted.contains(required.toLowerCase(Locale.ROOT))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 在这个领域里「在用」的权威，确定性排序。 */
    public static List<Authority> inUseAuthorities(Domain domain, List<ArbitrationArtifact> artifacts) {
        List<Authority> used = new ArrayList<>();
        domain.authorities().stream()
                .sorted(Comparator.comparing(Authority::id))
                .filter(authority -> inUse(authority, artifacts))
                .forEach(used::add);
        return List.copyOf(used);
    }
}
