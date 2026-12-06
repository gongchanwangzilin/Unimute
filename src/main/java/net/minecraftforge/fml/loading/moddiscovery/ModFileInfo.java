package net.minecraftforge.fml.loading.moddiscovery;

import java.util.List;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;

/**
 * 一个模组文件的信息（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fml.loading.moddiscovery.ModFileInfo}）。
 *
 * <p>上游 javap 原文：{@code public class ModFileInfo implements IModFileInfo, IConfigurable}，
 * 成员含 {@code getMods()}、{@code getFile()}、{@code getLicense()}、{@code showAsResourcePack()} 等。
 *
 * <p><b>为什么这个类型非存在不可</b>：{@code LoadingModList#getModFileById} 的**返回类型**就是它。
 * 模组只做 {@code if (getModFileById("x") != null)} 这种判断（flywheel 的 {@code isModLoaded} 就是这一句），
 * 所以类型缺席不是「少一个便利方法」，而是那条 {@code invokevirtual} 在解析返回类型时就
 * {@code NoClassDefFoundError}。
 *
 * <p><b>答得出什么</b>：{@link #getMods()} 如实返回我们这个制品里声明的模组；其余成员暂不声明
 * （声明了也只能返回假值）。
 */
public final class ModFileInfo implements IModFileInfo {

    private final List<IModInfo> mods;

    /** 只由 {@link net.minecraftforge.fml.loading.LoadingModList} 构造：答案来自我们自己的装载台账。 */
    public ModFileInfo(List<IModInfo> mods) {
        this.mods = List.copyOf(mods);
    }

    @Override
    public List<IModInfo> getMods() {
        return mods;
    }

    /**
     * 第一个模组的版本串。
     *
     * <p><b>上游字节码原样</b>：{@code getMods().get(0).getVersion().toString()}——不是缓存字段，
     * 也不是 Forge 版本号。空列表在上游同样会抛 {@code IndexOutOfBoundsException}（模组文件至少声明一个模组，
     * 空的那个在装载阶段就被拒了），这里不额外加守卫：加一个「空就返回空串」会让上游不可能出现的情形
     * 在我们这里静默成功，模组拿到空版本串后按它比较，谁也查不出为什么。
     */
    @Override
    public String versionString() {
        return mods.get(0).getVersion().toString();
    }
}
