package dev.unimute.testsupport;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.Refusals;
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
        return mod(modId, targets, true);
    }

    public static UmIr.Mod mod(String modId, List<UmIr.InjectionTarget> targets, boolean required) {
        return mod(modId, targets, required, UmIr.Side.BOTH);
    }

    public static UmIr.Mod mod(
            String modId, List<UmIr.InjectionTarget> targets, boolean required, UmIr.Side side) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                side,
                new UmIr.Artifact(modId + ".jar", "0".repeat(64), 128L),
                new UmIr.Identity(modId, "1.0.0", null),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        modId + ".mixins.json",
                        modId + ".mixins.json",
                        "com.example.mixin",
                        required,
                        List.of(),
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

    /** 按 "类#成员" 键解析的宿主插槽注册表；未登记的插槽给出与真实注册表同形态的成员缺失拒绝。 */
    public static InjectionTargetRegistry registryContaining(Set<String> slots) {
        return registryContaining(slots, UmIr.Side.BOTH);
    }

    /** 同上，但声明宿主的侧别——侧别判定只读这个声明，不看注册表里恰好有哪些类。 */
    public static InjectionTargetRegistry registryContaining(Set<String> slots, UmIr.Side hostSide) {
        Set<String> resolved = new TreeSet<>(slots);
        return new InjectionTargetRegistry() {
            @Override
            public UmIr.Side hostSide() {
                return hostSide;
            }

            @Override
            public Resolution resolve(String targetClass, String member) {
                String slot = targetClass + "#" + member;
                if (resolved.contains(slot)) {
                    return new Resolution.Resolved(targetClass, member, targetClass);
                }
                return new Resolution.Unresolved(Refusals.capabilityGap(
                        "mixin-preflight",
                        "夹具注册表：只有显式登记的插槽可解析",
                        "CLS-005",
                        CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
                        slot,
                        "夹具注册表未登记插槽 " + slot + "，无法解析该注入目标"));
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
