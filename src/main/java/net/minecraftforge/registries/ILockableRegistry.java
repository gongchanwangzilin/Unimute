package net.minecraftforge.registries;

/**
 * 「可以上锁的注册表」（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.registries.ILockableRegistry}）。
 *
 * <p>上游只有一个成员 {@code lock()}：注册结束之后调它，之后的写入必须被拒绝。
 * 判据不在这个接口里，在实现方——{@link ForgeRegistry#freeze()} 就是本文档说的「锁」，
 * 锁住之后 {@code register} 抛 {@link IllegalStateException}。
 */
public interface ILockableRegistry {

    /** 上锁：之后的注册必须失败（不是静默丢弃）。 */
    void lock();
}
