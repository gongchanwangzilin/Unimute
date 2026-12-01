package net.minecraftforge.common.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 能力族的垫片面判据：容器（{@code CapabilityProvider} / {@code ICapabilityProviderImpl}）的成员表
 * 必须**恰好是上游成员表减已知缺口、加已登记的额外成员**。
 *
 * <p>上游客体：{@code forge-1.20.1-47.4.28-universal.jar}，sha256
 * {@code 9a6e4341cb5fc92ac6efdea4a9bc7e83cdec75c0f996f9af376c58af7ea7bf97}，由
 * {@code javap -p} 取出成员。键用「成员名/形参个数」——同名的重载在这个粒度上合并成同一个键，
 * 那正是我们要的：判据管的是「这个名字和这个形状在不在」，不是具体形参类型（形参里的 MC 类型
 * 在我们这边是 intermediary 名，逐字比对必然不同源）。
 *
 * <p>两边都要判，理由同 {@code ForgeRegistriesSurfaceTest}：
 * <ul>
 *   <li><b>缺</b>：上游有、我们没有，且没进白名单 —— 模组链接到这个成员时 {@code NoSuchMethodError}。</li>
 *   <li><b>多</b>：我们声明了上游没有的成员，且没进额外名单 —— 垫片公开面与上游拉开，同一个能力出现两个入口。</li>
 * </ul>
 *
 * <p><b>白名单（已知缺口）</b>——全是 {@code CapabilityDispatcher} 那条线：上游把「有哪些能力、谁提供、
 * 怎么合并」折进那个类，它属于能力登记与派发那条线，尚未落地。四个缺口各自的后果写在注释里；
 * 那条线落地后白名单必须清零。
 *
 * <p><b>额外名单</b>——我们比上游多出来的两个 protected 转发成员（{@code serializeInto}/{@code deserializeFrom}）
 * 与无参构造器。无参构造器是必需的：原版类的 {@code super(...)} 指向 {@code Object}，我们靠换
 * {@code super_class} 让它继承容器，没有补丁面去改那句调用，所以只能有无参形态。
 */
class CapabilitySurfaceTest {

    private static final String UPSTREAM_JAR =
            "forge-1.20.1-47.4.28-universal.jar sha256=9a6e4341cb5fc92ac6efdea4a9bc7e83cdec75c0f996f9af376c58af7ea7bf97";

    /** 上游 {@code CapabilityProvider} 的非 private 成员。 */
    private static final Set<String> UPSTREAM_PROVIDER = names(
            "CapabilityProvider/1 CapabilityProvider/2 gatherCapabilities/0 gatherCapabilities/1"
                    + " getProvider/0 getCapabilities/0 areCapsCompatible/1 serializeCaps/0"
                    + " deserializeCaps/1 invalidateCaps/0 reviveCaps/0 getCapability/2");

    /** 已知缺口：`CapabilityDispatcher` 那条线。四个名字各自对应一个上游成员。 */
    private static final Set<String> KNOWN_ABSENT_PROVIDER = names(
            // (Class, boolean)：lazy 模式开关，依赖 CapabilityDispatcher 的延迟收集
            "CapabilityProvider/2 "
            // getProvider()：上游返回容器自身的 provider 视图，容器换 Dispatcher 之后才有意义
            + "getProvider/0 "
            // getCapabilities()：直接给出 Dispatcher
            + "getCapabilities/0");

    /** 我们比上游多出来的成员（上游没有，但我们需要）。 */
    private static final Set<String> EXTRA_PROVIDER = names(
            // 无参构造器：原版类的 super() 指向 Object，换 super_class 之后必须有无参形态
            "CapabilityProvider/0 "
            // 两个 protected 转发成员：给实现了 ICapabilitySerializable 的提供者做转发
            + "serializeInto/1 deserializeFrom/1");

    private static final Set<String> UPSTREAM_IMPL = names(
            "areCapsCompatible/1 invalidateCaps/0 reviveCaps/0");

    @Test
    void providerSurfaceIsUpstreamMinusWhitelistPlusExtras() {
        assertEquals(union(UPSTREAM_PROVIDER, EXTRA_PROVIDER),
                union(surface(CapabilityProvider.class, Set.of("attached")), KNOWN_ABSENT_PROVIDER),
                "CapabilityProvider 的成员表与上游不一致。依据：" + UPSTREAM_JAR);
    }

    /**
     * 上游 {@code ICapabilityProviderImpl} 有**两个** {@code areCapsCompatible/1}
     * （分别收 {@code CapabilityProvider} 与 {@code CapabilityDispatcher}），我们只有一个。
     * 在「名字/形参个数」这个粒度上两者是同一个键，**判据看不见这个缺口**——所以它不进白名单
     * （进了就成了「白名单点名一个我们其实有的成员」），而是把差异写在 {@code ICapabilityProviderImpl}
     * 的 javadoc 里，与 {@code CapabilityProvider} 白名单里的 {@code CapabilityDispatcher} 同族，
     * 等那条线落地时两处合成一份判据。
     */
    @Test
    void implSurfaceIsUpstreamMinusWhitelist() {
        assertEquals(UPSTREAM_IMPL, surface(ICapabilityProviderImpl.class, Set.of()),
                "ICapabilityProviderImpl 的成员表与上游不一致。依据：" + UPSTREAM_JAR);
    }

    @Test
    void whitelistsOnlyNameUpstreamMembers() {
        Set<String> stray = new TreeSet<>(KNOWN_ABSENT_PROVIDER);
        stray.removeAll(UPSTREAM_PROVIDER);
        assertEquals(Set.of(), stray, "白名单里出现了上游根本没有的成员：" + stray);
    }

    /** 非 private 的成员：构造器 + 方法，键为「名字/形参个数」，跳过合成成员（lambda 体）。 */
    private static Set<String> surface(Class<?> type, Set<String> ignored) {
        Set<String> keys = new TreeSet<>();
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            if (!Modifier.isPrivate(ctor.getModifiers()) && !ctor.isSynthetic()) {
                keys.add(simpleName(type) + "/" + ctor.getParameterCount());
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (!Modifier.isPrivate(method.getModifiers()) && !method.isSynthetic()
                    && !method.isBridge() && !ignored.contains(method.getName())) {
                keys.add(method.getName() + "/" + method.getParameterCount());
            }
        }
        return keys;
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
