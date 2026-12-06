package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 两个读取方对同一件制品的视野：转换期先判「混合类不在制品里」，宿主期再判「条目读不出来」。
 *
 * <p><b>进入条件（先写死，再断言）</b>：{@code InjectionWiring:336-341} 里，
 * {@code bytesOf(mixin.classEntry())} 为空的唯一含义是「**这几个层里没有这个条目**」——
 * {@code ArtifactSources#readEntry}（{@code :228-240}）读到 IO 错是抛，不吞成空。
 * 所以这一格不是「我们读不出来」，是「条目真的不在」。
 *
 * <p><b>为什么它在产品路上通常走不到</b>：同一个条件转换期已经先拒了
 * （{@code FabricConverter:1557} / {@code ForgeConverter:1429} / {@code NeoForgeConverter:1119}
 * 在 {@code !jar.has(classEntry)} 时抛 {@code MOD_DEFECT/MIXIN_CLASS_ABSENT}），
 * 一件缺混合类的制品到不了 {@code Planned}，{@code InjectionWiring#apply}
 * （产品唯一调用点 {@code LoaderMain:1284} 与 {@code HostLauncher:330}，都在转换与预检之后）看不到它。
 *
 * <p>剩下唯一能触发它的形态是「两个读取方视野分叉」——转换器读 {@code SourceJar}，宿主读
 * {@code ArtifactSources} 的分层视图，同一个类一边看得见、一边看不见。那种分叉是我们自己的
 * （所以本码归 {@code LOADER_DEBT}，见 {@code CodeLabels:564}），但**造这份素材要改夹具栈，本轮没做**：
 * 这一档按已知边界记，理由是「宿主与转换两个读取方对同一份字节的视野一致性我们还没造出素材来证」。
 *
 * <p>于是这里各钉一件事：第一条验**判据本身**（直调 {@code InjectionWiring#apply}，就是
 * {@code LoaderMain:1284} 调的那一个，不是便捷镜像），不主张产品路径能走到它；
 * 第二条验**先后次序**（同一份制品走 {@code LoaderPipeline#load}，转换期先拒，且宿主那一枚码一条都不许出现）。
 */
class MixinClassBytesAbsentTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";
    private static final String CONFIG_ID = "examplemod.mixins.json";
    private static final String MIXIN_CLASS = "com.example.mixin.ExampleMixin";
    private static final String MIXIN_ENTRY = "com/example/mixin/ExampleMixin.class";

    /** A：判据本身——声明了混合类、层里没有那个条目时，缺口码是登记表里的那一枚，且 detail 点名类与配置。 */
    @Test
    void bytesAbsentIsReportedAsTheRegisteredGapWithClassAndConfig(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.fabricModMissingMixinClass(directory.resolve("mods"));
        String fileName = jar.getFileName().toString();
        UmIr.Origin origin = new UmIr.Origin("FABRIC", MIXIN_ENTRY, "/mixins/0");
        UmIr.Mod mod = new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(fileName, dev.unimute.host.arbitration.DisabledMods.sha256Of(jar), Files.size(jar),
                        List.of()),
                new UmIr.Identity("examplemod", "1.0.0", null),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        CONFIG_ID, CONFIG_ID, "com.example.mixin", true, List.of(),
                        List.of(new UmIr.MixinClass(MIXIN_CLASS, MIXIN_ENTRY, List.of(), origin)),
                        origin)),
                List.of(),
                List.of(),
                List.of());

        InjectionWiring.Applied applied = InjectionWiring.apply(List.of(mod), Map.of(fileName, jar), Map.of());

        List<HostRunner.Gap> gaps = applied.gaps().stream()
                .filter(gap -> gap.code().equals(CapabilityGapCodes.Code.MIXIN_CLASS_BYTES_ABSENT.code()))
                .toList();
        assertEquals(1, gaps.size(), "缺条目要落一行缺口，不许静默跳过: " + applied.gaps());
        assertEquals("examplemod", gaps.get(0).modId(), "缺口要归到具体制品: " + gaps.get(0).line());
        assertTrue(gaps.get(0).declaration().contains(MIXIN_CLASS),
                "detail 要点名是哪个混合类: " + gaps.get(0).line());
        assertTrue(gaps.get(0).declaration().contains(CONFIG_ID),
                "detail 要点名是哪份配置声明了它: " + gaps.get(0).line());
    }

    /** B：先后次序——同一份制品走产品入口 {@code load}，转换期先拒，宿主那一枚码一条都不许出现。 */
    @Test
    void conversionRefusesTheSameArtifactFirstSoTheHostGapNeverFires(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path jar = ModJarBuilder.fabricModMissingMixinClass(directory.resolve("mods"));

        LoaderPipeline.Verdict verdict =
                new LoaderPipeline().load(List.of(jar), JarInjectionTargetRegistry.fromHostJar(host));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, verdict, () -> "转换期该先拒，而不是走到宿主期: " + verdict);
        assertTrue(
                refused.refusals().stream().anyMatch(refusal -> refusal.code().equals("MIXIN_CLASS_ABSENT")),
                "同一件事的结局码是转换期的 MIXIN_CLASS_ABSENT: " + refused.refusals());
        assertTrue(
                refused.refusals().stream()
                        .noneMatch(refusal -> refusal.code()
                                .equals(CapabilityGapCodes.Code.MIXIN_CLASS_BYTES_ABSENT.code())),
                "同一件事不许有第二个结局：宿主那一枚码不许在这条路上出现: " + refused.refusals());
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
