package net.minecraftforge.common.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 能力族容器（{@code CapabilityProvider} / {@code ICapabilityProviderImpl}）的垫片面判据。
 *
 * <p>上游客体：{@code forge-1.20.1-47.4.28-universal.jar}，sha256
 * {@code 9a6e4341cb5fc92ac6efdea4a9bc7e83cdec75c0f996f9af376c58af7ea7bf97}，成员表与描述符取自
 * {@code javap -p -s}。
 *
 * <p><b>键是「名字 + 描述符」，不是「名字 + 形参个数」。</b>后者会把上游 `areCapsCompatible` 的两个重载
 * （一个收 {@code CapabilityProvider}、一个收 {@code CapabilityDispatcher}）塌成同一个键，缺口就看不见了——
 * 那是判据上的洞，不是可接受的近似。
 *
 * <p>描述符里唯一被抹平的是 **MC 类型**：上游写 {@code net.minecraft.core.Direction}，我们运行期是
 * {@code net.minecraft.class_2350}，逐字比必然不同源。所以两侧都把 {@code net.minecraft.*}（不含
 * {@code net.minecraftforge.*}）折成 {@code net.minecraft.<mc>}。代价是「只有 MC 类型不同的两个重载」
 * 也会塌在一起——本族没有这种形态，且 Forge 侧的类型（{@code CapabilityProvider}/{@code CapabilityDispatcher}/
 * {@code Supplier}/{@code ICapabilityProvider}）全部保留，正是我们要区分的那些。
 */
class CapabilitySurfaceTest {

    private static final String UPSTREAM_JAR =
            "forge-1.20.1-47.4.28-universal.jar sha256=9a6e4341cb5fc92ac6efdea4a9bc7e83cdec75c0f996f9af376c58af7ea7bf97";

    /** 上游 {@code CapabilityProvider} 的非 private 成员（名字 + 描述符）。 */
    private static final Set<String> UPSTREAM_PROVIDER = names(
            "CapabilityProvider(java.lang.Class)V"
            + " CapabilityProvider(java.lang.Class,boolean)V"
            + " gatherCapabilities()void"
            + " gatherCapabilities(net.minecraftforge.common.capabilities.ICapabilityProvider)void"
            + " gatherCapabilities(java.util.function.Supplier)void"
            + " getProvider()net.minecraftforge.common.capabilities.ICapabilityProviderImpl"
            + " getCapabilities()net.minecraftforge.common.capabilities.CapabilityDispatcher"
            + " areCapsCompatible(net.minecraftforge.common.capabilities.CapabilityProvider)boolean"
            + " areCapsCompatible(net.minecraftforge.common.capabilities.CapabilityDispatcher)boolean"
            + " serializeCaps()net.minecraft.<mc>"
            + " deserializeCaps(net.minecraft.<mc>)void"
            + " invalidateCaps()void"
            + " reviveCaps()void"
            + " getCapability(net.minecraftforge.common.capabilities.Capability,net.minecraft.<mc>)"
            + "net.minecraftforge.common.util.LazyOptional");

    /** 已知缺口：全部属于 `CapabilityDispatcher` 那条线。 */
    private static final Set<String> KNOWN_ABSENT_PROVIDER = names(
            // (Class, boolean)：lazy 收集开关，依赖 Dispatcher 的延迟路径
            "CapabilityProvider(java.lang.Class,boolean)V"
            // getProvider()：上游返回容器自身的 provider 视图，换 Dispatcher 之后才有意义
            + " getProvider()net.minecraftforge.common.capabilities.ICapabilityProviderImpl"
            // getCapabilities()：直接给出 Dispatcher
            + " getCapabilities()net.minecraftforge.common.capabilities.CapabilityDispatcher"
            // areCapsCompatible(CapabilityDispatcher)：同一族的另一半
            + " areCapsCompatible(net.minecraftforge.common.capabilities.CapabilityDispatcher)boolean");

    /** 我们比上游多出来的成员。 */
    private static final Set<String> EXTRA_PROVIDER = names(
            // 无参构造器：原版类的 super() 指向 Object，换 super_class 之后必须有无参形态
            "CapabilityProvider()V"
            // 两个 protected 转发成员：给实现了 ICapabilitySerializable 的提供者做转发
            + " serializeInto(net.minecraft.<mc>)net.minecraft.<mc> deserializeFrom(net.minecraft.<mc>)void");

    /** 上游 {@code ICapabilityProviderImpl} 的成员。 */
    private static final Set<String> UPSTREAM_IMPL = names(
            "areCapsCompatible(net.minecraftforge.common.capabilities.CapabilityProvider)boolean"
            + " areCapsCompatible(net.minecraftforge.common.capabilities.CapabilityDispatcher)boolean"
            + " invalidateCaps()void"
            + " reviveCaps()void");

    private static final Set<String> KNOWN_ABSENT_IMPL = names(
            "areCapsCompatible(net.minecraftforge.common.capabilities.CapabilityDispatcher)boolean");

    @Test
    void providerSurfaceIsUpstreamMinusWhitelistPlusExtras() {
        assertEquals(union(UPSTREAM_PROVIDER, EXTRA_PROVIDER),
                union(surface(CapabilityProvider.class), KNOWN_ABSENT_PROVIDER),
                "CapabilityProvider 的成员表与上游不一致。依据：" + UPSTREAM_JAR);
    }

    @Test
    void implSurfaceIsUpstreamMinusWhitelist() {
        assertEquals(UPSTREAM_IMPL, union(surface(ICapabilityProviderImpl.class), KNOWN_ABSENT_IMPL),
                "ICapabilityProviderImpl 的成员表与上游不一致。依据：" + UPSTREAM_JAR);
    }

    @Test
    void whitelistsOnlyNameUpstreamMembers() {
        assertEquals(Set.of(), difference(KNOWN_ABSENT_PROVIDER, UPSTREAM_PROVIDER),
                "CapabilityProvider 白名单里出现了上游根本没有的成员");
        assertEquals(Set.of(), difference(KNOWN_ABSENT_IMPL, UPSTREAM_IMPL),
                "ICapabilityProviderImpl 白名单里出现了上游根本没有的成员");
    }

    @Test
    void extrasAreNotUpstreamMembers() {
        assertEquals(Set.of(), intersection(EXTRA_PROVIDER, UPSTREAM_PROVIDER),
                "额外名单里出现了上游本来就有的成员——那应当进公开面，不是额外名单");
    }

    /** 非 private 成员的「名字 + 描述符」键；跳过合成成员（lambda 体）与私有助手。 */
    private static Set<String> surface(Class<?> type) {
        Set<String> keys = new TreeSet<>();
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            if (!Modifier.isPrivate(ctor.getModifiers()) && !ctor.isSynthetic()) {
                keys.add(simpleName(type) + parameters(ctor.getParameterTypes()) + "V");
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (!Modifier.isPrivate(method.getModifiers()) && !method.isSynthetic() && !method.isBridge()) {
                keys.add(method.getName() + parameters(method.getParameterTypes())
                        + erased(method.getReturnType()));
            }
        }
        return keys;
    }

    private static String parameters(Class<?>[] types) {
        StringBuilder text = new StringBuilder("(");
        for (int i = 0; i < types.length; i++) {
            if (i > 0) {
                text.append(',');
            }
            text.append(erased(types[i]));
        }
        return text.append(')').toString();
    }

    /** MC 类型两侧不同源（mojmap 对 intermediary），统一折成占位符；Forge 侧的类型原样保留。 */
    private static String erased(Class<?> type) {
        String name = type.getName();
        if (!name.startsWith("net.minecraftforge.") && name.startsWith("net.minecraft.")) {
            return "net.minecraft.<mc>";
        }
        return name;
    }

    private static String simpleName(Class<?> type) {
        String name = type.getSimpleName();
        return name.isEmpty() ? type.getEnclosingClass().getSimpleName() : name;
    }

    private static Set<String> union(Set<String> left, Set<String> right) {
        Set<String> both = new TreeSet<>(left);
        both.addAll(right);
        return both;
    }

    private static Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> only = new TreeSet<>(left);
        only.removeAll(right);
        return only;
    }

    private static Set<String> intersection(Set<String> left, Set<String> right) {
        Set<String> both = new TreeSet<>(left);
        both.retainAll(right);
        return both;
    }

    private static Set<String> names(String spaceSeparated) {
        Set<String> keys = new TreeSet<>();
        for (String token : spaceSeparated.trim().split("\\s+")) {
            if (!token.isEmpty()) {
                keys.add(token);
            }
        }
        return keys;
    }
}
