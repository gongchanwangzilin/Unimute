package dev.unimute.host;

import dev.unimute.convert.FabricConverter;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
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
 * <p>这一层只做编排，不含任何加载器逻辑之外的东西：转换由 {@link FabricConverter} 负责，
 * 插槽解析由宿主注册表负责（{@link JarInjectionTargetRegistry} 读宿主 jar 的类结构），
 * 冲突判定由 {@link MixinPreflight} 负责。
 *
 * <p>确定性：制品按文件名排序后依次处理，任一步拒绝即整体拒绝——不加载半套模组。
 */
public final class LoaderPipeline {

    private final FabricConverter converter = new FabricConverter();
    private final MixinPreflight preflight = new MixinPreflight();

    public sealed interface Verdict {
        /** 全部转换通过且预检通过；计划是确定性的静态计划。 */
        record Planned(List<String> modIds, MixinPreflight.Plan plan) implements Verdict {}

        /** 拒绝时给出全部拒绝记录（定序），不返回任何部分计划。 */
        record Refused(List<LoadRefusal> refusals) implements Verdict {}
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
        for (Path jar : ordered) {
            FabricConverter.Outcome outcome = converter.convert(jar);
            if (outcome instanceof FabricConverter.Outcome.Refused refused) {
                return new Verdict.Refused(List.of(refused.refusal()));
            }
            mods.add(((FabricConverter.Outcome.Converted) outcome).ir());
        }

        MixinPreflight.Result result = preflight.check(mods, host);
        if (result instanceof MixinPreflight.Result.Refused refused) {
            return new Verdict.Refused(refused.refusals());
        }
        List<String> modIds = mods.stream().map(mod -> mod.mod().id()).toList();
        return new Verdict.Planned(modIds, ((MixinPreflight.Result.Accepted) result).plan());
    }
}
