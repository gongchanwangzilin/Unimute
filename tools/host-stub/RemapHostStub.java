import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.tinyremapper.NonClassCopyMode;
import net.fabricmc.tinyremapper.OutputConsumerPath;
import net.fabricmc.tinyremapper.TinyRemapper;
import net.fabricmc.tinyremapper.TinyUtils;

/**
 * 唯一产出方：把原版合并客户端 jar 全量重映射成 intermediary 名的编译桩。
 *
 * <p>用法：RemapHostStub &lt;input.jar&gt; &lt;mappings.tiny&gt; &lt;output.jar&gt;
 *
 * <p>为什么必须是「全量 tiny-remapper」而不是局部补丁：成员改名要沿继承链传播（接口上的
 * method_25394 要落到实现类 class_437 上），任何按「声明类那一行」逐条改名的做法都会漏掉
 * 实现侧的声明，于是任何 extends class_437 的类都编不过。
 */
public final class RemapHostStub {
    public static void main(String[] args) throws Exception {
        Path input = Path.of(args[0]);
        Path tiny = Path.of(args[1]);
        Path output = Path.of(args[2]);
        Files.deleteIfExists(output);

        TinyRemapper remapper = TinyRemapper.newRemapper()
                .withMappings(TinyUtils.createTinyMappingProvider(tiny, "official", "intermediary"))
                .threads(2)
                .ignoreConflicts(false)
                .build();
        try (OutputConsumerPath consumer = new OutputConsumerPath.Builder(output).build()) {
            consumer.addNonClassFiles(input, NonClassCopyMode.FIX_META_INF, remapper);
            remapper.readClassPath(input);
            remapper.readInputs(input);
            remapper.apply(consumer);
        } finally {
            remapper.finish();
        }
        System.out.println("wrote " + output + " bytes=" + Files.size(output));
    }
}
