package dev.unimute.convert;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * M1 声明解析测试的制品构造器：元数据可任意替换，附加条目按需组装。
 * 类条目一律是真实编译产物（{@code ModJarBuilder.classBytes}），因此 {@code @Mixin} / {@code @Overwrite}
 * 以真实字节码注解的形态出现，而不是测试自己伪造的字符串。
 *
 * <p>不改动 {@code testsupport/ModJarBuilder}：那里是共享的固定样例，这里只补齐本模块需要的可组合构造。
 */
public final class FabricFixtures {

    public static final String MOD_JSON = "fabric.mod.json";

    private FabricFixtures() {}

    public static Spec mod(String fileName, String metadata) {
        return new Spec(fileName, metadata);
    }

    /** 一个待写出的制品：{@code fabric.mod.json} 加若干附加条目。 */
    public static final class Spec {

        private final String fileName;
        private final String metadata;
        private final Map<String, byte[]> entries = new LinkedHashMap<>();

        private Spec(String fileName, String metadata) {
            this.fileName = fileName;
            this.metadata = metadata;
        }

        /** 追加 UTF-8 文本条目，例如 Mixin 配置文件。 */
        public Spec json(String entryPath, String content) {
            entries.put(entryPath, content.getBytes(StandardCharsets.UTF_8));
            return this;
        }

        /** 按类全限定名放置真实字节码，条目路径取规范形式 {@code a/b/C.class}。 */
        public Spec classEntry(String className) throws IOException {
            return classAt(className, className.replace('.', '/') + ".class");
        }

        /** 按类全限定名放置真实字节码到指定条目路径。 */
        public Spec classAt(String className, String entryPath) throws IOException {
            entries.put(entryPath, ModJarBuilder.classBytes(className));
            return this;
        }

        public Path write(Path directory) throws IOException {
            Map<String, byte[]> all = new LinkedHashMap<>();
            all.put(MOD_JSON, metadata.getBytes(StandardCharsets.UTF_8));
            all.putAll(entries);
            return ModJarBuilder.write(directory, fileName, all);
        }
    }

    /** 合法 Mixin：排序键在 AntMixin 之后，用于证明“配置内按类名排序”不是声明顺序。 */
    @Mixin(MinecraftClient.class)
    public static class AntMixin {
        @Overwrite
        public void tick() {}
    }

    /** 合法 Mixin：在配置里先被声明，排序键却排在 AntMixin 之后。 */
    @Mixin(MinecraftClient.class)
    public static class ZebraMixin {
        @Overwrite
        public void tick() {}
    }
}
