package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.shims.LoaderIdentity;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/**
 * 运行期要读的契约文件必须<b>随产物发布</b>，而且读的时候<b>类路径排在仓库路径之前</b>。
 *
 * <p>为什么这条要单独盯：入口 jar 长期不含 {@code contracts/**}，而十几发启动都带着
 * {@code -Dunimute.repoRoot=<worktree>}，于是「我们答得出 forge 47.4.28」只在开发机上成立。
 * 玩家机器上没有那个目录，身份查询直接抛 {@code VERSION_IDENTITY_ABSENT}。
 * 这类缺陷有一个共同形态——**我们以为发了，其实没发**，而在开发机上永远绿。
 *
 * <p>本用例只证两件事：① 两份契约文件在类路径上取得到（= 打包链路把它们带上了）；
 * ② 两个读者在「仓库根指不到东西」时仍然从类路径读到，并把来源写成 {@code classpath:}。
 * 它<b>不</b>证明入口 jar 里也有——那是打包脚本的自证，由 {@code scripts/tests/} 那一侧验。
 */
class ContractShippingTest {

    private static final String[] RUNTIME_CONTRACTS = {
        "contracts/clauses.json",
        "contracts/version-identity.json",
    };

    @Test
    void bothRuntimeContractsAreOnTheClasspath() throws Exception {
        for (String path : RUNTIME_CONTRACTS) {
            try (InputStream stream = getClass().getClassLoader().getResourceAsStream(path)) {
                assertTrue(stream != null,
                        path + " 不在类路径上：运行期读它的地方会在玩家机器上抛，而开发机上一直绿");
                assertTrue(stream.readAllBytes().length > 0, path + " 在类路径上是空文件");
            }
        }
    }

    @Test
    void versionIdentityIsReadFromTheClasspathFirst() {
        String explicit = System.getProperty(LoaderIdentity.PROPERTY);
        System.clearProperty(LoaderIdentity.PROPERTY);
        try {
            LoaderIdentity.reload();
            LoaderIdentity.identities();
            assertTrue(LoaderIdentity.source().startsWith("classpath:"),
                    "身份表必须先问类路径，实际来源是 " + LoaderIdentity.source());
        } finally {
            if (explicit != null) {
                System.setProperty(LoaderIdentity.PROPERTY, explicit);
            }
            LoaderIdentity.reload();
        }
    }

    @Test
    void clauseRegistryPrefersTheClasspathCopy() {
        ClauseRegistry registry = ClauseRegistry.loadFromClasspath()
                .orElseThrow(() -> new AssertionError("类路径上没有 contracts/clauses.json"));
        assertTrue(registry.source().startsWith("classpath:"),
                "条款表来源要能说清是哪一份，实际是 " + registry.source());
        assertTrue(registry.clauses().size() > 0, "类路径那份条款表不能是空的");
        assertTrue(!registry.registryVersion().isBlank(), "版本字段要读得出来");
        // 类路径那份与仓库那份必须是同一份内容：复制发生在 processResources，不是有人手抄了一份。
        ClauseRegistry fromRepository = ClauseRegistry.forRepository(
                ClauseRegistry.resolveRepositoryRoot());
        assertEquals(registry.registryVersion(), fromRepository.registryVersion(),
                "类路径那份与仓库那份的版本字段不一致：复制链路把内容换掉了");
        assertEquals(registry.clauses().size(), fromRepository.clauses().size(),
                "类路径那份与仓库那份的条款数不一致：复制链路把内容换掉了");
    }
}
