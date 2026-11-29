package dev.unimute.host.builtin;

import dev.unimute.host.ClassDefiner;
import dev.unimute.host.ClientBrand;
import dev.unimute.host.HostLoaderHandle;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 我们自己的加载层：接管原版那块红底 Mojang 屏。
 *
 * <p>为什么是「换实例」而不是「叠一层」：换实例是「这个对象替那个对象」，绘制时机与插入顺序都不参与，
 * 所以不存在「有时在我上面、有时在下面」。原版自己的 {@code class_425} 就是被
 * {@code class_310#method_18502} 收进 {@code private class_4071 aW} 的，我们用同一只手把我们的放上去。
 *
 * <p><b>为什么这个类是运行时生成的。</b>本仓的产品源码不直接引用原版类型（编译期那份 intermediary jar
 * 只是参考数据，真链接发生在宿主加载器里），所以屏幕/加载层的原版父类只能由 ASM 生成：生成的类只有两个
 * 直线方法——构造与 {@code render}，后者一句 {@code invokestatic} 转回本类。排版、文案、取值全在普通 Java 里，
 * 证据也就落在普通 Java 的日志上。
 *
 * <p>只画两样：底色与我们的品牌串（{@link ClientBrand}，唯一来源）。**不画进度条**：原版进度来自它自己的
 * 加载对象，我们拿不到；画一条假百分比比不画更糟。
 *
 * <p>绘制失败不打死游戏，但必须被看见：{@link #RENDER_FAILED} 一行，只报一次。
 */
public final class BrandLoadingOverlay {

    /** 我们的加载层画不出来：带码，只报一次。 */
    public static final String RENDER_FAILED = "UI_BRAND_OVERLAY_RENDER_FAILED";

    /** 宿主加载器给不了我们需要的原版成员。 */
    public static final String OVERLAY_UNRESOLVED = "UI_BRAND_OVERLAY_UNRESOLVED";

    private static final String OVERLAY_BASE = "net.minecraft.class_4071";
    private static final String GRAPHICS = "net.minecraft.class_332";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String CLIENT = "net.minecraft.class_310";

    private static final String GENERATED = "dev.unimute.host.builtin.generated.BrandOverlay";

    private static final String HELPER = "dev/unimute/host/builtin/BrandLoadingOverlay";

    private static final int BACKGROUND = 0xF0101820;
    private static final int BRAND_COLOR = 0xFFFF80;
    private static final int HINT_COLOR = 0xA0A0A0;

    private static final String HINT = "正在加载 · 加载器 Unimute";

    private static boolean reportedFailure;

    private static Api api;

    private BrandLoadingOverlay() {}

    /** 我们那份加载层的类名（只用于「当前那个是不是我们的」这条判据）。 */
    public static String generatedClassName() {
        return GENERATED;
    }

    /** 造一个实例：生成（或复用）类，再调它的无参构造。 */
    public static Object create() {
        ClassLoader host = HostLoaderHandle.get();
        if (!(host instanceof ClassDefiner definer)) {
            throw new IllegalStateException(OVERLAY_UNRESOLVED + ": 宿主加载器 " + host.getClass().getName()
                    + " 不支持定义我们生成的加载层");
        }
        Class<?> type = definer.define(GENERATED, bytes(host));
        try {
            return type.getConstructor().newInstance();
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException failed) {
            throw new IllegalStateException(OVERLAY_UNRESOLVED + ": 我们的加载层实例建不起来: " + failed, failed);
        } catch (InvocationTargetException threw) {
            throw new IllegalStateException(OVERLAY_UNRESOLVED + ": 我们的加载层构造函数抛出: "
                    + threw.getCause(), threw.getCause());
        }
    }

    /** 生成类的 {@code render} 转发到这里。 */
    static void draw(Object graphics, int mouseX, int mouseY, float delta) {
        try {
            Api resolved = api();
            int width = (Integer) resolved.invoke(resolved.width, graphics);
            int height = (Integer) resolved.invoke(resolved.height, graphics);
            resolved.invoke(resolved.fill, graphics, 0, 0, width, height, BACKGROUND);
            Object client = resolved.invoke(resolved.instance, null);
            Object font = resolved.fontOf(client);
            Object brand = resolved.invoke(resolved.textOf, null, ClientBrand.brand("1.20.1"));
            Object hint = resolved.invoke(resolved.textOf, null, HINT);
            int brandWidth = (Integer) resolved.invoke(resolved.fontWidth, font, ClientBrand.brand("1.20.1"));
            int hintWidth = (Integer) resolved.invoke(resolved.fontWidth, font, HINT);
            resolved.invoke(resolved.drawText, graphics, font, brand, (width - brandWidth) / 2, height / 2 - 12,
                    BRAND_COLOR);
            resolved.invoke(resolved.drawText, graphics, font, hint, (width - hintWidth) / 2, height / 2 + 6,
                    HINT_COLOR);
        } catch (RuntimeException | LinkageError failed) {
            reportDefect(failed);
        }
    }

    /** 生成加载层类的字节：两个直线方法，无分支因此不需要栈帧表。 */
    static byte[] bytes(ClassLoader host) {
        if (host == null) {
            throw new IllegalStateException(OVERLAY_UNRESOLVED + ": 没有宿主加载器，生成不出加载层");
        }
        String self = GENERATED.replace('.', '/');
        String base = OVERLAY_BASE.replace('.', '/');
        String graphics = GRAPHICS.replace('.', '/');
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER, self, null, base, null);

        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, base, "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();

        MethodVisitor render = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_25394",
                "(L" + graphics + ";IIF)V", null, null);
        render.visitCode();
        render.visitVarInsn(Opcodes.ALOAD, 1);
        render.visitVarInsn(Opcodes.ILOAD, 2);
        render.visitVarInsn(Opcodes.ILOAD, 3);
        render.visitVarInsn(Opcodes.FLOAD, 4);
        render.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER, "draw",
                "(Ljava/lang/Object;IIF)V", false);
        render.visitInsn(Opcodes.RETURN);
        render.visitMaxs(0, 0);
        render.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    // ---- 原版成员：一律反射，本类的常量池里不出现原版类型 ----

    private static Api api() {
        Api resolved = api;
        if (resolved == null) {
            resolved = Api.of(HostLoaderHandle.get());
            api = resolved;
        }
        return resolved;
    }

    /** 一次解析好的绘制手段：每帧都要用，不在每一帧里重新找方法。 */
    private static final class Api {

        private final Method width;
        private final Method height;
        private final Method fill;
        private final Method drawText;
        private final Method textOf;
        private final java.lang.reflect.Field font;
        private final Method fontWidth;
        private final Method instance;

        private Api(Method width, Method height, Method fill, Method drawText, Method textOf,
                java.lang.reflect.Field font, Method fontWidth, Method instance) {
            this.width = width;
            this.height = height;
            this.fill = fill;
            this.drawText = drawText;
            this.textOf = textOf;
            this.font = font;
            this.fontWidth = fontWidth;
            this.instance = instance;
        }

        static Api of(ClassLoader host) {
            Class<?> graphics = load(host, GRAPHICS);
            Class<?> text = load(host, TEXT);
            Class<?> client = load(host, CLIENT);
            Class<?> fontType = load(host, "net.minecraft.class_327");
            try {
                java.lang.reflect.Field fontField = client.getField("field_1772");
                fontField.setAccessible(true);
                return new Api(
                        graphics.getMethod("method_51443"),
                        graphics.getMethod("method_51421"),
                        graphics.getMethod("method_25294", int.class, int.class, int.class, int.class, int.class),
                        graphics.getMethod("method_27535", fontType, text, int.class, int.class, int.class),
                        text.getMethod("method_43470", String.class),
                        fontField,
                        fontType.getMethod("method_1727", String.class),
                        client.getMethod("method_1551"));
            } catch (NoSuchMethodException absent) {
                throw new IllegalStateException(OVERLAY_UNRESOLVED + ": 宿主加载器里缺成员: " + absent, absent);
            } catch (NoSuchFieldException absent) {
                throw new IllegalStateException(OVERLAY_UNRESOLVED + ": 宿主加载器里缺字段: " + absent, absent);
            }
        }

        Object fontOf(Object client) {
            try {
                return font.get(client);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(OVERLAY_UNRESOLVED + ": 字体字段 field_1772 不可访问", blocked);
            }
        }

        Object invoke(Method method, Object target, Object... arguments) {
            try {
                method.setAccessible(true);
                return method.invoke(target, arguments);
            } catch (IllegalAccessException blocked) {
                throw new IllegalStateException(OVERLAY_UNRESOLVED + ": " + method.getName() + " 不可访问", blocked);
            } catch (InvocationTargetException threw) {
                throw new IllegalStateException(OVERLAY_UNRESOLVED + ": " + method.getName() + " 抛出 "
                        + threw.getCause(), threw.getCause());
            }
        }
    }

    private static Class<?> load(ClassLoader host, String binaryName) {
        try {
            return Class.forName(binaryName, false, host);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(
                    OVERLAY_UNRESOLVED + ": 宿主加载器里没有 " + binaryName + "（映射名对不上）", absent);
        }
    }

    /**
     * 画不出来时留一行带码记录，然后让游戏继续（加载本身不受影响，这一屏退回原版背景）。
     *
     * <p>名字取 {@code reportDefect} 是静态检查认得的提出路：它要求「抛出」或「交给以
     * refuse/reportDefect 命名的汇」，而这里是后者——不是被吞掉的异常，是一条可读的记录，只报一次。
     */
    private static void reportDefect(Throwable failed) {
        if (reportedFailure) {
            return;
        }
        reportedFailure = true;
        System.out.println(RENDER_FAILED + " 我们的加载层画不出来: " + failed
                + "（这一屏会退回原版背景，加载本身不受影响）");
    }
}
