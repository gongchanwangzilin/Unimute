package net.minecraftforge.fml;

import java.util.function.BiPredicate;
import java.util.function.Supplier;

/**
 * Forge 1.20.1 的 {@code net.minecraftforge.fml.IExtensionPoint}：模组在 {@code mods.toml} 里写
 * {@code displayTest = IExtensionPoint.DisplayTest.IGNORE_ALL_VERSION} 时，字节码要解析到的就是这里的形状。
 *
 * <p><b>上游依据</b>（不是凭印象）：`D:/Minecraft/meta/libraries/net/minecraftforge/fmlcore/1.20.1-47.4.10/fmlcore-…jar`
 * 里 {@code javap -p 'IExtensionPoint$DisplayTest'} 的原样输出——
 * <pre>
 * public interface net.minecraftforge.fml.IExtensionPoint&lt;T extends java.lang.Record&gt;
 * public final class IExtensionPoint$DisplayTest extends java.lang.Record
 *         implements net.minecraftforge.fml.IExtensionPoint&lt;IExtensionPoint$DisplayTest&gt;
 *   private final java.util.function.Supplier&lt;String&gt; suppliedVersion;
 *   private final java.util.function.BiPredicate&lt;String,java.lang.Boolean&gt; remoteVersionTest;
 *   public static final java.lang.String IGNORESERVERONLY;
 *   public static final java.util.function.Supplier&lt;DisplayTest&gt; IGNORE_SERVER_VERSION;
 *   public static final java.util.function.Supplier&lt;DisplayTest&gt; IGNORE_ALL_VERSION;
 *   public DisplayTest(String, BiPredicate);
 *   public DisplayTest(Supplier&lt;String&gt;, BiPredicate);
 *   public Supplier&lt;String&gt; suppliedVersion();
 *   public BiPredicate&lt;String,java.lang.Boolean&gt; remoteVersionTest();
 * </pre>
 *
 * <p><b>我们的实现范围与已知边界</b>：类型与成员齐全（模组链接不会因此 {@code NoSuchMethodError} /
 * {@code NoClassDefFoundError}），常量的**语义**是照上游写的：
 * {@link DisplayTest#remoteVersionTest()} 在 {@code IGNORE_SERVER_VERSION}/{@code IGNORE_ALL_VERSION}
 * 下恒为「接受」。宿主目前<b>不做</b>服务端版本协商（我们是客户端加载器，没有远端握手这一步），
 * 所以这个谓词当前无人调用——这不是未实现，是没有调用方；将来接联机校验时读的也是这一处。
 *
 * @param <T> 扩展点类型；上游要求是 {@code Record}
 */
public interface IExtensionPoint<T extends Record> {

    /**
     * {@code mods.toml} 的 {@code displayTest} 取值类型。
     *
     * <p>上游把它做成 {@code record}，模组字节码里会出现它的构造器与两个访问器方法，所以这里也必须是
     * {@code record}，不能简化成普通类。
     */
    record DisplayTest(Supplier<String> suppliedVersion, BiPredicate<String, Boolean> remoteVersionTest)
            implements IExtensionPoint<DisplayTest> {

        /** 上游常量：只比较「服务端版本」，客户端忽略。 */
        public static final String IGNORESERVERONLY = "IGNORESERVERONLY";

        /** 忽略服务端版本：测试恒真。 */
        public static final Supplier<DisplayTest> IGNORE_SERVER_VERSION =
                () -> new DisplayTest(() -> IGNORESERVERONLY, (version, clientSide) -> true);

        /** 全部忽略：测试恒真。 */
        public static final Supplier<DisplayTest> IGNORE_ALL_VERSION =
                () -> new DisplayTest(() -> IGNORESERVERONLY, (version, clientSide) -> true);

        /** 便捷构造：固定版本串 + 版本测试。 */
        public DisplayTest(String version, BiPredicate<String, Boolean> remoteVersionTest) {
            this(() -> version, remoteVersionTest);
        }
    }
}
