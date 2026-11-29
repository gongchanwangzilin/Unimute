package dev.unimute.testsupport;

import dev.unimute.preflight.host.HostClassIndex;
import dev.unimute.preflight.host.HostClassView;
import dev.unimute.preflight.host.LoadedHostClasses;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 测试夹具：把一个宿主 jar 变成 {@link HostClassView}。
 *
 * <p>存在的唯一理由是 {@code RuntimeKernel.run(modJars, Path, ticks)} 那条镜像入口已删——它自己建索引，
 * 与 pipeline 那份是两个对象，同一个目标能得出两个答案。要喂「一份宿主 jar」时，这里现建一份视图，
 * 再走产品那条 {@code run(modJars, HostClassView, ticks)}。**这不是第二个产品入口**：
 * 视图的构建方式与 {@code LoaderPipeline} 建源同源（同一批类字节 + 同一套索引工厂），差别只在测试没有 pipeline。
 */
public final class HostViews {

    private HostViews() {}

    public static HostClassView fromJar(Path hostJar) throws IOException {
        Map<String, byte[]> classes = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(hostJar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || entry.isDirectory()) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    classes.put(name.substring(0, name.length() - ".class".length()), in.readAllBytes());
                }
            }
        }
        HostClassIndex index = HostClassIndex.ofLoadedClasses(
                hostJar.getFileName().toString(), hostJar, classes.keySet(), classes::get);
        return LoadedHostClasses.of(classes, index, Optional.empty());
    }
}
