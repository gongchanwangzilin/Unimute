package dev.unimute.testsupport;

import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 单元级 IR 与注册表构造器：让预检、定责测试不必经过完整转换链路。 */
public final class IrFixtures {

    private IrFixtures() {}

    public static final String MINECRAFT = "net.minecraft.client.MinecraftClient";
    public static final String TICK = "tick()V";

    public static UmIr.Mod mod(String modId, List<UmIr.InjectionTarget> targets) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                new UmIr.Artifact(modId + ".jar", "0".repeat(64), 128L),
                new UmIr.Identity(modId, "1.0.0", null),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        modId + ".mixins.json",
                        modId + ".mixins.json",
                        "com.example.mixin",
                        List.of(new UmIr.MixinClass(
                                "com.example.mixin." + modId + "Mixin",
                                "com/example/mixin/" + modId + "Mixin.class",
                                targets,
                                new UmIr.Origin("FABRIC", modId + ".mixins.json", "/mixins/0"))),
                        new UmIr.Origin("FABRIC", modId + ".mixins.json", "/mixins/0"))),
                List.of(),
                List.of());
    }

    public static UmIr.InjectionTarget target(String targetClass, String member, UmIr.InjectionStrategy strategy) {
        return new UmIr.InjectionTarget(
                targetClass, member, strategy, new UmIr.Origin("FABRIC", "class#member", "#" + member));
    }

    public static UmIr.InjectionTarget overwriteTick() {
        return target(MINECRAFT, TICK, UmIr.InjectionStrategy.OVERWRITE);
    }

    /** 按 "类#成员" 键解析的宿主插槽注册表。 */
    public static InjectionTargetRegistry registryContaining(Set<String> slots) {
        Set<String> resolved = new TreeSet<>(slots);
        return new InjectionTargetRegistry() {
            @Override
            public boolean resolves(String targetClass, String member) {
                return resolved.contains(targetClass + "#" + member);
            }
        };
    }

    public static Set<String> slot(String targetClass, String member) {
        return Set.of(targetClass + "#" + member);
    }

    public static List<UmIr.Mod> twoConflictingMods() {
        Map<String, List<UmIr.InjectionTarget>> mods = new LinkedHashMap<>();
        mods.put("modalpha", List.of(overwriteTick()));
        mods.put("modbeta", List.of(overwriteTick()));
        List<UmIr.Mod> list = new ArrayList<>();
        mods.forEach((id, targets) -> list.add(mod(id, targets)));
        return list;
    }
}
