package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 没量过的计数必须印 {@code UNKNOWN}，不许印 0。
 *
 * <p>为什么这条要单独钉：装配点（{@code HostRunner.declarationsOf}）把三个声明分量写成占位空表时，
 * 由它们导出的 0 与「扫了、真没有」在数据上一模一样，而后者才是模组的事实。这条用例给出的是
 * **可核对的输出字符串**——「已改成 UNKNOWN」这句话本身不是证据。
 */
class UnmeasuredCountsTest {

    @Test
    void registrySummaryPrintsUnknownInsteadOfZeroWhenDeclarationsAreUnwired() {
        RegistryBridge.Summary unwired = RegistryBridge
                .survey(List.of(), List.of(), RegistryBridge.Route.CLI, RegistryBridge.Landing.DONE)
                .withDeclarationsUnwired();
        String line = unwired.line();
        assertTrue(line.contains("registered=UNKNOWN"), line);
        assertFalse(line.contains("registered=0"), "没接线时不许印 0: " + line);
        assertFalse(unwired.declarationsWired());
    }

    @Test
    void wiredSummaryStillPrintsTheRealCount() {
        RegistryBridge.Summary wired = RegistryBridge.survey(
                List.of(), List.of(), RegistryBridge.Route.CLI, RegistryBridge.Landing.DONE);
        assertTrue(wired.line().contains("registered=0"), "真量过且为空就是 0，不许印成 UNKNOWN: " + wired.line());
        assertTrue(wired.declarationsWired());
    }

    @Test
    void reportMarksTheUnmeasuredMods() {
        HostRunner.Report report = report(Set.of("fixturemod"));
        assertFalse(report.countsMeasured("fixturemod"));
        assertFalse(report.allCountsMeasured());
        assertTrue(report.countsMeasured("othermod"), "没被标记的模组仍是量过的");
    }

    @Test
    void modListLedgerPrintsUnknownForUnmeasuredCounts() {
        HostRunner.Report report = report(Set.of("fixturemod"));
        List<ModList.Entry> entries = ModList.of(
                "47.4.28", List.of(), report, List.of(), ModList.InjectionTally.none());
        String loaderLine = entries.get(0).ledgerLine();
        assertTrue(loaderLine.contains("registrations=UNKNOWN"), loaderLine);
        assertTrue(loaderLine.contains("subscriptions=UNKNOWN"), loaderLine);
        assertTrue(loaderLine.contains("clientHooks=UNKNOWN"), loaderLine);
    }

    @Test
    void modListLedgerPrintsNumbersForMeasuredCounts() {
        HostRunner.Report report = report(Set.of());
        List<ModList.Entry> entries = ModList.of(
                "47.4.28", List.of(), report, List.of(), ModList.InjectionTally.none());
        String loaderLine = entries.get(0).ledgerLine();
        assertTrue(loaderLine.contains("registrations=0"), loaderLine);
        assertFalse(loaderLine.contains("registrations=UNKNOWN"), loaderLine);
    }

    private static HostRunner.Report report(Set<String> unmeasured) {
        RegistryBridge.Summary summary = RegistryBridge.survey(
                List.of(), List.of(), RegistryBridge.Route.CLI, RegistryBridge.Landing.DONE);
        return new HostRunner.Report(
                List.of(), List.of(), List.of(), List.of(), List.of(), 0, summary, unmeasured);
    }
}
