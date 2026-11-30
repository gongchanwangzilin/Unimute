package net.minecraftforge.common;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.ToolAction}。
 *
 * <p>一个「工具能做什么」的名字（{@code pickaxe}/{@code axe}/{@code shear}…）。上游按名字登记、
 * 按名字取，取到的必须是**同一个实例**——模组之间靠 {@code ==} 比它（参考身份语义那条）。
 *
 * <p>上游 javap 原文：{@code getActions()}、{@code get(String)}、{@code name()}、{@code toString()}。
 * 我们预登记原版那一组名字；未登记的名字按上游行为**告警并返回 {@code null}**（不是抛）——
 * 上游就是这么做的，改成抛会让「查询一个自己没登记的动作」从告警变成崩溃，而调用方按上游写的是可空判断。
 */
public final class ToolAction {

    private static final Map<String, ToolAction> REGISTRY = new LinkedHashMap<>();

    private static final List<String> VANILLA = List.of("pickaxe", "shovel", "axe", "shears", "hoe", "sword");

    static {
        for (String name : VANILLA) {
            REGISTRY.put(name, new ToolAction(name));
        }
    }

    private final String name;

    private ToolAction(String name) {
        this.name = name;
    }

    /** 已登记的全部动作（快照）。 */
    public static Collection<ToolAction> getActions() {
        return List.copyOf(REGISTRY.values());
    }

    /** 按名字取；未登记时告警并给 {@code null}（上游同）。 */
    public static ToolAction get(String name) {
        Objects.requireNonNull(name, "name");
        ToolAction action = REGISTRY.get(name);
        if (action == null) {
            System.out.println("tool-action unknown name=" + name + " known=" + REGISTRY.keySet()
                    + "（上游行为：告警并返回 null，调用方自己判空）");
        }
        return action;
    }

    /** 登记一个新名字（模组自己定义工具动作时用）；同一个名字永远是同一份实例。 */
    public static ToolAction register(String name) {
        Objects.requireNonNull(name, "name");
        return REGISTRY.computeIfAbsent(name, ToolAction::new);
    }

    public String name() {
        return name;
    }

    @Override
    public String toString() {
        return name;
    }
}
