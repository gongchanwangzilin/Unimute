package net.minecraftforge.fml.loading;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cpw.mods.modlauncher.api.INameMappingService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.fml.util.thread.EffectiveSide;
import net.minecraftforge.fml.util.thread.SidedThreadGroups;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Forge 加载期垫片的最小行为用例（每一条都在验「模组会按它分支」的那一半语义，不是验「能加载」）。
 */
class ForgeFmlLoadingShimsTest {

    @Test
    void pathsResolveUnderGameDirAndCreateDirectories(@TempDir Path gameDir) {
        FMLPaths.loadAbsolutePaths(gameDir);

        assertEquals(gameDir.toAbsolutePath().normalize(), FMLPaths.GAMEDIR.get(), "启动目录就是宿主给的根");
        assertEquals("", FMLPaths.GAMEDIR.relative().toString(), "上游 GAMEDIR 的相对路径是空串");
        assertEquals(gameDir.toAbsolutePath().normalize().resolve("config"), FMLPaths.CONFIGDIR.get(),
                "CONFIGDIR 是 <gameDir>/config");
        assertTrue(Files.isDirectory(FMLPaths.CONFIGDIR.get()), "目录项在取路径时就建出来（上游同序）");

        Path fmlConfig = FMLPaths.FMLCONFIG.get();
        assertEquals(gameDir.toAbsolutePath().normalize().resolve("config").resolve("fml.toml"), fmlConfig,
                "FMLCONFIG 是 <gameDir>/config/fml.toml——上游把 fml.toml 挂在 CONFIGDIR 的相对路径下");
        assertFalse(Files.exists(fmlConfig), "FMLCONFIG 是文件，不是目录；不许被建出来");
    }

    @Test
    void versionInfoJoinsMcWithForgeAndMcp() {
        VersionInfo info = new VersionInfo("47.4.28", "1.20.1", "20230612.114412", "net.minecraftforge");
        assertEquals("1.20.1-47.4.28", info.mcAndForgeVersion());
        assertEquals("1.20.1-20230612.114412", info.mcAndMCPVersion());
        assertEquals("net.minecraftforge", info.forgeGroup());
    }

    @Test
    void fmlEnvironmentAnswersRuntimeIdentity() {
        assertEquals(Dist.CLIENT, FMLEnvironment.dist, "当前宿主只拉客户端，侧别答案必须是 CLIENT");
        assertEquals("intermediary", FMLEnvironment.naming, "运行期的类名与成员名都在 intermediary 命名空间");
        assertTrue(FMLEnvironment.production, "玩家运行期");
        assertTrue(FMLEnvironment.secureJarsEnabled, "上游这个方法体就是 return true");
    }

    @Test
    void effectiveSideFollowsTheThreadGroup() throws InterruptedException {
        AtomicReference<LogicalSide> onServerThread = new AtomicReference<>();
        Thread serverThread = SidedThreadGroups.SERVER.newThread(() -> onServerThread.set(EffectiveSide.get()));
        serverThread.start();
        serverThread.join();

        assertEquals(LogicalSide.SERVER, onServerThread.get(), "挂进 SERVER 组的线程必须答 SERVER");
        assertEquals(LogicalSide.CLIENT, EffectiveSide.get(), "普通线程（非带侧组）答 CLIENT，与上游一致");
    }

    @Test
    void obfuscationReflectionHelperReadsAndWritesPrivateFields() {
        Holder holder = new Holder();
        assertEquals("初始", ObfuscationReflectionHelper.<String, Holder>getPrivateValue(Holder.class, holder, "secret"));

        ObfuscationReflectionHelper.setPrivateValue(Holder.class, holder, "改过", "secret");
        assertEquals("改过", ObfuscationReflectionHelper.<String, Holder>getPrivateValue(Holder.class, holder, "secret"));

        assertThrows(ObfuscationReflectionHelper.UnableToFindFieldException.class,
                () -> ObfuscationReflectionHelper.findField(Holder.class, "notThere"),
                "找不到字段必须是响亮的 UnableToFindFieldException，不许返回 null");
        assertThrows(IllegalArgumentException.class,
                () -> ObfuscationReflectionHelper.findField(Holder.class, ""),
                "空名字按上游 checkArgument 拒掉");
        assertThrows(ObfuscationReflectionHelper.UnableToFindMethodException.class,
                () -> ObfuscationReflectionHelper.findMethod(Holder.class, "notThere"),
                "找不到方法同理");
    }

    @Test
    void remapNameReturnsTheNameItWasGivenWhenTheHostAlreadyProjectedIt() {
        assertEquals("secret",
                ObfuscationReflectionHelper.remapName(INameMappingService.Domain.FIELD, "secret"),
                "宿主已在加载期把模组名字投影到运行期命名空间，这里原样返回就是上游 orElse(name) 那一支");
    }

    /** 私有字段夹具：反射助手必须能穿过 private。 */
    private static final class Holder {
        private String secret = "初始";
    }
}
