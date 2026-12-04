package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 父层与本层都说「没有」时，两个理由都要留在证据里。
 *
 * <p><b>为什么这条非有不可。</b>标准 {@code URLClassLoader} 两层都失败时抛的是本层那句 CNFE，
 * 父层那句被丢掉——而父层那句往往才是真因（它点名缺的是哪个类、属于哪一层）。真机形态：
 * {@code NoClassDefFoundError: net/minecraftforge/fml/config/IConfigSpec} 的 cause 只写着
 * 「模组 solmaid 的类集合里没有 …」，读的人无从知道**宿主那一层为什么不答**，而那正是要修的地方。
 */
class ModClassLoaderAbsenceReasonTest {

    /** 用仓库里真实存在的夹具类填制品（它的名字与条目名一致，装上就不需要别的依赖）。 */
    private static final String PROBE = "com/example/mod/ExampleMod";

    @Test
    void bothLayersReasonsSurviveInOneCry(@TempDir Path directory) throws Exception {
        Path jar = ModJarBuilder.write(directory, "absentmod.jar", Map.of(
                "com/example/mod/ExampleMod.class", ModJarBuilder.classBytes("com.example.mod.ExampleMod")));
        ClassLoader parent = new ClassLoader(null) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                throw new ClassNotFoundException("父层理由-PARENT-REASON-MARKER: 宿主加载器里没有 " + name);
            }
        };

        try (ModClassLoader loader = ModClassLoader.open("absentmod", jar, parent)) {
            ClassNotFoundException missing = assertThrows(
                    ClassNotFoundException.class, () -> loader.loadClass("com.example.absent.NotInTheJar"));

            assertTrue(missing.getMessage().contains("类集合里没有"),
                    "本层的理由必须在（「这个模组自己没带」）: " + missing.getMessage());
            assertTrue(missing.getMessage().contains("父层理由-PARENT-REASON-MARKER"),
                    "父层的理由也必须在（「宿主那一层为什么不答」才是要修的地方）: " + missing.getMessage());
            assertEquals(1, missing.getSuppressed().length,
                    "父层那句 CNFE 要作为 suppressed 挂在**抛出去的那个**异常上，别只留一段文字: "
                            + java.util.Arrays.toString(missing.getSuppressed()));
            assertTrue(missing.getSuppressed()[0].getMessage().contains("父层理由-PARENT-REASON-MARKER"),
                    "suppressed 里那条必须是父层原异常对象本身: " + missing.getSuppressed()[0].getMessage());
        }
    }
}
