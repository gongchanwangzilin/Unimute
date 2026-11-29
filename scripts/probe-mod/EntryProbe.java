package dev.unimute.probe;

import net.fabricmc.api.ModInitializer;

/**
 * 最小入口点探针：只链 {@code net.fabricmc.api.ModInitializer}（我们自己的垫片），不碰 Forge 类型、不碰 mixin。
 *
 * <p><b>为什么要有它</b>：「模组入口点真的被执行」是我们能不能跑真实模组的电路本身，判据是日志里出现一行 token。
 * 这一件刻意只含<b>一个变量</b>——入口点调用链。任何别的类型（Forge 的 API、injection 回调）都不在这里，
 * 所以它一旦跑起来，后面别的模组报错时分得清是「我们的入口点没跑」还是「模组自己炸了」。
 *
 * <p>token 的形态是固定的：{@code UNIMUTE_ENTRYPOINT_PROBE OK <modid>}。用例与验收脚本只认这一行。
 */
public final class EntryProbe implements ModInitializer {

    /** 验收脚本按这一行判「入口点真的被执行」。 */
    public static final String TOKEN = "UNIMUTE_ENTRYPOINT_PROBE OK unimute-entry-probe";

    @Override
    public void onInitialize() {
        System.out.println(TOKEN);
        System.out.flush();
    }
}
