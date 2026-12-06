package net.minecraftforge.forgespi.language;

import java.util.List;

/**
 * 一个模组文件（{@code .jar}）声明的元数据视图（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.forgespi.language.IModFileInfo}）。
 *
 * <p>上游这个接口本是 {@code IConfigurable} 的子接口，成员含 {@code getMods()}、{@code getFile()}、
 * {@code getConfigElement(...)}、{@code requiredLanguageLoaders()}、{@code getLicense()} 等。
 * 我们只声明**答得出真值**的那一条：一个制品里有哪些模组。
 *
 * <p><b>为什么不是整族一起声明</b>：垫片公开面按上游保留（不按语料引用面裁剪），但**每一个成员
 * 要么答真值、要么抛**。{@code getFile()} 要回答「哪个 ModFile 对象」，那是 FML 的定位器概念，
 * 我们没有对应实体；声明它就得返回 null 或一个假对象，两者都是「假值」。所以这里先只放
 * {@link #getMods()}，缺的成员在下一族按需要补——补的时候同样要能说出真值来源。
 */
public interface IModFileInfo {

    /** 这个文件里声明的全部模组。 */
    List<IModInfo> getMods();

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
