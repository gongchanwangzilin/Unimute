package net.minecraftforge.forgespi.locating;

import cpw.mods.jarhandling.SecureJar;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.ModFileScanData;

/**
 * 一个模组文件（{@code .jar}）的定位视图，对标 Forge 47.4.28 附带的 {@code forgespi 7.0.1}。
 *
 * <h2>上游原文（{@code javap -p}，12 个成员，顺序照抄）</h2>
 *
 * <pre>
 * public interface IModFile {
 *   List&lt;String&gt; getLoaders();
 *   Path findResource(String... path);
 *   Supplier&lt;Map&lt;...&gt;&gt; getSubstitutionMap();
 *   IModFile.Type getType();
 *   Path getFilePath();
 *   SecureJar getSecureJar();
 *   void setSecurityStatus(SecureJar.Status status);
 *   List&lt;IModInfo&gt; getModInfos();
 *   ModFileScanData getScanResult();
 *   String getFileName();
 *   IModProvider getProvider();
 *   IModFileInfo getModFileInfo();
 * }
 * </pre>
 *
 * <h2>为什么由我们自己实现</h2>
 *
 * <p>唯一主导原则：{@code forgespi} 的 jar 不进运行期 classpath，但模组字节码的描述符与调用里带着它的类型。
 * 语料 45 件里有 9 件引用本类型、18 处成员调用（{@code findResource} 8、{@code getFileName}/{@code getFilePath}/
 * {@code getSecureJar} 各 3、{@code getScanResult} 1），而且 {@code touhoulittlemaid}、{@code Steam_Rails}、
 * {@code Create} 三件把它写进了**自己类的描述符**——缺这个类型，那几个类连加载都过不去
 * （{@code NoClassDefFoundError} 发生在加载阶段，不是调到才炸）。
 *
 * <h2>答得出什么、答不出什么</h2>
 *
 * <p><b>本宿主今天不产出本接口的实例</b>：Forge 的定位器（{@code IModProvider}）那条链路我们没有，
 * 模组要从 {@code ModList}/{@code ModFileInfo} 一类入口取到这个对象，而那些入口也还没有产出方。
 * 所以这里<b>只提供类型与签名</b>：给一个「能跑但成员都是假值」的实现会让模组按假前提分支
 * （例如 {@code getModFileInfo()} 返回 {@code null} 会被读成「这个文件没有描述符」），
 * 那是比缺类型更贵的错。
 *
 * <p><b>一旦有产出方</b>（比如我们自己的制品模型要回答「这个 jar 是什么」），实现必须逐条守这里写的口径：
 * 答得出真值就答真值（文件名、路径、类型、所属模组表都来自我们自己的 {@code UmIr.Mod}），
 * 答不出就抛 {@link UnsupportedOperationException} 并写明为什么——**不许返回 null、空表或占位对象**。
 */
public interface IModFile {

    /** 这个文件由哪些语言加载器处理（上游给的是语言名，例如 {@code minecraft}、{@code javafml}）。 */
    List<String> getLoaders();

    /**
     * 在文件里找一条资源。
     *
     * <p>上游语义：路径各段拼起来在 jar 内查找，找到返回可读取的 {@link Path}，找不到返回 {@code null}。
     * 实现时注意最后这一点——它是上游**唯一**用 {@code null} 表示「没有」的成员，与其它成员返回
     * 占位对象是两件事。
     */
    Path findResource(String... path);

    /** 上游用来替换资源的映射（我们把机制保留在签名里，不会给出假表）。 */
    Supplier<?> getSubstitutionMap();

    /** 文件类型：模组 / 库 / 语言提供者 / 游戏库。 */
    Type getType();

    /** 文件在磁盘上的路径。 */
    Path getFilePath();

    /** 该文件的模块化视图（见 {@link SecureJar}）。 */
    SecureJar getSecureJar();

    /** 设置该文件的签名校验状态（上游在扫描后回填；我们不校验签名，所以实现方必须显式给一个真实状态）。 */
    void setSecurityStatus(SecureJar.Status status);

    /** 这个文件里声明的全部模组。 */
    List<IModInfo> getModInfos();

    /** 扫描结果：注解、类、目标表（见 {@link ModFileScanData}）。 */
    ModFileScanData getScanResult();

    /** 文件名（不含目录，上游就是 {@code getFilePath().getFileName().toString()}）。 */
    String getFileName();

    /** 定位出这个文件的提供方。 */
    IModProvider getProvider();

    /** 这个文件的描述符视图（{@code fabric.mod.json} / {@code mods.toml} 那一层的抽象）。 */
    IModFileInfo getModFileInfo();

    /** 上游 {@code IModFile.Type}：四个取值，顺序照抄（{@code ordinal} 与 {@code values()} 都被语料用到）。 */
    enum Type {
        MOD,
        LIBRARY,
        LANGPROVIDER,
        GAMELIBRARY
    }
}
