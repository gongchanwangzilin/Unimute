package net.minecraftforge.forgespi.locating;

import java.util.Map;
import java.util.function.Consumer;

/**
 * 模组文件的定位方（上游 {@code forgespi 7.0.1} 原文，4 个成员）：
 *
 * <pre>
 * public interface IModProvider {
 *   String name();
 *   void scanFile(IModFile file, Consumer&lt;IModFile&gt; brokenFileConsumer);
 *   void initArguments(Map&lt;String, ?&gt; arguments);
 *   boolean isValid(IModFile file);
 * }
 * </pre>
 *
 * <p>语料里没有制品直接调用本接口的成员——它出现在 {@link IModFile#getProvider()} 的返回类型上，
 * 也就是「我们要能声明出那个签名」。所以这里只提供类型：**本宿主没有实现方**，
 * 因为 Forge 的定位链（{@code mods.toml} 的 locator 段落、{@code IModLocator}）我们不走。
 *
 * <p>实现方一旦出现（我们要给模组回答「这个文件是谁定位的」），逐条守：{@link #name()} 答我们自己的定位器名，
 * {@link #scanFile} 与 {@link #initArguments} 在没有真实扫描/参数语义前必须抛
 * {@link UnsupportedOperationException} 并写明原因，{@link #isValid} 只有在能说清判据时才作答——
 * 返回 {@code true} 而其实没验过，会让调用方把坏文件当好的。
 */
public interface IModProvider {

    /** 定位器名（上游用于 {@code mods.toml} 的 locator 声明）。 */
    String name();

    /** 扫描一个文件并回报结果；坏文件交给第二个参数。 */
    void scanFile(IModFile file, Consumer<IModFile> brokenFileConsumer);

    /** 定位器自己的构造参数。 */
    void initArguments(Map<String, ?> arguments);

    /** 这个文件是否归本定位器负责。 */
    boolean isValid(IModFile file);
}
