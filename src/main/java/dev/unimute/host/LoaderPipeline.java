package dev.unimute.host;

import dev.unimute.convert.FabricConverter;
import dev.unimute.convert.NeoForgeConverter;
import dev.unimute.convert.SourceJar;
import dev.unimute.depend.NeoForgeModsToml;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.EntrypointArgumentPreflight;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 启动阶段的最小装配：制品 → UMIR → 对照宿主插槽预检 → 静态计划，或拒绝。
 *
 * <p>这一层只做编排：来源加载器按**制品内容**分派（含 {@code fabric.mod.json} 走 {@link FabricConverter}，
 * 含 {@code META-INF/neoforge.mods.toml} 走 {@link NeoForgeConverter}，两者都有即拒绝），
 * 插槽解析由宿主注册表负责（{@link JarInjectionTargetRegistry} 读宿主 jar 的类结构），
 * 冲突判定由 {@link MixinPreflight} 负责。判决只看条目内容，不看文件名或后缀。
 *
 * <p>预检分两步，顺序固定：先判每个入口点的参数能否被宿主提供（{@link EntrypointArgumentPreflight}
 * 对 {@link NeoForgeEntrypointArguments#declared()} 的能力声明），再判注入目标与冲突（{@link MixinPreflight}）。
 * 入口点参数这一步不允许「不知道怎么办」：要么每个参数类型都在宿主清单内，要么按
 * {@code ENTRYPOINT_ARGUMENT_UNSUPPORTED} 明确拒绝。
 *
 * <p>确定性：制品按文件名排序后依次处理，任一步拒绝即整体拒绝——不加载半套模组。
 */
public final class LoaderPipeline {

    static final String FABRIC_METADATA = "fabric.mod.json";
    static final String NEOFORGE_METADATA = NeoForgeModsToml.PATH;
    /** 旧 Forge（mods.toml）的元数据入口：目前没有转换器，必须按能力缺口拒绝而不是当成坏制品。 */
    static final String FORGE_METADATA = "META-INF/mods.toml";
    private static final String METADATA_SPEC = "fabric.mod.json 与 META-INF/neoforge.mods.toml（按内容二选一）";

    private final FabricConverter fabricConverter = new FabricConverter();
    private final NeoForgeConverter neoForgeConverter = new NeoForgeConverter();
    private final EntrypointArgumentPreflight entrypointArguments = new EntrypointArgumentPreflight();
    private final EntrypointArgumentProvider entrypointArgumentProvider = NeoForgeEntrypointArguments.declared();
    private final MixinPreflight preflight = new MixinPreflight();

    public sealed interface Verdict {
        /** 全部转换通过且预检通过；计划是确定性的静态计划。 */
        record Planned(List<String> modIds, MixinPreflight.Plan plan) implements Verdict {}

        /** 拒绝时给出全部拒绝记录（定序），不返回任何部分计划。 */
        record Refused(List<LoadRefusal> refusals) implements Verdict {

            public Refused {
                refusals = List.copyOf(refusals);
            }

            /**
             * 拒绝的固定口径统计：能力缺口（我们没实现/没索引）与真实的加载器缺陷、模组缺陷、冲突分开计数，
             * 缺口绝不并入 {@link RefusalTally.Bucket#LOADER_DEFECT}（CLS-005 的默认拒绝不是缺陷证据）。
             */
            public RefusalTally tally() {
                return RefusalTally.of(refusals);
            }
        }
    }

    public static Verdict loadAgainstHostJar(List<Path> modJars, Path hostJar) throws IOException {
        return new LoaderPipeline().load(modJars, JarInjectionTargetRegistry.fromHostJar(hostJar));
    }

    public Verdict load(List<Path> modJars, InjectionTargetRegistry host) throws IOException {
        if (modJars.isEmpty()) {
            throw new IllegalArgumentException("没有待加载的模组制品，拒绝在空集合上给出“通过”");
        }
        List<Path> ordered = new ArrayList<>(modJars);
        ordered.sort(Comparator.comparing(path -> path.getFileName().toString()));

        List<UmIr.Mod> mods = new ArrayList<>();
        for (Path path : ordered) {
            SourceJar jar = SourceJar.open(path);
            boolean fabric = jar.has(FABRIC_METADATA);
            boolean neoForge = jar.has(NEOFORGE_METADATA);
            boolean forge = jar.has(FORGE_METADATA);
            if (forge && !fabric && !neoForge) {
                return new Verdict.Refused(List.of(refuseUnsupportedSourceLoader(jar)));
            }
            if (fabric && neoForge) {
                return new Verdict.Refused(List.of(refuseAmbiguousMetadata(jar)));
            }
            if (!fabric && !neoForge) {
                return new Verdict.Refused(List.of(refuseMissingMetadata(jar)));
            }
            if (fabric) {
                FabricConverter.Outcome outcome = fabricConverter.convert(jar);
                if (outcome instanceof FabricConverter.Outcome.Refused refused) {
                    return new Verdict.Refused(List.of(refused.refusal()));
                }
                mods.add(((FabricConverter.Outcome.Converted) outcome).ir());
            } else {
                NeoForgeConverter.Outcome outcome = neoForgeConverter.convert(jar);
                if (outcome instanceof NeoForgeConverter.Outcome.Refused refused) {
                    return new Verdict.Refused(List.of(refused.refusal()));
                }
                mods.add(((NeoForgeConverter.Outcome.Converted) outcome).ir());
            }
        }

        EntrypointArgumentPreflight.Result arguments = entrypointArguments.check(mods, entrypointArgumentProvider);
        if (arguments instanceof EntrypointArgumentPreflight.Result.Refused refused) {
            return new Verdict.Refused(refused.refusals());
        }

        MixinPreflight.Result result = preflight.check(mods, host);
        if (result instanceof MixinPreflight.Result.Refused refused) {
            return new Verdict.Refused(refused.refusals());
        }
        List<String> modIds = mods.stream().map(mod -> mod.mod().id()).toList();
        return new Verdict.Planned(modIds, ((MixinPreflight.Result.Accepted) result).plan());
    }

    /**
     * 制品是合法的 Forge 模组（有 META-INF/mods.toml），但我们的转换器还没实现 Forge 分支。
     *
     * <p>这是加载器侧的能力缺口，不是模组缺陷：把 Forge 制品判成 MOD_DEFECT 会让拒绝率统计把"我们没做"
     * 记成"模组坏了"。码登记在 {@link dev.unimute.failure.CapabilityGapCodes}，因此统计里单独成桶。
     */
    private LoadRefusal refuseUnsupportedSourceLoader(SourceJar jar) {
        return Refusals.capabilityGap(
                "loader-pipeline",
                "来源加载器必须有对应转换器；没有转换器的加载器按能力缺口拒绝，不得判为模组缺陷",
                "CLS-006",
                dev.unimute.failure.CapabilityGapCodes.Code.SOURCE_LOADER_UNSUPPORTED.code(),
                jar.fileName(),
                "制品带有 " + FORGE_METADATA + "，是 Forge 模组，但 v1 只有 Fabric 与 NeoForge 两条转换路径；"
                        + "Forge 转换器尚未实现，属加载器能力缺口（不是模组缺陷），拒绝加载而不是当成无元数据制品");
    }

    /** 两份加载器元数据同时存在：按哪个转换都会丢掉另一份声明，不猜。 */
    private LoadRefusal refuseAmbiguousMetadata(SourceJar jar) {
        return Refusals.refuse(new FailureClassifier.Draft(
                "MOD_METADATA_AMBIGUOUS",
                jar.fileName(),
                "CLS-006",
                "制品同时包含 " + FABRIC_METADATA + " 与 " + NEOFORGE_METADATA
                        + "：两条转换路径都会把对方的声明当成不存在，无法在不猜测的前提下决定来源加载器",
                new Attribution.SingleModArtifact(
                        jar.fileName(), METADATA_SPEC, List.of(FABRIC_METADATA, NEOFORGE_METADATA))));
    }

    /** 一份加载器元数据都没有：没有任何可判定的来源加载器，拒绝在“看起来像模组”的制品上放行。 */
    private LoadRefusal refuseMissingMetadata(SourceJar jar) {
        return Refusals.refuse(new FailureClassifier.Draft(
                "MOD_METADATA_MISSING",
                jar.fileName(),
                "CLS-006",
                "制品既没有 " + FABRIC_METADATA + " 也没有 " + NEOFORGE_METADATA + "：在 " + jar.entryNames().size()
                        + " 个条目里没有找到任何可判定的来源加载器元数据（已找过的条目：" + FABRIC_METADATA
                        + "、" + NEOFORGE_METADATA + "）",
                new Attribution.SingleModArtifact(
                        jar.fileName(),
                        METADATA_SPEC,
                        List.of(FABRIC_METADATA + " (缺失)", NEOFORGE_METADATA + " (缺失)"))));
    }
}
