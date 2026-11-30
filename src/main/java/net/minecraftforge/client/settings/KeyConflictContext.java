package net.minecraftforge.client.settings;

import net.minecraft.class_310;

/**
 * 三个标准上下文（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.settings.KeyConflictContext}）。
 *
 * <p><b>常量必须是真实例</b>：语料在 {@code <clinit>} 里取 {@code IN_GAME} 6 次、{@code UNIVERSAL} 4 次、
 * {@code GUI} 3 次，模组会拿它们当 {@code KeyMapping} 的上下文、并用 {@code ==} 与 {@code conflicts()} 判冲突。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）逐个枚举常量：
 * <pre>
 * UNIVERSAL: isActive() = true;                       conflicts(other) = true;
 * GUI:       isActive() = Minecraft.m_91087_().f_91080_ != null;  conflicts(other) = this == other;
 * IN_GAME:   isActive() = !GUI.isActive();             conflicts(other) = this == other;
 * </pre>
 * 三处都是现成的真判定，没有骨架。
 */
public enum KeyConflictContext implements IKeyConflictContext {

    /** 任何上下文都生效，且与任何上下文都冲突（上游默认值）。 */
    UNIVERSAL {
        @Override
        public boolean isActive() {
            return true;
        }

        @Override
        public boolean conflicts(IKeyConflictContext other) {
            return true;
        }
    },

    /** 只在有屏幕开着时生效（{@code Minecraft.screen != null}）。 */
    GUI {
        @Override
        public boolean isActive() {
            return class_310.method_1551().field_1755 != null;
        }

        @Override
        public boolean conflicts(IKeyConflictContext other) {
            return this == other;
        }
    },

    /** 只在没有屏幕时生效。 */
    IN_GAME {
        @Override
        public boolean isActive() {
            return !GUI.isActive();
        }

        @Override
        public boolean conflicts(IKeyConflictContext other) {
            return this == other;
        }
    }
}
