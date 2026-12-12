package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.shims.LoaderIdentity;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 身份作答的自证行必须同时说出「表从哪来」与「我们答哪些 id」。
 *
 * <p><b>为什么要有这一行。</b>加载器身份查询（{@code Platform.isForge()}、{@code Loader.isModLoaded()}、
 * {@code FabricLoader.getModContainer()} 那一族）由我们作答，这件事的验收面是**玩家/模组问到的那个字符串**。
 * 只印 {@code source=} 时，读日志的人知道契约从哪儿读，却不知道我们答不答 {@code neoforge}——
 * 而契约里多一个 id、少一个 id，正是「身份面变了」的唯一形态。这一行是
 * {@link LoaderIdentity#identities()} 的唯一读者：此前它只被一条契约用例调用（{@code [test-only]}）。
 *
 * <p>断言不钉死具体版本号（那是契约的内容），只钉两件事：来源写了、id 清单写了且至少覆盖
 * 四个「模组会问」的身份。少一个 id 就说明契约或读取那一跳坏了，而不是「这轮不需要」。
 */
class LoaderIdentitySelfEvidenceTest {

    @Test
    void theLineCarriesBothTheSourceAndTheIdentitiesWeAnswer() {
        String line = HostLauncher.identitySelfEvidence();

        assertTrue(line.startsWith("loader-identity source="),
                "行首必须是既有的 loader-identity 前缀，验收按它切分: " + line);
        assertTrue(line.contains("identities="), "必须带 id 清单: " + line);

        List<String> answered = List.of(line.split("identities=", 2)[1].split(","));
        for (String id : List.of("minecraft", "forge", "neoforge", "fabricloader")) {
            assertTrue(answered.contains(id),
                    "模组会问的身份 " + id + " 不在自证行里——契约少一条，或者读取那一跳坏了: " + line);
        }
        assertTrue(answered.size() >= 4, "id 清单至少覆盖四个身份，实际: " + line);
    }

    @Test
    void identitiesAreSortedSoTheLineIsComparableAcrossRuns() {
        List<String> ids = LoaderIdentity.identities();

        List<String> sorted = ids.stream().sorted().toList();
        assertTrue(ids.equals(sorted),
                "清单必须按固定键排序（确定性）：两次启动的日志要能逐字比: " + ids);
    }
}
