package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.shims.ModInfoView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraftforge.forgespi.language.IConfigurable;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.VersionRange;
import org.junit.jupiter.api.Test;

/**
 * {@link IModInfo} 的垫片面：<b>签名按上游全声明</b>，能答真值的答真值，答不了的抛带码的
 * {@link UnsupportedOperationException}。
 *
 * <p>这条口径的理由在用例里也验：省略成员会让模组读到 {@code NoSuchMethodError: IModInfo.getConfig}
 * ——那行把责任指给模组；声明并抛得到的是 {@code MODINFO_UNIMPLEMENTED IModInfo#getConfig: …}，
 * 责任在我们、日志里能按码聚合。
 *
 * <p>上游成员表来源：{@code forgespi-7.0.1.jar} 的 {@code javap -p}（14 个方法 + {@code UNBOUNDED} 字段 +
 * 嵌套 {@code ModVersion} 接口的 8 个成员 + {@code Ordering}/{@code DependencySide} 两个枚举）。
 */
class IModInfoSurfaceTest {

    /** 上游 {@code IModInfo} 的 14 个方法（名 → 返回类型），逐条来自 {@code javap -p}。 */
    private static Map<String, Class<?>> upstreamMembers() {
        Map<String, Class<?>> members = new LinkedHashMap<>();
        members.put("getOwningFile", IModFileInfo.class);
        members.put("getModId", String.class);
        members.put("getDisplayName", String.class);
        members.put("getDescription", String.class);
        members.put("getVersion", ArtifactVersion.class);
        members.put("getDependencies", java.util.List.class);
        members.put("getForgeFeatures", java.util.List.class);
        members.put("getNamespace", String.class);
        members.put("getModProperties", java.util.Map.class);
        members.put("getUpdateURL", java.util.Optional.class);
        members.put("getModURL", java.util.Optional.class);
        members.put("getLogoFile", java.util.Optional.class);
        members.put("getLogoBlur", boolean.class);
        members.put("getConfig", IConfigurable.class);
        return members;
    }

    @Test
    void interfaceDeclaresEveryUpstreamMemberWithTheUpstreamReturnType() {
        assertTrue(IModInfo.class.isInterface(), "上游是 interface");
        Map<String, Class<?>> declared = new LinkedHashMap<>();
        for (Method method : IModInfo.class.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            assertEquals(0, method.getParameterCount(), "上游这 14 个成员都不吃参数: " + method.getName());
            declared.put(method.getName(), method.getReturnType());
        }
        assertEquals(new TreeSet<>(upstreamMembers().keySet()), new TreeSet<>(declared.keySet()),
                "少一个成员 = 模组那侧 NoSuchMethodError，归因会指向模组");
        for (Map.Entry<String, Class<?>> entry : upstreamMembers().entrySet()) {
            assertEquals(entry.getValue(), declared.get(entry.getKey()),
                    "返回类型必须与上游一致: " + entry.getKey());
        }
    }

    @Test
    void unboundedFieldIsPresentAndUnbounded() throws NoSuchFieldException {
        Field unbounded = IModInfo.class.getField("UNBOUNDED");
        assertTrue(Modifier.isStatic(unbounded.getModifiers()) && Modifier.isFinal(unbounded.getModifiers()),
                "上游是 public static final");
        assertEquals(VersionRange.class, unbounded.getType());
        assertFalse(((VersionRange) unboundedValue()).hasRestrictions(), "UNBOUNDED 不许带任何限制");
    }

    @Test
    void nestedModVersionAndEnumsKeepTheUpstreamShape() throws ClassNotFoundException {
        Class<?> modVersion = Class.forName("net.minecraftforge.forgespi.language.IModInfo$ModVersion");
        assertTrue(modVersion.isInterface(), "上游 ModVersion 是 interface");
        Set<String> members = new TreeSet<>();
        for (Method method : modVersion.getDeclaredMethods()) {
            members.add(method.getName() + "/" + method.getParameterCount());
        }
        Set<String> expected = new TreeSet<>(Set.of(
                "getModId/0", "getVersionRange/0", "isMandatory/0", "getOrdering/0", "getSide/0",
                "setOwner/1", "getOwner/0", "getReferralURL/0"));
        assertEquals(expected, members, "ModVersion 的 8 个成员一个都不能少");

        Class<?> ordering = Class.forName("net.minecraftforge.forgespi.language.IModInfo$Ordering");
        assertTrue(ordering.isEnum());
        assertEquals(Set.of("BEFORE", "AFTER", "NONE"), enumConstants(ordering));

        Class<?> side = Class.forName("net.minecraftforge.forgespi.language.IModInfo$DependencySide");
        assertTrue(side.isEnum());
        assertEquals(Set.of("CLIENT", "SERVER", "BOTH"), enumConstants(side));
    }

    @Test
    void answersTheFourThingsWeReallyKnow() {
        ModInfoView info = new ModInfoView("touhoulittlemaid", "Touhou Little Maid", "touhoulittlemaid",
                new DefaultArtifactVersion("1.5.3"), java.util.List.of());
        assertEquals("touhoulittlemaid", info.getModId());
        assertEquals("Touhou Little Maid", info.getDisplayName());
        assertEquals("touhoulittlemaid", info.getNamespace());
        assertEquals("1.5.3", info.getVersion().toString());
    }

    @Test
    void everythingElseThrowsWithItsOwnCodeAndMemberName() {
        ModInfoView info = new ModInfoView("maid", "Maid", "maid", new DefaultArtifactVersion("1.0"), java.util.List.of());
        assertUnimplemented(() -> info.getOwningFile(), "getOwningFile");
        assertUnimplemented(() -> info.getDescription(), "getDescription");
        assertUnimplemented(() -> info.getForgeFeatures(), "getForgeFeatures");
        assertUnimplemented(() -> info.getModProperties(), "getModProperties");
        assertUnimplemented(() -> info.getUpdateURL(), "getUpdateURL");
        assertUnimplemented(() -> info.getModURL(), "getModURL");
        assertUnimplemented(() -> info.getLogoFile(), "getLogoFile");
        assertUnimplemented(() -> info.getLogoBlur(), "getLogoBlur");
        assertUnimplemented(() -> info.getConfig(), "getConfig");
    }

    @Test
    void dependenciesAreRealValuesFromTheConversionProduct() {
        ModInfoView info = new ModInfoView("meadow", "Meadow", "meadow",
                new DefaultArtifactVersion("1.3.0"), java.util.List.of(
                        new ModVersionViewForTest("minecraft", "[1.20.1,1.21)", true),
                        new ModVersionViewForTest("forge", "[47,)", false)));
        java.util.List<? extends IModInfo.ModVersion> dependencies = info.getDependencies();
        assertEquals(2, dependencies.size(), "依赖表是转换产物的真值，不是空的");
        assertEquals("minecraft", dependencies.get(0).getModId());
        assertTrue(dependencies.get(0).isMandatory(), "REQUIRED 就是强制依赖");
        assertFalse(dependencies.get(1).isMandatory(), "非 REQUIRED 不强制");
        assertSame(info, dependencies.get(0).getOwner(), "每条依赖的 owner 必须是这个模组本身");
        assertTrue(dependencies.get(0).getVersionRange().containsVersion(new DefaultArtifactVersion("1.20.4")));
        assertFalse(dependencies.get(0).getVersionRange().containsVersion(new DefaultArtifactVersion("1.21")));
    }

    /** 只为这条用例存在的最小依赖：本用例验证的是 getDependencies 的真值与 owner，不验依赖自身的抛出面。 */
    private static final class ModVersionViewForTest implements IModInfo.ModVersion {
        private final String modId;
        private final String spec;
        private final boolean mandatory;
        private IModInfo owner;

        ModVersionViewForTest(String modId, String spec, boolean mandatory) {
            this.modId = modId;
            this.spec = spec;
            this.mandatory = mandatory;
        }

        @Override
        public String getModId() {
            return modId;
        }

        @Override
        public VersionRange getVersionRange() {
            try {
                return VersionRange.createFromVersionSpec(spec);
            } catch (org.apache.maven.artifact.versioning.InvalidVersionSpecificationException failure) {
                throw new IllegalStateException(failure);
            }
        }

        @Override
        public boolean isMandatory() {
            return mandatory;
        }

        @Override
        public IModInfo.Ordering getOrdering() {
            return IModInfo.Ordering.NONE;
        }

        @Override
        public IModInfo.DependencySide getSide() {
            return IModInfo.DependencySide.BOTH;
        }

        @Override
        public void setOwner(IModInfo owner) {
            this.owner = owner;
        }

        @Override
        public IModInfo getOwner() {
            return owner;
        }

        @Override
        public java.util.Optional<java.net.URL> getReferralURL() {
            return java.util.Optional.empty();
        }
    }

    private static void assertUnimplemented(Runnable call, String member) {
        UnsupportedOperationException failure = assertThrows(UnsupportedOperationException.class, call::run);
        assertNotNull(failure.getMessage());
        assertTrue(failure.getMessage().startsWith(dev.unimute.failure.LedgerCodes.MODINFO_UNIMPLEMENTED),
                "必须带登记过的那条码，便于按码聚合: " + failure.getMessage());
        assertTrue(failure.getMessage().contains("IModInfo#" + member), "要点名哪个成员: " + failure.getMessage());
        assertTrue(failure.getMessage().contains("：") || failure.getMessage().contains(": "),
                "要写清缺哪类元数据: " + failure.getMessage());
    }

    private static Object unboundedValue() {
        try {
            return IModInfo.class.getField("UNBOUNDED").get(null);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("读不到 IModInfo.UNBOUNDED", failure);
        }
    }

    private static Set<String> enumConstants(Class<?> type) {
        Set<String> names = new TreeSet<>();
        for (Object constant : type.getEnumConstants()) {
            names.add(((Enum<?>) constant).name());
        }
        return names;
    }

    @Test
    void displayVersionIsMavenSemantic() {
        ModInfoView info = new ModInfoView("mod", "Mod", "mod", new DefaultArtifactVersion("2.0.1-beta"), java.util.List.of());
        ArtifactVersion version = info.getVersion();
        assertEquals("2.0.1-beta", version.toString());
        assertEquals(0, version.compareTo(new DefaultArtifactVersion("2.0.1-beta")),
                "版本比较必须与 maven 语义一致（模组用 getVersion() 比大小）");
    }
}
