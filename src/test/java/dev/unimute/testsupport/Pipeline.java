package dev.unimute.testsupport;

import dev.unimute.convert.FabricConverter;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 加载器主流水线的测试替身：转换 → 预检，任一步拒绝即返回拒绝记录。
 * 契约测试走这条路径，而不是直接构造结论，避免“测试通过但流水线不成立”。
 */
public final class Pipeline {

    private Pipeline() {}

    public sealed interface Verdict {
        record Accepted(List<UmIr.Mod> mods, MixinPreflight.Plan plan) implements Verdict {}

        record Refused(LoadRefusal refusal) implements Verdict {}
    }

    public static Verdict convertAndPreflight(Path jar, InjectionTargetRegistry registry) throws IOException {
        return convertAndPreflight(List.of(jar), registry);
    }

    public static Verdict convertAndPreflight(List<Path> jars, InjectionTargetRegistry registry) throws IOException {
        FabricConverter converter = new FabricConverter();
        List<UmIr.Mod> mods = new ArrayList<>();
        for (Path jar : jars) {
            FabricConverter.Outcome outcome = converter.convert(jar);
            if (outcome instanceof FabricConverter.Outcome.Refused refused) {
                return new Verdict.Refused(refused.refusal());
            }
            mods.add(((FabricConverter.Outcome.Converted) outcome).ir());
        }
        MixinPreflight.Result result = new MixinPreflight().check(mods, registry);
        if (result instanceof MixinPreflight.Result.Refused refused) {
            return new Verdict.Refused(refused.refusals().get(0));
        }
        return new Verdict.Accepted(List.copyOf(mods), ((MixinPreflight.Result.Accepted) result).plan());
    }

    public static LoadRefusal refusalOf(Verdict verdict) {
        if (verdict instanceof Verdict.Refused refused) {
            return refused.refusal();
        }
        throw new AssertionError("期望被拒绝，实际被接受: " + verdict);
    }
}
