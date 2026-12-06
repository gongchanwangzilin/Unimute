package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.patch.ProgrammaticDonors;
import dev.unimute.inject.patch.ClassPatchAppender;
import dev.unimute.inject.patch.ForgeVanillaPatchTable;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code EnchantmentCategory.create(String, Predicate)} 的**语义**：造出来的实例必须按传入的 predicate 判。
 *
 * <p>为什么不能只断言「字节里有 create」：那证明的是我们写了这个方法，不是模组拿到的东西对。
 * 这一档最贵的失败形态恰好是「方法在、语义错」——模组 {@code create("gohei", item -> ...)} 拿到一个不按
 * predicate 判的分类，附魔在游戏里悄悄不生效，而日志里一切正常，账最后算到模组头上。
 *
 * <p>所以这里把真补丁流水线跑两遍：
 * <ol>
 *   <li>{@link ClassTransforms}（摘类级 {@code ACC_ABSTRACT}）——原版这个枚举是抽象的，不摘就不能 {@code new}；</li>
 *   <li>{@link ClassPatchAppender} 用**真实的程序化 donor 与真实的补丁表那一行**把成员补上去。</li>
 * </ol>
 * 目标字节是一份与 {@code class_1886} 同形的最小枚举（抽象 + 一条 {@code method_8177} + 空的
 * {@code values()}），在子加载器里被 {@code defineClass}，然后反射调 {@code create}。用合成目标而不是原版
 * 字节，是因为原版那个类的 {@code <clinit>} 会实例化 14 个常量子类，把整棵 MC 继承链拖进来；这里要验的是
 * 补丁后的语义，不是原版常量表。
 */
class EnchantmentCategoryCreateSemanticsTest {

    private static final String TARGET = "net/minecraft/class_1886";
    private static final String ITEM = "net/minecraft/class_1792";
    private static final String CREATE = "create";
    private static final String CREATE_DESCRIPTOR =
            "(Ljava/lang/String;Ljava/util/function/Predicate;)Lnet/minecraft/class_1886;";
    private static final String CAN_ENCHANT = "method_8177";
    private static final String CAN_ENCHANT_DESCRIPTOR = "(Lnet/minecraft/class_1792;)Z";

    @Test
    void aCreatedCategoryAnswersCanEnchantWithThePredicateItWasGiven() throws Exception {
        Class<?> category = patchedCategory();
        Class<?> item = category.getClassLoader().loadClass("net.minecraft.class_1792");
        Method create = category.getMethod(CREATE, String.class, Predicate.class);
        Method canEnchant = category.getMethod(CAN_ENCHANT, item);
        Object instance = item.getDeclaredConstructor().newInstance();

        @SuppressWarnings("unchecked")
        Predicate<Object> acceptsEverything = candidate -> true;
        Object gohei = create.invoke(null, "gohei", acceptsEverything);
        assertEquals("gohei", ((Enum<?>) gohei).name(),
                "名字必须由调用方给的那个串设进 Enum（Forge 的可扩展枚举语义），实际: " + gohei);
        assertEquals(Boolean.TRUE, canEnchant.invoke(gohei, instance),
                "predicate 返回 true 时 canEnchant 必须为 true——把它写成常量 false 的实现也能编过，"
                        + "但模组的功能会静默消失");

        @SuppressWarnings("unchecked")
        Predicate<Object> acceptsNothing = candidate -> false;
        Object bar = create.invoke(null, "bar", acceptsNothing);
        assertEquals(Boolean.FALSE, canEnchant.invoke(bar, instance),
                "predicate 返回 false 时 canEnchant 必须为 false");
        assertEquals(Boolean.TRUE, canEnchant.invoke(gohei, instance),
                "两个分类各持自己的 delegate：第二个 create 不许覆盖第一个的判据");
        assertNotSame(gohei, bar, "每次 create 是一个新实例，不是同一个常量");
    }

    @Test
    void theClassLevelAbstractFlagAndTheAbstractMethodAreBothGone() throws Exception {
        Class<?> category = patchedCategory();
        assertFalse(java.lang.reflect.Modifier.isAbstract(category.getModifiers()),
                "原版是 ACC_ABSTRACT：不摘掉就 new 不了，create 一调就是 InstantiationError");
        Method canEnchant = category.getMethod(CAN_ENCHANT, category.getClassLoader()
                .loadClass("net.minecraft.class_1792"));
        assertFalse(java.lang.reflect.Modifier.isAbstract(canEnchant.getModifiers()),
                "canEnchant 还抽象的话，create 造出来的实例一调就是 AbstractMethodError");
    }

    // ---------------------------------------------------------------- 流水线

    /** 合成目标 → 白名单摘位 → 真实补丁表那一行 + 真实程序化 donor → 子加载器定义。 */
    private static Class<?> patchedCategory() throws Exception {
        byte[] target = ClassTransforms.apply(TARGET, syntheticEnum());
        byte[] donor = ProgrammaticDonors.bytes(ProgrammaticDonors.ENCHANTMENT_CATEGORY)
                .orElseThrow(() -> new AssertionError("程序化 donor 取不到 " + ProgrammaticDonors.ENCHANTMENT_CATEGORY));
        ClassPatchAppender.Result result =
                ClassPatchAppender.apply(target, donor, ForgeVanillaPatchTable.membersOf(TARGET));
        assertTrue(result.applied(), "补丁没落上: " + result.code() + " " + result.detail());

        Map<String, byte[]> classes = new LinkedHashMap<>();
        classes.put(TARGET, result.bytes());
        classes.put(ITEM, stubItem());
        return new MapLoader(classes).loadClass("net.minecraft.class_1886");
    }

    /** 与 {@code class_1886} 同形的最小枚举：PUBLIC|ABSTRACT|ENUM、一条抽象 canEnchant、空的 {@code $VALUES}。 */
    private static byte[] syntheticEnum() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_SUPER | Opcodes.ACC_ENUM,
                TARGET, null, "java/lang/Enum", null);
        writer.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                "$VALUES", "[Lnet/minecraft/class_1886;", null, null).visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PRIVATE, "<init>", "(Ljava/lang/String;I)V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitVarInsn(Opcodes.ALOAD, 1);
        ctor.visitVarInsn(Opcodes.ILOAD, 2);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Enum", "<init>", "(Ljava/lang/String;I)V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor values = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "values",
                "()[Lnet/minecraft/class_1886;", null, null);
        values.visitCode();
        values.visitFieldInsn(Opcodes.GETSTATIC, TARGET, "$VALUES", "[Lnet/minecraft/class_1886;");
        values.visitInsn(Opcodes.ARETURN);
        values.visitMaxs(0, 0);
        values.visitEnd();

        writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, CAN_ENCHANT,
                CAN_ENCHANT_DESCRIPTOR, null, null).visitEnd();

        MethodVisitor clinit = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitInsn(Opcodes.ICONST_0);
        clinit.visitTypeInsn(Opcodes.ANEWARRAY, TARGET);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, TARGET, "$VALUES", "[Lnet/minecraft/class_1886;");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] stubItem() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
                ITEM, null, "java/lang/Object", null);
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 只回答夹具里那几个类；其余交给平台加载器（{@code java.lang.Enum}、{@code java.util.function.*}）。 */
    private static final class MapLoader extends ClassLoader {

        private final Map<String, byte[]> classes;

        MapLoader(Map<String, byte[]> classes) {
            super(ClassLoader.getPlatformClassLoader());
            this.classes = Map.copyOf(classes);
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = classes.get(name.replace('.', '/'));
            if (bytes == null) {
                throw new ClassNotFoundException(name + " 不在夹具里");
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
