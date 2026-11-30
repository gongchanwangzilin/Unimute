package net.minecraftforge.client.settings;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.class_2561;
import net.minecraft.class_310;
import net.minecraft.class_3675;
import net.minecraft.class_437;

/**
 * 按键组合的修饰键（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.settings.KeyModifier}）。
 *
 * <p><b>把键码写成常量而不是 {@code GLFW.*}</b>：上游用的是 {@code org.lwjgl.glfw.GLFW} 的常量，
 * 而本项目的编译期 classpath 没有 lwjgl（只有 MC 的 intermediary jar 与 commons-lang3 / maven-artifact）。
 * 这些值取自 GLFW 自己的键位定义（{@code GLFW_KEY_LEFT_SHIFT=340} … {@code GLFW_KEY_RIGHT_SUPER=347}），
 * 逐个写在这里，语义与上游一致；引依赖会让整棵树的编译期面变大，不划算。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）的判定：
 * <ul>
 *   <li>{@code SHIFT.matches}：左/右 Shift；{@code isActive} = {@code Screen.hasShiftDown()}</li>
 *   <li>{@code CONTROL.matches}：macOS 上是左/右 Command，其它平台是左/右 Control；{@code isActive} = {@code Screen.hasControlDown()}</li>
 *   <li>{@code ALT.matches}：左/右 Alt；{@code isActive} = {@code Screen.hasAltDown()}</li>
 *   <li>{@code NONE.matches} 恒 {@code false}；{@code isActive}：上下文不属于游戏内时，只有「没有任何修饰键按下」才算生效</li>
 * </ul>
 * 语料在方法体里取 {@code NONE} 6 次、{@code SHIFT}/{@code CONTROL}/{@code ALT} 各 2 次，
 * 并调了 {@code isActive}/{@code matches}（各 1 类）——这三条判定都是真值，没有骨架。
 */
public enum KeyModifier {

    /** 左/右 Control（macOS 上是左/右 Command）。 */
    CONTROL {
        @Override
        public boolean matches(class_3675.class_306 key) {
            int keyCode = key.method_1444();
            return class_310.field_1703
                    ? keyCode == GLFW_KEY_LEFT_SUPER || keyCode == GLFW_KEY_RIGHT_SUPER
                    : keyCode == GLFW_KEY_LEFT_CONTROL || keyCode == GLFW_KEY_RIGHT_CONTROL;
        }

        @Override
        public boolean isActive(IKeyConflictContext conflictContext) {
            return class_437.method_25441();
        }

        @Override
        public class_2561 getCombinedName(class_3675.class_306 key, Supplier<class_2561> defaultLogic) {
            String format = class_310.field_1703 ? "forge.controlsgui.control.mac" : "forge.controlsgui.control";
            return class_2561.method_43469(format, defaultLogic.get());
        }
    },

    /** 左/右 Shift。 */
    SHIFT {
        @Override
        public boolean matches(class_3675.class_306 key) {
            int keyCode = key.method_1444();
            return keyCode == GLFW_KEY_LEFT_SHIFT || keyCode == GLFW_KEY_RIGHT_SHIFT;
        }

        @Override
        public boolean isActive(IKeyConflictContext conflictContext) {
            return class_437.method_25442();
        }

        @Override
        public class_2561 getCombinedName(class_3675.class_306 key, Supplier<class_2561> defaultLogic) {
            return class_2561.method_43469("forge.controlsgui.shift", defaultLogic.get());
        }
    },

    /** 左/右 Alt。 */
    ALT {
        @Override
        public boolean matches(class_3675.class_306 key) {
            int keyCode = key.method_1444();
            return keyCode == GLFW_KEY_LEFT_ALT || keyCode == GLFW_KEY_RIGHT_ALT;
        }

        @Override
        public boolean isActive(IKeyConflictContext conflictContext) {
            return class_437.method_25443();
        }

        @Override
        public class_2561 getCombinedName(class_3675.class_306 key, Supplier<class_2561> defaultLogic) {
            return class_2561.method_43469("forge.controlsgui.alt", defaultLogic.get());
        }
    },

    /** 不加修饰键。 */
    NONE {
        @Override
        public boolean matches(class_3675.class_306 key) {
            return false;
        }

        @Override
        public boolean isActive(IKeyConflictContext conflictContext) {
            if (conflictContext != null && !conflictContext.conflicts(KeyConflictContext.IN_GAME)) {
                for (KeyModifier modifier : VALUES) {
                    if (modifier.isActive(conflictContext)) {
                        return false;
                    }
                }
            }
            return true;
        }

        @Override
        public class_2561 getCombinedName(class_3675.class_306 key, Supplier<class_2561> defaultLogic) {
            return defaultLogic.get();
        }
    };

    // GLFW 键位常量（上游直接引 org.lwjgl.glfw.GLFW，此处按同值抄写，理由见类注释）。
    private static final int GLFW_KEY_LEFT_SHIFT = 340;
    private static final int GLFW_KEY_LEFT_CONTROL = 341;
    private static final int GLFW_KEY_LEFT_ALT = 342;
    private static final int GLFW_KEY_LEFT_SUPER = 343;
    private static final int GLFW_KEY_RIGHT_SHIFT = 344;
    private static final int GLFW_KEY_RIGHT_CONTROL = 345;
    private static final int GLFW_KEY_RIGHT_ALT = 346;
    private static final int GLFW_KEY_RIGHT_SUPER = 347;

    private static final KeyModifier[] VALUES = {SHIFT, CONTROL, ALT};
    private static final List<KeyModifier> VALUES_LIST = List.of(SHIFT, CONTROL, ALT);
    private static final List<KeyModifier> ALL = List.of(SHIFT, CONTROL, ALT, NONE);

    /** 上游的同名字段（{@code @Deprecated(forRemoval=true, since="1.20.2")}）：只有三个真正的修饰键。 */
    @Deprecated(forRemoval = true, since = "1.20.2")
    public static final KeyModifier[] MODIFIER_VALUES = {SHIFT, CONTROL, ALT};

    /** 上游：当前按下的修饰键（没有就 {@code NONE}）。 */
    @Deprecated(forRemoval = true, since = "1.20.2")
    @SuppressWarnings("removal")
    public static KeyModifier getActiveModifier() {
        for (KeyModifier modifier : VALUES) {
            if (modifier.isActive(null)) {
                return modifier;
            }
        }
        return NONE;
    }

    /** 上游：{@code includeNone ? [SHIFT,CONTROL,ALT,NONE] : [SHIFT,CONTROL,ALT]}。 */
    public static List<KeyModifier> getValues(boolean includeNone) {
        return includeNone ? ALL : VALUES_LIST;
    }

    /** 该键码是不是某个修饰键；不是返回 {@code null}（上游 {@code @Nullable}）。 */
    public static KeyModifier getModifier(class_3675.class_306 key) {
        for (KeyModifier modifier : VALUES) {
            if (modifier.matches(key)) {
                return modifier;
            }
        }
        return null;
    }

    public static boolean isKeyCodeModifier(class_3675.class_306 key) {
        for (KeyModifier modifier : VALUES) {
            if (modifier.matches(key)) {
                return true;
            }
        }
        return false;
    }

    /** 上游：解析不了的字符串一律折成 {@code NONE}（配置文件里写坏了不许让加载失败）。 */
    public static KeyModifier valueFromString(String stringValue) {
        try {
            return valueOf(stringValue);
        } catch (NullPointerException | IllegalArgumentException ignored) {
            return NONE;
        }
    }

    public abstract boolean matches(class_3675.class_306 key);

    public abstract boolean isActive(IKeyConflictContext conflictContext);

    public abstract class_2561 getCombinedName(class_3675.class_306 key, Supplier<class_2561> defaultLogic);
}
