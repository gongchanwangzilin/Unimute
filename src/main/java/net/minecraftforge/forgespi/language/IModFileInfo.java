package net.minecraftforge.forgespi.language;

import java.util.List;
import net.minecraftforge.forgespi.locating.IModFile;

/**
 * 一个模组文件（{@code .jar}）声明的元数据视图（对标 Forge 1.20.1-47.4.28 附带的
 * {@code forgespi 7.0.1} 的 {@code net.minecraftforge.forgespi.language.IModFileInfo}）。
 *
 * <p>上游这个接口的成员是（{@code javap -p -s} 原文）：{@code getMods()}、
 * {@code getFile()}、{@code getLicense()}、{@code getConfigElement(String...)}、
 * {@code getConfigList(String...)}、{@code getConfig()}、{@code requiredLanguageLoaders()}、
 * {@code showAsResourcePack()}、{@code getFileProperties()}、{@code moduleName()}、
 * {@code versionString()}、{@code usesServices()}。
 *
 * <p><b>已实现</b>：{@link #getMods()}（这个文件里声明的模组）、{@link #getFile()}（一个真实的
 * {@code IModFile}，见 {@code net.minecraftforge.fml.loading.moddiscovery.ModFile}）、
 * {@link #versionString()}（第一个模组的版本串，上游字节码就是这个表达式）。
 *
 * <p><b>为什么不是整族一起声明</b>：垫片公开面按上游保留，但**每一个成员要么答真值、要么抛**。
 * {@code getLicense()}、{@code getConfigElement(...)}、{@code getFileProperties()} 这些读的是
 * {@code mods.toml} 的原始树，而转换期把这类展示性键作为「已识别但不承载」丢掉了
 * （{@code UmIr.Identity.ignoredKeys}）；在运行期我们手里没有这些值，编一个空串或空表就是假值。
 * 它们按具名缺口登记（{@code SHIM_MEMBER_ABSENT}），不在这里声明——调用方在链接期拿到
 * {@code NoSuchMethodError}（明确），而不是一个看起来正常的值（隐蔽）。
 */
public interface IModFileInfo {

    /** 这个文件里声明的全部模组。 */
    List<IModInfo> getMods();

    /**
     * 这个文件本身（上游 {@code javap -p -s}: {@code ()Lnet/minecraftforge/forgespi/locating/IModFile;}）。
     *
     * <p>语料里它是被引用最多的那一项（9 处：Patchouli、PuzzlesLib、Steam_Rails）：模组拿它去
     * {@code getFilePath()} / {@code findResource(...)} / {@code getSecureJar().getRootPath()}。
     * 我们交出去的是真实制品的视图，不是占位对象。
     */
    IModFile getFile();

    /**
     * 这个文件的版本串（上游 {@code javap -p -s}: {@code ()Ljava/lang/String;}）。
     *
     * <p>它的语义由实现决定，而且是<b>第一个模组的版本</b>——见
     * {@code ModFileInfo#versionString} 的上游字节码：{@code getMods().get(0).getVersion().toString()}。
     * 不是「Forge 版本」、也不是「MC 版本」：模组 {@code InfoGetManager} 拿它去显示/比对，
     * 我们自己编一个 {@code 47.4.28} 就会让它显示成错的版本。
     */
    String versionString();
}
