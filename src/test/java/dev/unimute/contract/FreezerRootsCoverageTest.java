package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「冻结工具的根」与「覆盖测试的根」必须同一口径。
 *
 * <p>背景：{@code ContractIntegrityTest#manifestCoversEveryProtectedFile} 遍历 {@code schema}、{@code contracts}、
 * {@code records} 三个**整目录**，而 {@link ContractFreezer#ROOTS} 曾经只逐个列了 {@code contracts} 下的三个 json。
 * 两处口径不一致时，往 {@code contracts/} 里新加一个契约文件既不会进清单、也不会被门禁发现——
 * 一个受保护文件从此不受哈希保护。这组用例就是「口径一致」的机械证明：
 * 新契约文件必须被纳入、三个账本文件必须被排除。
 */
class FreezerRootsCoverageTest {

    @Test
    void freezerRootsCoverEveryCoverageRoot() {
        for (String root : ContractIntegrityTest.COVERAGE_ROOTS) {
            assertTrue(
                    ContractFreezer.coveredByRoots(root + "/probe.json"),
                    () -> "覆盖测试的根必须也在冻结根内，否则该目录下的新文件可以绕过门禁: " + root);
        }
    }

    @Test
    void newContractFileIsHashedButLedgerFilesAreNot(@TempDir Path repository) throws IOException {
        Path contracts = Files.createDirectories(repository.resolve("contracts"));
        Files.writeString(contracts.resolve("clauses.json"), "{}");
        Files.writeString(contracts.resolve("compat.json"), "{\"probe\":1}");
        for (String ledger : ContractFreezer.LEDGER_PATHS) {
            Files.writeString(repository.resolve(ledger), "{\"ledger\":true}");
        }

        Map<String, String> hashes = ContractFreezer.hashTree(repository);

        assertTrue(hashes.containsKey("contracts/compat.json"), "contracts/ 下的新契约文件必须进清单: " + hashes.keySet());
        assertTrue(hashes.containsKey("contracts/clauses.json"), "既有契约文件仍须在清单里: " + hashes.keySet());
        for (String ledger : ContractFreezer.LEDGER_PATHS) {
            assertFalse(hashes.containsKey(ledger), "账本文件不得进清单（自指）: " + ledger);
        }
    }
}
