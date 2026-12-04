package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.mod.TcclProbeMod;
import dev.unimute.convert.FabricConverter;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 入口点执行期间，{@code Thread.currentThread().getContextClassLoader()} 必须是**这个模组自己的加载器**。
 *
 * <p><b>为什么这条非有不可。</b>模组读自己 jar 里的资源（语言文件、配置模板、{@code data/}）普遍走 TCCL 这条写法；
 * 而接缝把整条游戏生命周期的 TCCL 设成**宿主**加载器，宿主加载器看不到任何模组 jar。于是模组在入口点里
 * 读到的是 {@code null}，症状是一个 NPE，报错指向模组自己——与 {@code CodeSource.getLocation()} 为 null
 * 那一族病同形：我们给了它一个看不见自己的世界。
 *
 * <p>判据两条一起看：口子之外（用例自己）TCCL 必须原样还原，执行完之后不许留下副作用。
 */
class EntrypointContextLoaderTest {

    private static final String MOD_ID = "tcclprobe";
    private static final String ENTRY_CLASS = "com.example.mod.TcclProbeMod";
    private static final String PROBE_METADATA = """
            {
              "schemaVersion": 1,
              "id": "tcclprobe",
              "version": "0.1.0",
              "name": "TCCL probe",
              "environment": "*",
              "entrypoints": {
                "main": ["com.example.mod.TcclProbeMod"]
              }
            }
            """;

    @AfterEach
    void clearProbeProperties() {
        System.clearProperty(TcclProbeMod.LOADER_PROPERTY);
        System.clearProperty(TcclProbeMod.RESOURCE_PROPERTY);
    }

    @Test
    void theModSeesItsOwnLoaderAndItsOwnResourcesWhileItsEntrypointRuns(@TempDir Path directory) throws Exception {
        Path jar = probeJar(directory);
        UmIr.Mod ir = assertInstanceOf(
                        FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar))
                .ir();
        assertEquals(1, ir.entrypoints().size(), "探针只有一个 main 入口点: " + ir.entrypoints());
        UmIr.Entrypoint entrypoint = ir.entrypoints().get(0);

        ClassLoader outerContext = Thread.currentThread().getContextClassLoader();
        try (ModClassLoader loader = ModClassLoader.open(MOD_ID, jar, getClass().getClassLoader())) {
            String expectedContext = String.valueOf(loader);
            new EntrypointInvoker(new NoArguments()).invoke(loader, MOD_ID, entrypoint);

            // ClassLoader 的 toString 默认是「类名@哈希」，不是构造时给的名字——判据按同一对象的 toString 比，
            // 才不会把「换了实现类改名」当成行为变化。
            assertEquals(expectedContext, System.getProperty(TcclProbeMod.LOADER_PROPERTY),
                    "入口点执行期间 TCCL 必须是该模组自己的加载器（宿主加载器看不到模组 jar）");
            assertEquals("found", System.getProperty(TcclProbeMod.RESOURCE_PROPERTY),
                    "模组用 TCCL 读自己 jar 里的 fabric.mod.json 必须读得到——读不到就是「它看不见自己」");
        }
        assertEquals(outerContext, Thread.currentThread().getContextClassLoader(),
                "调用结束必须把 TCCL 原样还原，不许留下副作用");
    }

    /** 无参入口点用不到实参；这条用例只关心「在谁的上下文里跑」。 */
    private static final class NoArguments implements EntrypointArgumentProvider {

        @Override
        public java.util.Set<String> suppliedTypes() {
            return java.util.Set.of();
        }

        @Override
        public Object[] argumentsFor(String ownerClass, String descriptor) {
            return new Object[0];
        }
    }

    private static Path probeJar(Path directory) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", PROBE_METADATA.getBytes(StandardCharsets.UTF_8));
        entries.put(ENTRY_CLASS.replace('.', '/') + ".class", ModJarBuilder.classBytes(ENTRY_CLASS));
        return ModJarBuilder.write(directory, MOD_ID + "-0.1.0.jar", entries);
    }
}
