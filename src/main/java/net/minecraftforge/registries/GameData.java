package net.minecraftforge.registries;

import net.minecraft.class_2248;
import net.minecraft.class_2361;
import net.minecraft.class_2680;

/**
 * Forge 对原版注册数据的旁路访问（对标 Forge 1.20.1-47.4.28 的 {@code net.minecraftforge.registries.GameData}）。
 *
 * <p>上游这个类还负责装填（{@code vanillaSnapshot}/{@code freezeData}/{@code revertTo}）、id 映射重算与缺项处理，
 * 那些都是我们还没有的阶段；本类只提供模组真的会调、而且<b>答案确实存在</b>的那一条：
 * {@link #getBlockStateIDMap()}。
 *
 * <p>上游实现（{@code javap -c} 原文）是
 * {@code RegistryManager.ACTIVE.getRegistry(Keys.BLOCKS).getSlaveMap(BLOCKSTATE_TO_ID, IdMapper.class)}——
 * 而 Forge 在装填期塞进那个从属槽的，正是原版 {@code Block.BLOCK_STATE_REGISTRY} 这一个对象
 * （mojmap 名 {@code BLOCK_STATE_REGISTRY}，intermediary {@code class_2248.field_10651}，
 * 类型 {@code IdMapper<BlockState>}，取自官方 mojmap→intermediary 表第 29735 行）。
 *
 * <p>所以这里<b>直接返回那个字段</b>，而不是去维护一份从属槽：返回的是同一个对象（模组按 id 反查方块状态时
 * 拿到的是原版那份映射，不是副本），而「谁来填 slaveMap」这个我们没接的阶段也就不必假装存在。
 * 我们<b>不</b>填 {@code getSlaveMap(BLOCKSTATE_TO_ID, …)}：那条现在仍回答 {@code null}，差异写在这里。
 */
public final class GameData {

    private GameData() {}

    /**
     * 方块状态的数字 id 映射（上游：{@code IdMapper<BlockState>}）。
     *
     * <p>返回的就是原版 {@code Block.BLOCK_STATE_REGISTRY} 实例——同一次运行里模组拿到的、原版分配 id 用的
     * 是同一个对象，所以 {@code getId(state)} / {@code byId(id)} 与原版一致。
     */
    public static class_2361<class_2680> getBlockStateIDMap() {
        return class_2248.field_10651;
    }
}
