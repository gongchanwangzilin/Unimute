package dev.unimute.adapt.client;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 客户端侧注册点白名单：本适配层只承认这两类 Fabric 客户端 API 的注册形态，
 * 以及每个注册点下允许的规范化锚点（资源类型 / tick 阶段）。
 *
 * <p>白名单之外的注册点与锚点一律走 {@link ClientRule#HOOK} / {@link ClientRule#POINT} 的
 * 未映射结果，不扩白名单、不静默跳过。锚点保留 Fabric 常量名（{@code CLIENT_RESOURCES}、
 * {@code END_CLIENT_TICK}），因为它们已经是稳定且唯一的规范化形式；映射表按常量名排序构建，
 * 保证查找与遍历顺序无关。
 */
public enum ClientHook {
    RESOURCE_RELOAD(
            "resource_reload",
            "ResourceManagerHelper.get(<ResourceType>).registerReloadListener(<listener>)",
            List.of("CLIENT_RESOURCES")),
    TICK("tick", "ClientTickEvents.<PHASE>.register(<listener>)", List.of("END_CLIENT_TICK", "START_CLIENT_TICK"));

    private static final Map<String, ClientHook> BY_KEY = buildByKey();

    private final String key;
    private final String declarationShape;
    private final List<String> points;

    ClientHook(String key, String declarationShape, List<String> points) {
        this.key = key;
        this.declarationShape = declarationShape;
        this.points = List.copyOf(points);
    }

    /** 规范化注册点名称，例如 {@code resource_reload}。 */
    public String key() {
        return key;
    }

    /** 该注册点在 Fabric 侧的声明形态，用于未映射理由。 */
    public String declarationShape() {
        return declarationShape;
    }

    /** 该注册点允许的锚点常量，按字典序排列。 */
    public List<String> points() {
        return points;
    }

    public boolean supportsPoint(String point) {
        return points.contains(point);
    }

    /** 注册点名称 → 注册点种类。白名单外的名称不在映射里。 */
    public static Map<String, ClientHook> byKey() {
        return BY_KEY;
    }

    private static Map<String, ClientHook> buildByKey() {
        Map<String, ClientHook> byKey = new TreeMap<>();
        for (ClientHook hook : values()) {
            byKey.put(hook.key, hook);
        }
        return Collections.unmodifiableMap(byKey);
    }
}
