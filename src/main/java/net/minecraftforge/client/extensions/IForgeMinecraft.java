package net.minecraftforge.client.extensions;

import java.util.Locale;
import net.minecraft.class_437;

/**
 * {@code Minecraft} 的扩展接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.IForgeMinecraft}）。
 *
 * <p><b>用途</b>：模组用 {@code instanceof IForgeMinecraft} 拿到「压 GUI 层」与「取玩家语言」的能力。
 *
 * <p><b>三个 default 都未实现（抛带码异常），原因逐条写在这里</b>：
 * <ul>
 *   <li>{@code pushGuiLayer}/{@code popGuiLayer}：上游转手给 {@code ForgeHooksClient.pushGuiLayer/popGuiLayer}，
 *       那是 Forge 自己的 GUI 层栈；本仓没有 {@code ForgeHooksClient}，也没有「压一层 GUI」的宿主任
 *       务（我们自己的屏栈在 {@code host/builtin} 那一侧，接口不同）。用错误的栈去压会让返回值与模组期望不符。</li>
 *   <li>{@code getLocale}：上游取 {@code Minecraft.getLanguageManager().getJavaLocale()}；原版
 *       {@code class_1076}（LanguageManager）里没有这个方法（它是 Forge 注入的），而「从当前语言猜一个 Locale」
 *       会在中文/土耳其语这类地区规则上给出错的格式化结果——那比抛更难查。</li>
 * </ul>
 */
public interface IForgeMinecraft {

    default void pushGuiLayer(class_437 screen) {
        throw unimplemented("pushGuiLayer");
    }

    default void popGuiLayer() {
        throw unimplemented("popGuiLayer");
    }

    default Locale getLocale() {
        throw unimplemented("getLocale");
    }

    private static UnsupportedOperationException unimplemented(String member) {
        return new UnsupportedOperationException(
                "CLIENT_EXTENSION_UNIMPLEMENTED: IForgeMinecraft#" + member
                        + " —— 见本接口的类注释（缺 ForgeHooksClient 的 GUI 层栈 / LanguageManager#getJavaLocale）");
    }
}
