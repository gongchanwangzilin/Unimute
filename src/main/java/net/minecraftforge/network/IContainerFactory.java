package net.minecraftforge.network;

import net.minecraft.class_1661;
import net.minecraft.class_1703;
import net.minecraft.class_2540;
import net.minecraft.class_3917;

/**
 * 带额外数据包的菜单工厂（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口；
 * 父接口 {@code MenuType.MenuSupplier} 与默认方法的委托关系按 {@code javap -p -c} 对齐）。
 *
 * <p>上游形状：{@code extends MenuType.MenuSupplier<T>}，自己加三参 {@code create(windowId, inventory, data)}，
 * 并把父接口的单参 SAM（SRG {@code m_39994_}）默认实现成「用 {@code null} 数据包调三参版」。
 * 这条委托是 {@code IForgeMenuType.create(...)} 能在只有二参的地方工作的原因，照抄。
 *
 * <p>注意默认实现传的是 {@code null} 而不是 {@code new FriendlyByteBuf(...)}：上游就是 {@code aconst_null}，
 * 服务端打开菜单时不带数据，菜单自己要知道 {@code data} 可能为空。
 */
public interface IContainerFactory<T extends class_1703> extends class_3917.class_3918<T> {

    T create(int windowId, class_1661 inventory, class_2540 data);

    @Override
    default T create(int windowId, class_1661 inventory) {
        return create(windowId, inventory, null);
    }
}
