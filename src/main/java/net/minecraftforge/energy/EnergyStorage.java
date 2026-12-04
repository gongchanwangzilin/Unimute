package net.minecraftforge.energy;

import net.minecraft.class_2497;
import net.minecraft.class_2520;
import net.minecraftforge.common.util.INBTSerializable;

/**
 * 通用的能量容器实现（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类；
 * 四个构造器的委托、{@code receiveEnergy}/{@code extractEnergy} 的取值公式、NBT 的 {@code IntTag} 形态
 * 都按 {@code javap -p -c} 逐条对齐）。
 *
 * <p>这条公式值得逐字抄（模组按它算速率）：
 * <pre>
 * received  = min(capacity - energy, min(maxReceive, amount))
 * extracted = min(energy, min(maxExtract, amount))
 * simulate 时不落账，返回的仍是「本来会转移多少」。
 * </pre>
 * 四个构造器分别补默认值：{@code (capacity)} → 收发都等于容量、初始 0；
 * {@code (capacity, transfer)} → 收发都等于 transfer；{@code (capacity, receive, extract)} → 初始 0。
 *
 * <p>NBT 那一面：{@code serializeNBT} 给 {@code IntTag.valueOf(getEnergyStored())}，
 * {@code deserializeNBT} 只接受 {@code IntTag}，别的类型抛 {@code IllegalArgumentException}
 * （消息用上游原文）。给一个「尽量解析」的实现会让存档里的坏数据被静默读成 0。
 */
public class EnergyStorage implements IEnergyStorage, INBTSerializable<class_2520> {

    protected int energy;
    protected int capacity;
    protected int maxReceive;
    protected int maxExtract;

    public EnergyStorage(int capacity) {
        this(capacity, capacity, capacity, 0);
    }

    public EnergyStorage(int capacity, int maxTransfer) {
        this(capacity, maxTransfer, maxTransfer, 0);
    }

    public EnergyStorage(int capacity, int maxReceive, int maxExtract) {
        this(capacity, maxReceive, maxExtract, 0);
    }

    public EnergyStorage(int capacity, int maxReceive, int maxExtract, int energy) {
        this.capacity = capacity;
        this.maxReceive = maxReceive;
        this.maxExtract = maxExtract;
        this.energy = Math.max(0, Math.min(capacity, energy));
    }

    @Override
    public int receiveEnergy(int amount, boolean simulate) {
        int energyReceived = Math.min(capacity - energy, Math.min(maxReceive, amount));
        if (!simulate) {
            energy += energyReceived;
        }
        return energyReceived;
    }

    @Override
    public int extractEnergy(int amount, boolean simulate) {
        int energyExtracted = Math.min(energy, Math.min(maxExtract, amount));
        if (!simulate) {
            energy -= energyExtracted;
        }
        return energyExtracted;
    }

    @Override
    public int getEnergyStored() {
        return energy;
    }

    @Override
    public int getMaxEnergyStored() {
        return capacity;
    }

    @Override
    public boolean canExtract() {
        return maxExtract > 0;
    }

    @Override
    public boolean canReceive() {
        return maxReceive > 0;
    }

    @Override
    public class_2520 serializeNBT() {
        return class_2497.method_23247(getEnergyStored());
    }

    @Override
    public void deserializeNBT(class_2520 tag) {
        if (!(tag instanceof class_2497 intTag)) {
            throw new IllegalArgumentException(
                    "Can not deserialize to an instance that isn't the default implementation");
        }
        energy = Math.max(0, Math.min(capacity, intTag.method_10701()));
    }
}
