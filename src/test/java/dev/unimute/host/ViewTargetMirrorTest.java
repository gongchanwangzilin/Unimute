package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.ViewEvidence;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.InjectionTargetRegistry.Resolution;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.testsupport.HostViews;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 测试镜像与产品注册表在同一份输入上必须给同一码、同一归因。
 *
 * <p>为什么必须有这一条：{@code ViewTargetRegistry} 是测试专用镜像（产品走 {@code JarInjectionTargetRegistry}），
 * 而「产品走 A、测试走 B」这条账在本仓库记过——它的正确修法是对账断言，不是删掉镜像：删掉只是把差异藏起来。
 *
 * <p>**同输入是同一份宿主 jar**：两侧都从同一个 {@code host-1.0.0.jar} 出发，类集合、成员表完全相同；
 * 唯一需要对齐的是覆盖证据——产品侧对「成员不在」这一档自报 {@code COMPLETE}（凭据是该类自己的事实表），
 * 镜像侧这里也传 {@code COMPLETE}。库数与来源只进 detail 的一行自述，不进判据，所以两侧不必逐字相同。
 */
class ViewTargetMirrorTest {

    private static final String MINECRAFT = "net.minecraft.client.MinecraftClient";
    private static final String TICK = "tick()V";
    /** 一个没有任何映射表认得的名字：两侧都只能答「宿主里没有」，落类缺席那一档。 */
    private static final String ABSENT_CLASS = "com.example.missing.Absent";


    @Test
    void absentMemberGivesTheSameCodeAndAttributionOnBothSides(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);

        LoadRefusal product = refusalOf(JarInjectionTargetRegistry.fromHostJar(host), "jump()V");
        LoadRefusal mirror = refusalOf(
                ViewTargetRegistry.over(HostViews.fromJar(host), completeView()), "jump()V");

        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", product.code(),
                "产品侧这一档的码先钉住；它变了说明这份对账的比较对象换了");
        assertEquals(product.code(), mirror.code(), "同一份宿主、同一个目标，两侧不许给出不同的码");
        assertEquals(product.kind(), mirror.kind(), "码一样而归因不同，就是两份判决");
        assertEquals(product.clause(), mirror.clause(), "条款也必须同源");
    }

    @Test
    void absentClassGivesTheSameCodeAndAttributionOnBothSides(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);

        LoadRefusal product = refusalOf(JarInjectionTargetRegistry.fromHostJar(host),
                ABSENT_CLASS, TICK);
        LoadRefusal mirror = refusalOf(ViewTargetRegistry.over(HostViews.fromJar(host), completeView()),
                ABSENT_CLASS, TICK);

        assertEquals("MIXIN_TARGET_CLASS_UNRESOLVED", product.code(),
                "产品侧这一档的码先钉住");
        assertEquals(product.code(), mirror.code(), "类缺席这一档两侧也必须同码");
        assertEquals(product.kind(), mirror.kind(), "类缺席时归因也不许分叉");
        assertEquals(product.clause(), mirror.clause());
    }

    private static LoadRefusal refusalOf(InjectionTargetRegistry registry, String member) {
        return refusalOf(registry, MINECRAFT, member);
    }

    private static LoadRefusal refusalOf(InjectionTargetRegistry registry, String targetClass, String member) {
        Resolution resolution = registry.resolve(targetClass, member);
        return assertInstanceOf(Resolution.Unresolved.class, resolution).refusal();
    }

    /** 镜像侧的覆盖证据：产品侧对同一输入自报 {@code COMPLETE}（凭据是那个类自己的事实表）。 */
    private static ViewEvidence completeView() {
        return new ViewEvidence(ViewEvidence.Completeness.COMPLETE, 0, "host-jar");
    }

    /** 与产品侧同一构造的宿主桩：一个类、一个方法，见 {@code HostInjectionTargetTest}。 */
    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(MINECRAFT.replace('.', '/') + ".class", ModJarBuilder.classBytes(MINECRAFT));
        return ModJarBuilder.write(directory, "host-1.0.0.jar", entries);
    }
}
