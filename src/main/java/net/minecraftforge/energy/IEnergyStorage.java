package net.minecraftforge.energy;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.energy.IEnergyStorage}。
 *
 * <p>六个成员，{@code javap} 原文逐个照抄。模组按 {@code canReceive}/{@code receiveEnergy} 决定要不要
 * 往这块电池里送电，所以成员缺席不是「少一个功能」，而是整条能量链在链接期断掉。
 *
 * <p><b>语义照上游</b>：{@code receiveEnergy}/{@code extractEnergy} 返回**实际转移的量**（不是 boolean），
 * {@code simulate=true} 只算不动。
 */
public interface IEnergyStorage {

    /** 收电，返回实际接收的量。 */
    int receiveEnergy(int amount, boolean simulate);

    /** 放电，返回实际取出的量。 */
    int extractEnergy(int amount, boolean simulate);

    /** 当前存量。 */
    int getEnergyStored();

    /** 容量。 */
    int getMaxEnergyStored();

    /** 允不允许往外取。 */
    boolean canExtract();

    /** 允不允许往里送。 */
    boolean canReceive();
}
