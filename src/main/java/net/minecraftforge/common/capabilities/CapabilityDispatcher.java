package net.minecraftforge.common.capabilities;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.class_2350;
import net.minecraft.class_2487;
import net.minecraft.class_2520;
import net.minecraft.class_2960;
import net.minecraftforge.common.util.INBTSerializable;
import net.minecraftforge.common.util.LazyOptional;

/**
 * 上游 {@code net/minecraftforge/common/capabilities/CapabilityDispatcher}（Forge 47.4.28，{@code final class}）。
 *
 * upstream: forge-1.20.1-47.4.28-sources.jar net/minecraftforge/common/capabilities/CapabilityDispatcher.java
 *
 * <p><b>它是什么</b>：{@code AttachCapabilitiesEvent} 收集到的那些 provider 的<b>打包器</b>。上游把
 * {@code Map<ResourceLocation, ICapabilityProvider>} 烘成两个平行数组（provider 与「能序列化的那几个」），
 * 于是查询是纯数组遍历、序列化只碰实现了 {@code INBTSerializable} 的那部分。名字（{@code ResourceLocation}）
 * 直接当 NBT 的键，父 provider 的键固定是 {@code "Parent"} 且排在第一个。
 *
 * <p><b>为什么整个类照抄而不是「先空着」</b>：它的公开面（两个构造器、{@code getCapability}、
 * 两个 {@code serializeNBT}/{@code deserializeNBT}、{@code areCompatible}、{@code invalidate}）是模组字节码
 * 按名字+描述符链接的；少一个就是 {@code NoSuchMethodError}。而它的语义没有一处需要我们有「能力系统」才能答对：
 * 查询是转发给 provider、序列化是遍历数组、{@code invalidate} 是跑监听器。所以这里没有一条是假值。
 *
 * <p><b>与上游的唯一差别</b>：上游 {@code getCapability} 在某个 provider 返回 {@code null} 时抛
 * {@code RuntimeException} 并点名那个类——这条<b>保留</b>（它是上游的显式失败，不是我们的防御），
 * 异常类型也照抄 {@code RuntimeException}，报文与上游逐字一致。
 */
public final class CapabilityDispatcher implements INBTSerializable<class_2487>, ICapabilityProvider {

    private final ICapabilityProvider[] caps;
    private final INBTSerializable<class_2520>[] writers;
    private final String[] names;
    private final List<Runnable> listeners;

    public CapabilityDispatcher(Map<class_2960, ICapabilityProvider> list, List<Runnable> listeners) {
        this(list, listeners, null);
    }

    @SuppressWarnings("unchecked")
    public CapabilityDispatcher(Map<class_2960, ICapabilityProvider> list, List<Runnable> listeners,
            ICapabilityProvider parent) {
        List<ICapabilityProvider> lstCaps = new ArrayList<>();
        List<INBTSerializable<class_2520>> lstWriters = new ArrayList<>();
        List<String> lstNames = new ArrayList<>();
        this.listeners = listeners;

        if (parent != null) {
            lstCaps.add(parent);
            if (parent instanceof INBTSerializable<?> serializable) {
                lstWriters.add((INBTSerializable<class_2520>) serializable);
                lstNames.add("Parent");
            }
        }

        for (Map.Entry<class_2960, ICapabilityProvider> entry : list.entrySet()) {
            ICapabilityProvider prov = entry.getValue();
            lstCaps.add(prov);
            if (prov instanceof INBTSerializable<?> serializable) {
                lstWriters.add((INBTSerializable<class_2520>) serializable);
                lstNames.add(entry.getKey().toString());
            }
        }

        caps = lstCaps.toArray(new ICapabilityProvider[0]);
        writers = lstWriters.toArray(new INBTSerializable[0]);
        names = lstNames.toArray(new String[0]);
    }

    @Override
    public <T> LazyOptional<T> getCapability(Capability<T> cap, class_2350 side) {
        for (ICapabilityProvider c : caps) {
            LazyOptional<T> ret = c.getCapability(cap, side);
            if (ret == null) {
                throw new RuntimeException(String.format(Locale.ENGLISH,
                        "Provider %s.getCapability() returned null; return LazyOptional.empty() instead!",
                        c.getClass().getTypeName()));
            }
            if (ret.isPresent()) {
                return ret;
            }
        }
        return LazyOptional.empty();
    }

    @Override
    public class_2487 serializeNBT() {
        class_2487 nbt = new class_2487();
        for (int x = 0; x < writers.length; x++) {
            nbt.method_10566(names[x], writers[x].serializeNBT());
        }
        return nbt;
    }

    @Override
    public void deserializeNBT(class_2487 nbt) {
        for (int x = 0; x < writers.length; x++) {
            if (nbt.method_10545(names[x])) {
                writers[x].deserializeNBT(nbt.method_10580(names[x]));
            }
        }
    }

    /** 上游用它比 {@code ItemStack} 的相等性：只比可序列化的那几个，序列化结果逐字节比。 */
    public boolean areCompatible(CapabilityDispatcher other) {
        if (other == null) {
            return this.writers.length == 0;
        }
        if (this.writers.length == 0) {
            return other.writers.length == 0;
        }
        return this.serializeNBT().equals(other.serializeNBT());
    }

    /** 上游：跑 {@code AttachCapabilitiesEvent} 收集来的监听器（不是对所有 provider 调 {@code invalidate}）。 */
    public void invalidate() {
        this.listeners.forEach(Runnable::run);
    }
}
