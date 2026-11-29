package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code HOST_PROVIDED} 那张表的防回归用例：依赖「我们提供的身份」不算缺依赖。
 *
 * <p>为什么这条必须有：{@code java} 是所有加载器都当恒满足的**虚拟依赖**，表里漏了它，Fabric 生态最基础的
 * 制品（fabric-api 等）会在依赖校验这一步被直接判死，而报出来的理由是「加载器里没有加载该模组」——
 * 一条与事实相反的拒绝。{@code fabric} 同理（4 件真实制品按这个 id 声明依赖）。
 */
class HostProvidedDependenciesTest {

    @Test
    void aModDependingOnlyOnJavaAndMinecraftPasses(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, """
                {"schemaVersion":1,"id":"probe","version":"1.0.0",
                 "entrypoints":{"main":["com.example.mod.ExampleMod"]},
                 "depends":{"java":">=17","minecraft":"1.20.1"}}
                """);

        LoaderPipeline.Stage stage = new LoaderPipeline().convert(LoaderPipeline.ordered(List.of(jar)));

        assertInstanceOf(LoaderPipeline.Stage.Converted.class, stage,
                "java 是虚拟依赖、minecraft 由宿主提供，二者都不构成缺依赖: " + stage);
    }

    @Test
    void aModDependingOnTheFabricLoaderIdentityPasses(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, """
                {"schemaVersion":1,"id":"probe","version":"1.0.0",
                 "entrypoints":{"main":["com.example.mod.ExampleMod"]},
                 "depends":{"fabric":"*","fabricloader":">=0.15.0"}}
                """);

        LoaderPipeline.Stage stage = new LoaderPipeline().convert(LoaderPipeline.ordered(List.of(jar)));

        assertInstanceOf(LoaderPipeline.Stage.Converted.class, stage,
                "fabric / fabricloader 是平台身份，由我们按来源格式作答: " + stage);
    }

    /**
     * 造一件带真实入口点类的 Fabric 制品。
     *
     * <p>只有描述符没有类的 jar 会被来源格式判定为桩（{@code MOD_METADATA_MISSING}），
     * 这条用例要证明的是依赖判定，被那个码遮掉就证明不了。
     */
    private static Path jar(Path directory, String metadata) throws IOException {
        Path jar = directory.resolve("probe.jar");
        String entrypoint = "com.example.mod.ExampleMod";
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write(metadata.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(entrypoint.replace('.', '/') + ".class"));
            out.write(ModJarBuilder.classBytes(entrypoint));
            out.closeEntry();
        }
        return jar;
    }
}
