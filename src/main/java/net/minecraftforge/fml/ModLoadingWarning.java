package net.minecraftforge.fml;

import java.util.Arrays;
import java.util.List;
import net.minecraftforge.forgespi.language.IModInfo;

/**
 * 加载期警告（对标 Forge 47.4.28 {@code net.minecraftforge.fml.ModLoadingWarning}）。
 *
 * <p>上游 javap 原文：构造器 {@code (IModInfo, ModLoadingStage, String, Object...)}，另有
 * {@code formatToString()}。四个字段全保留：这条警告的全部信息就在这四格里，
 * 少一个字段就等于把玩家要看的证据丢了（哪个模组、哪个阶段、哪句话、带了什么参数）。
 *
 * <p><b>formatToString</b>：上游语义是「把 i18n 键当模板、把 context 当参数格式化」。
 * 我们没有 i18n 表，所以模板原样当格式串用——这在上游也是同一个调用（{@code String.format}），
 * 差别只在于键没被翻译，看到的是模板原文而不是「missing translation」。
 */
public class ModLoadingWarning {

    private final IModInfo modInfo;
    private final ModLoadingStage warningStage;
    private final String i18nMessage;
    private final List<Object> context;

    public ModLoadingWarning(IModInfo modInfo, ModLoadingStage warningStage, String i18nMessage,
                             Object... context) {
        this.modInfo = modInfo;
        this.warningStage = warningStage;
        this.i18nMessage = i18nMessage;
        this.context = Arrays.asList(context);
    }

    /** 上游同形：把模板与参数合成一行。参数个数与模板不符时 {@link String#format} 会抛，与上游一致。 */
    public String formatToString() {
        return String.format(i18nMessage, context.toArray());
    }

    public IModInfo getModInfo() {
        return modInfo;
    }

    public ModLoadingStage getWarningStage() {
        return warningStage;
    }
}
