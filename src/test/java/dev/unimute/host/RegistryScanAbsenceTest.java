package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.registry.RegistryBinder;
import dev.unimute.adapt.registry.RegistryScanResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 「没扫过」必须在类型上看得见。
 *
 * <p>为什么单独立一条：两个空列表既可能是「扫过了，里面没有注册调用」，也可能是「根本没扫」，
 * 两者的 {@code size()==0} 一模一样，而后者被当成前者就是一条假绿。真实形态不是边角：语料里
 * {@code fabric-api-0.92.12+1.20.1.jar} 顶层**一个 .class 都没有**（全部内容在嵌套 jar 里），
 * 27 件语料里就这么一件，按「没有注册」记账等于给一个合法制品判了假结论。
 */
class RegistryScanAbsenceTest {

    @Test
    void emptyClassBytesYieldNotScannedRatherThanZeroSites() {
        RegistrySiteScanner.Scan scan = RegistrySiteScanner.scan(Map.of());
        assertFalse(scan.scannedSites(), "顶层没有类字节时不许报告成「扫过、没有站点」");
        assertEquals(0, scan.matched().size());
        assertEquals(0, scan.unmatched().size());
    }

    @Test
    void notScannedSummarySaysUnknownInsteadOfZero() {
        String line = RegistrySiteScanner.Scan.notScanned().summary();
        assertTrue(line.contains("scanned=UNKNOWN"), "没扫过的那一份必须在摘要里写 UNKNOWN: " + line);
    }

    @Test
    void scannedButEmptyIsStillScanned() {
        RegistrySiteScanner.Scan scan = RegistrySiteScanner.scan(Map.of(
                "fixture/Empty", emptyClass("fixture/Empty")));
        assertTrue(scan.scannedSites(), "有类字节就扫过了——0 个命中是结论，不是缺席");
        assertEquals(1, scan.scannedClasses());
        assertTrue(scan.summary().contains("scanned=1"), scan.summary());
    }

    @Test
    void notScannedResultIsNotComplete() {
        RegistryScanResult absent = RegistryScanResult.notScanned();
        assertFalse(absent.scanned());
        assertFalse(absent.complete(), "没扫过的结果不许自称完整");
    }

    @Test
    void scannedResultWithNoCallsIsComplete() {
        RegistryScanResult scanned = new RegistryScanResult(List.of(), List.of());
        assertTrue(scanned.scanned(), "老调用点默认是「扫过」");
        assertTrue(scanned.complete());
    }

    @Test
    void binderRefusesAnUnscannedResult() {
        HostRegistry registry = new HostRegistry();
        Map<String, List<RegistryScanResult>> scansByMod =
                Map.of("fixturemod", List.of(RegistryScanResult.notScanned()));
        assertThrows(IllegalStateException.class, () -> RegistryBinder.bind(registry, scansByMod),
                "没扫过的结果被当成「扫了、没有」是最贵的一种假绿，绑定处必须拒");
    }

    @Test
    void eventAndClientScanResultsCarryTheSameFact() {
        assertFalse(dev.unimute.adapt.event.EventScanResult.notScanned().complete(),
                "没扫过的事件结果不许自称完整");
        assertTrue(new dev.unimute.adapt.event.EventScanResult(List.of(), List.of()).complete(),
                "扫过且没有订阅就是完整");
        assertFalse(dev.unimute.adapt.client.ClientScanResult
                .<dev.unimute.adapt.client.ClientRegistration>notScanned().complete(),
                "没扫过的客户端结果不许自称完整");
        assertTrue(new dev.unimute.adapt.client.ClientScanResult<>(
                List.<dev.unimute.adapt.client.ClientRegistration>of(), List.of()).complete());
    }

    @Test
    void eventAndClientBindersRefuseUnscannedResults() {
        ModListenerResolver listeners = new ModListenerResolver(Map.of());
        assertThrows(IllegalStateException.class,
                () -> dev.unimute.adapt.event.EventBinder.bind(
                        new HostEvents(listeners),
                        Map.of("fixturemod", List.of(dev.unimute.adapt.event.EventScanResult.notScanned()))),
                "没扫过的事件结果被当成「扫了、没有」是最贵的一种假绿");
        assertThrows(IllegalStateException.class,
                () -> dev.unimute.adapt.client.ClientBinder.bind(
                        ClientHooks.headless(listeners),
                        Map.of("fixturemod", List.of(dev.unimute.adapt.client.ClientScanResult
                                .<dev.unimute.adapt.client.ClientRegistration>notScanned()))),
                "没扫过的客户端结果同理");
    }

    /** 一个只有类头、没有成员的类：用来把「扫过」与「没扫过」区分开。 */
    private static byte[] emptyClass(String internalName) {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(org.objectweb.asm.Opcodes.V17, org.objectweb.asm.Opcodes.ACC_PUBLIC, internalName, null,
                "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
