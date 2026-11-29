package dev.unimute.host.builtin;

import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

/**
 * 游戏内屏幕的公共手段：反射解析原版成员、造控件、换屏。**这里没有屏幕**，只有「怎么和原版说话」。
 *
 * <p>为什么从 {@code LoadReportScreen} 搬出来：那个屏已经删了（用户口径：游戏本体上的改动能不加就不加，
 * 加载报告只在启动摘要、{@code unimute-report.json} 与 Mods 屏三处，不再另开一个浮层拦玩家）。
 * 但 Mods 屏还在用这套反射，把它留在被删的类里就会一起消失，所以搬到一个只谈手段的类里。
 *
 * <p>所有失败一律带码抛出：{@link #SCREEN_UNRESOLVED}（宿主加载器给不了我们需要的原版成员）、
 * {@link #WRITE_FAILED}（我们自己写/构造的东西进不去）。屏是我们自己在原版之上加的东西，
 * 它失败时游戏必须还能玩——所以调用方（{@code ModsButton}）在装配点把它们折成带码的缺口，不往上抛。
 */
final class ScreenSupport {

    /** 原版成员解析不到：写出是哪个类/成员，绝不静默少画一行。 */
    static final String SCREEN_UNRESOLVED = "UI_SCREEN_UNRESOLVED";

    /** 我们的控件/构造失败：归加载器缺陷，带码抛出。 */
    static final String WRITE_FAILED = "UI_SCREEN_WRITE_FAILED";

    static final String CLIENT = "net.minecraft.class_310";
    static final String SCREEN = "net.minecraft.class_437";
    static final String TEXT = "net.minecraft.class_2561";
    static final String GRAPHICS = "net.minecraft.class_332";
    static final String FONT = "net.minecraft.class_327";
    static final String BUTTON = "net.minecraft.class_4185";
    static final String DRAWABLE = "net.minecraft.class_364";
    static final String PRESS_ACTION = "net.minecraft.class_4185$class_4241";
    static final String TITLE_SCREEN = "net.minecraft.class_442";

    private static Api api;

    private ScreenSupport() {}

    // ---- 原版成员：一律反射，常量池里不出现原版类型的引用 ----

    /** 一次解析好的绘制手段：每帧都要用，所以不在每一行、每一帧里重新找方法。 */
    static final class Api {

        private final Class<?> fontType;
        private final Method fill;
        private final Method drawText;
        private final Method textOf;
        private final Method width;
        private final Method scissorOn;
        private final Method scissorOff;

        private Api(Class<?> fontType, Method fill, Method drawText, Method textOf, Method width,
                    Method scissorOn, Method scissorOff) {
            this.fontType = fontType;
            this.fill = fill;
            this.drawText = drawText;
            this.textOf = textOf;
            this.width = width;
            this.scissorOn = scissorOn;
            this.scissorOff = scissorOff;
        }

        static Api of(ClassLoader host) {
            Class<?> graphics = load(host, GRAPHICS);
            Class<?> font = load(host, FONT);
            Class<?> text = load(host, TEXT);
            // 裁剪：1.20.1 的 DrawContext 自带一对 enableScissor(IIII)/disableScissor()。
            // intermediary 名取自映射表原文（mojmap-intermediary-*.tiny：enableScissor→method_44379、
            // disableScissor→method_44380），不是凭记忆。
            return new Api(
                    font,
                    method(graphics, "method_25294", int.class, int.class, int.class, int.class, int.class),
                    method(graphics, "method_27535", font, text, int.class, int.class, int.class),
                    method(text, "method_43470", String.class),
                    method(font, "method_1727", String.class),
                    method(graphics, "method_44379", int.class, int.class, int.class, int.class),
                    method(graphics, "method_44380"));
        }

        void fill(Object graphics, int x1, int y1, int x2, int y2, int color) {
            invoke(fill, graphics, x1, y1, x2, y2, color);
        }

        void draw(Object graphics, Object font, String line, int x, int y, int color) {
            if (line.isEmpty()) {
                return;
            }
            Object component = invoke(textOf, null, line);
            invoke(drawText, graphics, font, component, x, y, color);
        }

        int fontWidth(Object font, String text) {
            requireFont(font);
            return (Integer) invoke(width, font, text);
        }

        /** 字体行高（{@code class_327#field_2000}，1.20.1 是 9）。行距必须由它来算，不能写死。 */
        int fontHeight(Object font) {
            requireFont(font);
            return intField(font, "field_2000");
        }

        /** 开裁剪盒：之后画的字不许越出这个矩形，直到 {@link #scissorOff}。 */
        void scissorOn(Object graphics, int x1, int y1, int x2, int y2) {
            invoke(scissorOn, graphics, x1, y1, x2, y2);
        }

        void scissorOff(Object graphics) {
            invoke(scissorOff, graphics);
        }

        /**
         * 按宽度折行：**空格优先断，切不开就按字符硬断**。这是全仓唯一一份折行实现——
         * 只按空格断的时候，`@com/simibubi/create/AllCreativeModeTabs`、`reason=…` 这类没有空格的
         * token 永远切不开，于是整行冲出面板与窗口右缘（用户截图里那一类）。
         */
        List<String> wrap(Object font, String text, int maxWidth) {
            requireFont(font);
            List<String> lines = new java.util.ArrayList<>();
            String rest = text == null ? "" : text.strip();
            while (!rest.isEmpty()) {
                int fit = fitLength(font, rest, maxWidth);
                if (fit >= rest.length()) {
                    lines.add(rest);
                    break;
                }
                if (fit == 0) {
                    // 一个字符都放不下也要往前走一步：否则这里永远切不动，渲染线程会死循环。
                    fit = rest.offsetByCodePoints(0, 1);
                }
                int space = rest.lastIndexOf(' ', fit);
                int cut = space > 0 ? space : fit;
                lines.add(rest.substring(0, cut).strip());
                rest = rest.substring(cut).strip();
            }
            return lines;
        }

        /**
         * 行内省略：放不下就砍到放得下再补 {@code …}。只给**列表行**这种有宽度上限的格子用；
         * 详情面板不许走这里（那里一个字都不许省）。
         */
        String fit(Object font, String text, int maxWidth) {
            requireFont(font);
            if (fontWidth(font, text) <= maxWidth) {
                return text;
            }
            String ellipsis = "…";
            int room = maxWidth - fontWidth(font, ellipsis);
            if (room <= 0) {
                return "";
            }
            return text.substring(0, fitLength(font, text, room)) + ellipsis;
        }

        /** 从开头能画出几个字（按码点走，别把一个字符劈成两半）。 */
        private int fitLength(Object font, String text, int maxWidth) {
            int index = 0;
            while (index < text.length()) {
                int next = text.offsetByCodePoints(index, 1);
                if (fontWidth(font, text.substring(0, next)) > maxWidth) {
                    break;
                }
                index = next;
            }
            return index;
        }

        private void requireFont(Object font) {
            if (!fontType.isInstance(font)) {
                throw new IllegalStateException(SCREEN_UNRESOLVED + ": 屏幕的字体字段 field_22793 是 "
                        + (font == null ? "null" : font.getClass().getName()) + "，不是 " + fontType.getName());
            }
        }
    }

    static Api api() {
        Api resolved = api;
        if (resolved == null) {
            resolved = Api.of(HostLoaderHandle.get());
            api = resolved;
        }
        return resolved;
    }

    // ---- 屏幕与控件 ----

    /** 造一个预编译屏幕实例：{@code findClass + 构造}，没有构造器就带码失败，不猜。 */
    static Object instantiate(ClassLoader host, String viewName, String title) {
        try {
            Class<?> view = Class.forName(viewName, true, host);
            return view.getConstructor(load(host, TEXT)).newInstance(text(host, title));
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": 宿主加载器里没有 " + viewName
                    + "（预编译屏幕类缺失）", absent);
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException failed) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + viewName + " 建不起来: " + failed, failed);
        } catch (InvocationTargetException threw) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + viewName + " 构造函数抛出: "
                    + threw.getCause(), threw.getCause());
        }
    }

    /** 在原版屏上加一个按钮（{@code Button.builder(...).bounds(...).build()} + {@code addDrawableChild}）。 */
    static void addButton(Object screen, String label, int x, int y, int width, int height, Runnable action) {
        ClassLoader host = HostLoaderHandle.get();
        Class<?> pressActionType = load(host, PRESS_ACTION);
        Object press = pressAction(pressActionType, action);
        Object builder = invoke(
                method(load(host, BUTTON), "method_46430", load(host, TEXT), pressActionType), null,
                text(host, label), press);
        Object sized = invoke(
                method(builder.getClass(), "method_46434", int.class, int.class, int.class, int.class),
                builder, x, y, width, height);
        Object button = invoke(method(sized.getClass(), "method_46431"), sized);
        invoke(declaredMethod(screen.getClass(), "method_37063", load(host, DRAWABLE)), screen, button);
    }

    /**
     * 沿类链按「名字 + 形参」取成员，**含 protected/private，并放开访问**。
     *
     * <p>为什么不能用 {@link Class#getMethod}：原版把 {@code addDrawableChild}（{@code method_37063}）声明成
     * {@code protected}，{@code getMethod} 只认 public，于是「我们按名+形参去反射一个父类的受保护方法」必然失败。
     * 真实事故：点 {@code + Mods} → {@code method_37063 不存在（形参 1 个）} → 异常穿过 {@code mouseClicked}
     * 打死客户端（玩家看到的是「点一下就保存世界然后退出」）。
     */
    static Method declaredMethod(Class<?> owner, String name, Class<?>... parameters) {
        for (Class<?> type : MemberResolver.chain(owner)) {
            for (Method candidate : type.getDeclaredMethods()) {
                if (!name.equals(candidate.getName())
                        || !java.util.Arrays.equals(candidate.getParameterTypes(), parameters)) {
                    continue;
                }
                candidate.setAccessible(true);
                return candidate;
            }
        }
        throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + owner.getName() + "." + name
                + " 不存在（形参 " + parameters.length + " 个）");
    }

    /** 退回标题屏：原版默认会退到「没有任何屏幕」，玩家只看到黑屏。 */
    static void returnToTitle() {
        ClassLoader host = HostLoaderHandle.get();
        Object client = invoke(method(load(host, CLIENT), "method_1551"), null);
        Object title = construct(constructor(load(host, TITLE_SCREEN)));
        invoke(method(client.getClass(), "method_1507", load(host, SCREEN)), client, title);
    }

    /** 失败的可读汇：一条带码台账 + 一行 stdout。闸门认这个名字，保证「按了没反应」不是静默降级。 */
    static void reportDefect(String detail) {
        dev.unimute.host.HostBridge.recordGap(SCREEN_UNRESOLVED, detail);
        System.out.println(detail);
    }

    /**
     * 按钮动作：调 {@code action}；失败时打一行码再抛出去——按下按钮什么都没发生是最坏的形态。
     */
    static Object pressAction(Class<?> pressActionType, Runnable action) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            if (method.getDeclaringClass() != Object.class) {
                try {
                    action.run();
                } catch (RuntimeException | LinkageError failed) {
                    // 这里不许抛：调用栈上面就是原版的 render/input 回调，一抛就是整个客户端死在玩家一次正常点击上。
                    // 但「按了没反应」不能静默：留码、进台账（启动摘要能看到）。
                    reportDefect(SCREEN_UNRESOLVED + ": 按钮动作失败（已记缺口，不往上抛）" + failed);
                }
                return method.getReturnType() == void.class ? null : Boolean.TRUE;
            }
            if (method.getReturnType() == void.class) {
                return null;
            }
            if (method.getReturnType() == boolean.class) {
                return Boolean.FALSE;
            }
            if (method.getReturnType() == int.class) {
                return 0;
            }
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": PressAction 出现未预期的成员 " + method.getName()
                    + " 返回类型 " + method.getReturnType().getName());
        };
        return Proxy.newProxyInstance(HostLoaderHandle.get(), new Class<?>[] {pressActionType}, handler);
    }

    /** 原版文本组件（{@code Component.literal}）。 */
    static Object text(ClassLoader host, String value) {
        return invoke(method(load(host, TEXT), "method_43470", String.class), null, value);
    }

    // ---- 反射小件 ----

    /** 屏幕字段里的 {@code int}：类型不对就带码抛，不做隐式转换。 */
    static int intField(Object target, String name) {
        Object value = field(target, name);
        if (value instanceof Integer number) {
            return number;
        }
        throw new IllegalStateException(SCREEN_UNRESOLVED + ": 字段 " + name + " 不是 int，实际 "
                + (value == null ? "null" : value.getClass().getName()));
    }

    /**
     * 读一个字段：沿父类链按名字找，**先 {@code setAccessible(true)} 再读**。
     *
     * <p>为什么要先说这一句：{@code class_437.field_22793}（字体）与 {@code field_22789/field_22790}（宽高）
     * 在原版里是 {@code protected}，反射读非 public 成员不放开访问就是 {@code IllegalAccessException}。
     * 真实事故：那一抛发生在 {@code init}，而这正是窗口尺寸变化会反复调的地方，于是它把整场启动打死了。
     */
    static Object field(Object target, String name) {
        for (Class<?> owner = target.getClass(); owner != null; owner = owner.getSuperclass()) {
            for (java.lang.reflect.Field candidate : owner.getDeclaredFields()) {
                if (!name.equals(candidate.getName())) {
                    continue;
                }
                candidate.setAccessible(true);
                try {
                    return candidate.get(target);
                } catch (IllegalAccessException blocked) {
                    throw new IllegalStateException(SCREEN_UNRESOLVED + ": 字段 " + name
                            + " 放开访问后仍然不可读（" + owner.getName() + "）", blocked);
                }
            }
        }
        throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + target.getClass().getName() + " 上没有字段 " + name);
    }

    static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(
                    SCREEN_UNRESOLVED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）", absent);
        }
    }

    static Method method(Class<?> owner, String name, Class<?>... parameters) {
        try {
            return owner.getMethod(name, parameters);
        } catch (NoSuchMethodException missing) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + owner.getName() + "." + name
                    + " 不存在（形参 " + parameters.length + " 个）", missing);
        }
    }

    static Constructor<?> constructor(Class<?> owner, Class<?>... parameters) {
        try {
            return owner.getConstructor(parameters);
        } catch (NoSuchMethodException missing) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + owner.getName() + " 上找不到这个构造器", missing);
        }
    }

    static Object construct(Constructor<?> constructor, Object... arguments) {
        try {
            return constructor.newInstance(arguments);
        } catch (InstantiationException | IllegalAccessException | InvocationTargetException broken) {
            throw new IllegalStateException(WRITE_FAILED + ": 构造 " + constructor.getDeclaringClass().getName()
                    + " 失败: " + broken, broken);
        }
    }

    static Object invoke(Method method, Object target, Object... arguments) {
        try {
            return method.invoke(target, arguments);
        } catch (IllegalAccessException blocked) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + method.getName() + " 不可访问", blocked);
        } catch (InvocationTargetException thrown) {
            throw new IllegalStateException(SCREEN_UNRESOLVED + ": " + method.getName() + " 抛出 " + thrown.getCause(),
                    thrown.getCause());
        }
    }
}
