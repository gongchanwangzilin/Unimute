package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 目标版本闸门的第二道：加载器版本线。
 *
 * <p><b>为什么需要独立一道</b>：NeoForge 这一代把 {@code minecraftVersion} 写成 {@code "[1,)"}，
 * 它对任何版本都成立，于是「MC 区间命中」说明不了制品是给 1.20.1 编的。真正编码了版本线的是
 * 加载器依赖行：{@code cloth-config-15.0.140-neoforge} 顶层 {@code loaderVersion = "[1,)"}（恒真、
 * 编不出 MC 线），依赖行 {@code modId="neoforge", versionRange="[21.0.110-beta,)"} 明说要 1.21 线。
 *
 * <p>两道闸门都要钉两个方向：该拒的拒（否则 1.21 的制品以「声明恒真」的样子混进来），
 * 该放的放（否则正常的 1.20.1 制品被版本闸门误杀）。
 */
class TargetVersionLoaderLineTest {

    private static final String DESCRIPTOR = "META-INF/neoforge.mods.toml";

    /** MC 区间恒真 + 加载器依赖行指向 1.21：这是「制品目标版本不符」，不是我们的缺口。 */
    @Test
    void refusesArtifactWhoseLoaderLineIsNewerEvenWhenMinecraftRangeIsVacuous() {
        TargetVersion verdict = TargetVersion.decide(
                List.of("[1,)"), "neoforge", loaderVersion("[1,)", "[21.0.110-beta,)"), DESCRIPTOR);

        TargetVersion.Mismatch mismatch = assertInstanceOf(TargetVersion.Mismatch.class, verdict);
        assertTrue(mismatch.detail().contains("1.21"), "理由必须写出制品指向的 MC 线，实际: " + mismatch.detail());
        assertTrue(mismatch.detail().contains("1.20.1"), "理由必须写出我们服务的版本，实际: " + mismatch.detail());
        assertTrue(mismatch.detail().contains("[21.0.110-beta,)"), "理由必须引用制品原文，实际: " + mismatch.detail());
    }

    /** MC 区间恒真 + 加载器依赖行就是 1.20.1 线（47.1.x）：必须放行，不许因为「[1,)」可疑就连坐。 */
    @Test
    void acceptsArtifactWhoseLoaderLineIsOurOwnLine() {
        TargetVersion verdict = TargetVersion.decide(
                List.of("[1,)"), "neoforge", loaderVersion("[1,)", "[47.1,)"), DESCRIPTOR);

        assertInstanceOf(TargetVersion.Accept.class, verdict);
    }

    /** 顶层 {@code loaderVersion} 就能反推（Forge {@code [47,)} → 1.20.1）时不需要依赖行。 */
    @Test
    void infersFromTopLevelLoaderVersionAlone() {
        TargetVersion verdict = TargetVersion.decide(
                List.of(), "forge", List.of(new TargetVersion.LoaderVersion(DESCRIPTOR + "#loaderVersion", "[47,)")),
                DESCRIPTOR);

        assertInstanceOf(TargetVersion.Accept.class, verdict);
    }

    /** 老版本线（forge {@code [46,)} → 1.20）是更低的下限，可能仍兼容：不许拒。 */
    @Test
    void olderLoaderLineIsNotARefusal() {
        TargetVersion verdict = TargetVersion.decide(
                List.of(), "forge", List.of(new TargetVersion.LoaderVersion(DESCRIPTOR + "#loaderVersion", "[46,)")),
                DESCRIPTOR);

        assertInstanceOf(TargetVersion.Accept.class, verdict);
    }

    /** 两条证据都反推不出来：记观察（{@link TargetVersion.Undeclared}），不许猜一个版本号拒绝。 */
    @Test
    void unheardOfLoaderNumberIsAnObservationNotARefusal() {
        TargetVersion verdict = TargetVersion.decide(
                List.of(), "forge", loaderVersion("[34,)", "[41,)"), DESCRIPTOR);

        TargetVersion.Undeclared undeclared = assertInstanceOf(TargetVersion.Undeclared.class, verdict);
        assertTrue(undeclared.detail().contains("[34,)") || undeclared.detail().contains("[41,)"),
                "理由里要带上读到的原文，实际: " + undeclared.detail());
    }

    /** MC 区间语法坏掉时按 {@link TargetVersion.Unparseable} 拒，并把原文贴出来。 */
    @Test
    void brokenMinecraftRangeIsReportedWithRawText() {
        TargetVersion verdict = TargetVersion.decide(
                List.of("[garbage]"), "neoforge", loaderVersion("[1,)", "[47.1,)"), DESCRIPTOR);

        TargetVersion.Unparseable unparseable = assertInstanceOf(TargetVersion.Unparseable.class, verdict);
        assertEquals("[garbage]", unparseable.raw());
    }

    /**
     * 描述符读取：顶层 {@code minecraftVersion} 与加载器依赖行都要读得出来。
     *
     * <p>这一条钉的是「我们读到了」——读不到就会走到「判不了」。
     */
    @Test
    void descriptorReadsMinecraftVersionAndLoaderDependency() {
        String toml = String.join("\n",
                "modLoader = \"javafml\"",
                "loaderVersion = \"[1,)\"",
                "minecraftVersion = \"[1.20.1]\"",
                "",
                "[[mods]]",
                "modId = \"example\"",
                "",
                "[[dependencies.example]]",
                "modId = \"neoforge\"",
                "versionRange = \"[21.0.110-beta,)\"");

        assertEquals(Optional.of("[1.20.1]"), DescriptorVersion.minecraftRange(toml));
        assertEquals(Optional.of("[1,)"), DescriptorVersion.topLevelScalar(toml, "loaderVersion"),
                "顶层 loaderVersion 必须读得到");
        Optional<DescriptorVersion.Dependency> dependency = DescriptorVersion.loaderDependency(toml, "neoforge");
        assertTrue(dependency.isPresent(), "加载器依赖行必须读得到");
        assertEquals("[21.0.110-beta,)", dependency.get().versionRange());
    }

    /** 两条证据：顶层 {@code loaderVersion} 在前，加载器依赖行在后（与转换器支持的顺序一致）。 */
    private static List<TargetVersion.LoaderVersion> loaderVersion(String topLevel, String dependency) {
        return List.of(
                new TargetVersion.LoaderVersion(DESCRIPTOR + "#loaderVersion", topLevel),
                new TargetVersion.LoaderVersion(DESCRIPTOR + " 的依赖行 modId=\"neoforge\"", dependency));
    }
}
