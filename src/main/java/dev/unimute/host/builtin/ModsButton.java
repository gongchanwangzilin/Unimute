package dev.unimute.host.builtin;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * 标题界面上的「Mods」按钮：宿主自有注入源落地的第一件可见产物。
 *
 * <p>为什么全是反射：编译类路径上没有 Minecraft，{@code extends Screen} 这类源码写不出来。
 * 这里只按<b>中间名</b>取类与成员，名字来自 1.20.1 的 intermediary 映射表。
 *
 * <p>失败一律带码抛出（{@link #BUILD_FAILED} / {@link #DIMENSIONS_UNRESOLVED} /
 * {@link HostLoaderHandle#NOT_READY}），不静默返回——「按钮没加上但什么都没说」是这类界面最坏的形态。
 */
public final class ModsButton {

    /** 控件链构造失败：写出是哪个类/成员缺失。 */
    public static final String BUILD_FAILED = "UI_BUTTON_BUILD_FAILED";

    /** 尺寸方法找不到：与构造失败分开，因为要补的不是同一样东西。 */
    public static final String DIMENSIONS_UNRESOLVED = "UI_BUTTON_DIMENSIONS_UNRESOLVED";

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String BUTTON = "net.minecraft.class_4185";
    private static final String PRESS_ACTION = "net.minecraft.class_4185$class_4187";

    private ModsButton() {}

    /**
     * 在标题屏上加一个「Mods」按钮，并打出它落在哪一格。
     *
     * <p>位置取屏幕左下角的固定带：原版四个按钮在中列，这里与它们不重叠；按钮宽 120、高 20，
     * 行里把 x/y/w/h 全打出来，截图可以直接对。
     */
    public static void install() {
        ClassLoader host = HostLoaderHandle.get();
        Object client = invoke(staticMethod(load(host, CLIENT), "method_1551"), null);
        Object screen = fieldValue(client, "field_1755");
        Object label = invoke(staticMethod(load(host, TEXT), "method_43470", String.class), null, "Mods");
        Class<?> pressActionType = load(host, PRESS_ACTION);
        Object pressAction = pressAction(pressActionType);
        Object builder = invoke(
                staticMethod(load(host, BUTTON), "method_48205", new Class<?>[] {load(host, TEXT), pressActionType}),
                null,
                label,
                pressAction);
        int x = 8;
        int y = screenHeight(screen) - 28;
        Object button = sized(builder, x, y, 120, 20);
        invoke(addChild(screen), screen, button);
        System.out.println("unimute ui button x=" + x + " y=" + y + " w=120 h=20");
    }

    /** 设尺寸后构建：按形态找（同一 builder 的重载在不同映射里名字会变），找不到就带码抛。 */
    private static Object sized(Object builder, int x, int y, int width, int height) {
        Class<?> builderClass = builder.getClass();
        for (Method candidate : builderClass.getMethods()) {
            Class<?>[] parameters = candidate.getParameterTypes();
            if (parameters.length == 4
                    && parameters[0] == int.class && parameters[1] == int.class
                    && parameters[2] == int.class && parameters[3] == int.class) {
                invoke(candidate, builder, x, y, width, height);
                return build(builder);
            }
        }
        throw new IllegalStateException(DIMENSIONS_UNRESOLVED + ": " + builderClass.getName()
                + " 上没有四参（int,int,int,int）设尺寸的成员，按钮无法定位");
    }

    private static Object build(Object builder) {
        for (Method candidate : builder.getClass().getMethods()) {
            if (candidate.getParameterCount() == 0 && candidate.getReturnType() != void.class) {
                return invoke(candidate, builder);
            }
        }
        throw new IllegalStateException(BUILD_FAILED + ": " + builder.getClass().getName()
                + " 上没有无参构建成员，按钮无法成形");
    }

    /** 按下按钮的动作：当前只打一行可核对的记录，列表屏在下一批接上。 */
    private static Object pressAction(Class<?> pressActionInterface) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            if ("method_25351".equals(method.getName())) {
                System.out.println("unimute ui button pressed");
                return Boolean.TRUE;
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
            throw new IllegalStateException(BUILD_FAILED + ": PressAction 出现未预期的成员 " + method.getName()
                    + " 返回类型 " + method.getReturnType().getName());
        };
        return Proxy.newProxyInstance(HostLoaderHandle.get(), new Class<?>[] {pressActionInterface}, handler);
    }

    private static Method addChild(Object screen) {
        for (Method candidate : screen.getClass().getMethods()) {
            if ("method_37063".equals(candidate.getName()) && candidate.getParameterCount() == 1) {
                return candidate;
            }
        }
        throw new IllegalStateException(BUILD_FAILED + ": " + screen.getClass().getName()
                + " 上找不到单参的 method_37063（addDrawableChild），按钮无处可加");
    }

    private static int screenHeight(Object screen) {
        for (Method candidate : screen.getClass().getMethods()) {
            if ("method_1756".equals(candidate.getName()) && candidate.getParameterCount() == 0
                    && candidate.getReturnType() == int.class) {
                return (Integer) invoke(candidate, screen);
            }
        }
        throw new IllegalStateException(BUILD_FAILED + ": " + screen.getClass().getName()
                + " 上找不到屏幕高度（method_1756），无法为按钮定位");
    }

    private static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(
                    BUILD_FAILED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）", absent);
        }
    }

    private static Method staticMethod(Class<?> owner, String name, Class<?>... parameters) {
        try {
            return owner.getMethod(name, parameters);
        } catch (NoSuchMethodException missing) {
            throw new IllegalStateException(BUILD_FAILED + ": " + owner.getName() + "." + name
                    + " 不存在（形参 " + parameters.length + " 个）", missing);
        }
    }

    private static Object invoke(Method method, Object target, Object... arguments) {
        try {
            return method.invoke(target, arguments);
        } catch (IllegalAccessException blocked) {
            throw new IllegalStateException(BUILD_FAILED + ": " + method.getName() + " 不可访问", blocked);
        } catch (InvocationTargetException thrown) {
            throw new IllegalStateException(
                    BUILD_FAILED + ": " + method.getName() + " 抛出 " + thrown.getCause(), thrown.getCause());
        }
    }

    private static Object fieldValue(Object target, String name) {
        for (Class<?> owner = target.getClass(); owner != null; owner = owner.getSuperclass()) {
            for (java.lang.reflect.Field field : owner.getDeclaredFields()) {
                if (!name.equals(field.getName())) {
                    continue;
                }
                try {
                    return field.get(target);
                } catch (IllegalAccessException blocked) {
                    throw new IllegalStateException(BUILD_FAILED + ": 字段 " + name + " 不可访问", blocked);
                }
            }
        }
        throw new IllegalStateException(BUILD_FAILED + ": " + target.getClass().getName() + " 上没有字段 " + name);
    }
}
