package net.minecraftforge.client.settings;

/**
 * 一个按键绑定在什么上下文里生效（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.settings.IKeyConflictContext}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：两个抽象方法，
 * {@code isActive()}（当前是否满足生效条件）与 {@code conflicts(IKeyConflictContext)}（是否与另一个上下文冲突，
 * 两个方向都会被问到）。语料在方法体里调 {@code isActive()} 1 次。
 */
public interface IKeyConflictContext {

    boolean isActive();

    boolean conflicts(IKeyConflictContext other);
}
