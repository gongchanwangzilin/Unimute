package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code ForgeMod} 六个 attribute 的取值用例：描述键、默认值、区间、syncable 四样都比。
 *
 * <p>为什么断言取值而不是断言「字段存在」：模组读的是 {@code .get().getDefaultValue()} 这类数值，
 * 字段在、值错了是<b>静默错</b>（玩家手感不对，日志里什么都没有）。名字与数值都照抄 47.4.28 universal jar 的
 * {@code <clinit>} 与 {@code lambda$static$2..$7}，可用
 * {@code python ~/.capy/work/patchface/cdec.py <jar> net/minecraftforge/common/ForgeMod.class 'lambda$static$3'}
 * 重跑复核。
 *
 * <p><b>为什么读编译产物字节，而不反射调工厂。</b>反射版本在 CI 上真红过（{@code #404} 的
 * {@code 1ddc11a6e}）：{@code ForgeMod.class.getDeclaredMethod(...)} 会把<b>全部</b>方法的返回类型解析一遍，
 * 于是 {@code java.lang.NoClassDefFoundError: net/minecraft/class_1320}——测试的<b>运行期</b>类路径里没有
 * 客户端 jar（那些类型只在真机由游戏提供）。这是本仓所有垫片用例共同的前提，所以这里照
 * {@code DeferredRegisterSurfaceTest} 的做法按资源名读 {@code .class}，不写类字面量、不触发加载。
 *
 * <p>读的是哪一段字节：六个 {@code static class_1320 xxx()} 工厂把四个常量压栈后交给 {@code ranged}，
 * 而 {@code ranged} 是唯一的构造点（{@code new class_1329(...).method_26829(true)}）。所以
 * 「名/默认值/区间」断在各自的工厂体里，「syncable」断在 {@code ranged} 里——两处都是产品真正执行的字节。
 *
 * <p>两处按字段名猜必错的点在这里写成断言：名牌距离的描述键带 {@code tag}（{@code forge.name_tag_distance}），
 * 而台阶加成不带 {@code addition}（{@code forge.step_height}）。
 */
class ForgeModAttributesTest {

    private static final String OWNER = "net/minecraftforge/common/ForgeMod";
    private static final String CLASS_1320 = "net/minecraft/class_1320";
    private static final String CLASS_1329 = "net/minecraft/class_1329";

    /** 工厂自己的描述符：无参、返回 {@code Attribute}。 */
    private static final String FACTORY_DESCRIPTOR = "()L" + CLASS_1320 + ";";

    /** {@code ranged} 的描述符：四个常量进去，一个 attribute 出来。 */
    private static final String RANGED_DESCRIPTOR = "(Ljava/lang/String;DDD)L" + CLASS_1320 + ";";

    @Test
    void swimSpeedMatchesUpstream() throws IOException {
        assertAttribute("swimSpeed", "forge.swim_speed", 1.0D, 0.0D, 1024.0D);
    }

    @Test
    void nameTagDistanceIsSpelledWithTag() throws IOException {
        assertAttribute("nameTagDistance", "forge.name_tag_distance", 64.0D, 0.0D, 64.0D);
        assertTrue(description("nameTagDistance").contains("tag"),
                "描述键是 forge.name_tag_distance（带 tag），按字段名写成 nametag 就与上游本地化对不上");
    }

    @Test
    void entityGravityMatchesUpstream() throws IOException {
        assertAttribute("entityGravity", "forge.entity_gravity", 0.08D, -8.0D, 8.0D);
    }

    @Test
    void blockReachMatchesUpstream() throws IOException {
        assertAttribute("blockReach", "forge.block_reach", 4.5D, 0.0D, 1024.0D);
    }

    @Test
    void entityReachMatchesUpstream() throws IOException {
        assertAttribute("entityReach", "forge.entity_reach", 3.0D, 0.0D, 1024.0D);
    }

    @Test
    void stepHeightIsSpelledWithoutAddition() throws IOException {
        assertAttribute("stepHeightAddition", "forge.step_height", 0.0D, -512.0D, 512.0D);
        assertTrue(!description("stepHeightAddition").contains("addition"),
                "描述键是 forge.step_height（不带 addition），照字段名写会与上游本地化对不上");
    }

    @Test
    void everyAttributeIsSyncable() throws IOException {
        List<String> ops = ops("ranged", RANGED_DESCRIPTOR);
        // 接收者的静态类型是 class_1329，而 member 声明在 class_1320 上：owner 两种都收，名字+描述符是判据
        String syncableSuffix = ".method_26829(Z)L" + CLASS_1320 + ";";
        int call = -1;
        for (int i = 0; i < ops.size(); i++) {
            if (ops.get(i).endsWith(syncableSuffix)) {
                call = i;
                break;
            }
        }
        assertTrue(call >= 0,
                "六个 attribute 上游都走 method_26829(true)（RangedAttribute#setSyncable）：不同步的话"
                        + "客户端与服务端的属性值会各算各的。ranged 的实际指令：" + ops);
        assertTrue(ops.subList(0, call).contains("i:1"),
                "传给 setSyncable 的必须是 true，否则同步根本不会打开。ranged 的实际指令：" + ops);
        assertTrue(ops.contains("c:" + CLASS_1329 + ".<init>(Ljava/lang/String;DDD)V"),
                "构造点必须是上游那个 RangedAttribute(String,double,double,double)，实际指令：" + ops);
    }

    /** 描述键 + 默认值 + 区间都比：三样都是模组真正读的数，也是上游 {@code RangedAttribute} 的三个参数。 */
    private static void assertAttribute(String factory, String description, double defaultValue,
            double minimum, double maximum) throws IOException {
        List<String> ops = ops(factory, FACTORY_DESCRIPTOR);
        assertEquals(List.of("s:" + description), strings(ops),
                factory + " 的描述键必须是上游那一个（本地化按它查），实际指令：" + ops);
        List<Double> numbers = numbers(ops);
        assertEquals(3, numbers.size(), factory + " 必须把默认值与两端区间三个数都交给 ranged，实际：" + numbers);
        assertEquals(defaultValue, numbers.get(0), 1.0E-9D, factory + " 的默认值（上游 RangedAttribute 第二参数）");
        assertEquals(minimum, numbers.get(1), 1.0E-9D, factory + " 的区间下界（上游第三参数）");
        assertEquals(maximum, numbers.get(2), 1.0E-9D, factory + " 的区间上界（上游第四参数）");
        assertTrue(ops.contains("c:" + OWNER + ".ranged" + RANGED_DESCRIPTOR),
                factory + " 必须经由统一的 ranged 构造点（syncable 就断在那里），实际指令：" + ops);
    }

    private static String description(String factory) throws IOException {
        List<String> strings = strings(ops(factory, FACTORY_DESCRIPTOR));
        assertEquals(1, strings.size(), factory + " 只该压一个字符串常量（描述键），实际：" + strings);
        return strings.get(0);
    }

    private static List<String> strings(List<String> ops) {
        return ops.stream().filter(op -> op.startsWith("s:")).map(op -> op.substring(2)).toList();
    }

    private static List<Double> numbers(List<String> ops) {
        return ops.stream().filter(op -> op.startsWith("d:")).map(op -> Double.parseDouble(op.substring(2)))
                .toList();
    }

    /**
     * 一个方法体的指令序列，按出现顺序，只留我们关心的三类：字符串常量、数值常量、方法调用。
     *
     * <p>{@code DCONST_0}/{@code DCONST_1} 记成 {@code d:0.0}/{@code d:1.0}，{@code ICONST_1} 记成 {@code i:1}：
     * javac 对 {@code 0.0} 与 {@code 1.0} 不压常量池，走这两条单字节指令，漏认就等于漏了半个区间。
     */
    private static List<String> ops(String name, String descriptor) throws IOException {
        List<String> ops = new ArrayList<>();
        String wanted = name + descriptor;
        byte[] bytes;
        // 按资源名读，不写类字面量：类字面量会触发加载，而这里的前提是不依赖运行期类路径
        try (InputStream in = ForgeModAttributesTest.class.getClassLoader()
                .getResourceAsStream(OWNER + ".class")) {
            if (in == null) {
                throw new IllegalStateException("读不到 " + OWNER + " 的编译产物字节，用例无法判断取值");
            }
            bytes = in.readAllBytes();
        }
        boolean[] found = {false};
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String methodName, String methodDescriptor,
                    String signature, String[] exceptions) {
                if (!wanted.equals(methodName + methodDescriptor)) {
                    return null;
                }
                found[0] = true;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof String text) {
                            ops.add("s:" + text);
                        } else if (value instanceof Double number) {
                            ops.add("d:" + number);
                        }
                    }

                    @Override
                    public void visitInsn(int opcode) {
                        if (opcode == Opcodes.DCONST_0) {
                            ops.add("d:0.0");
                        } else if (opcode == Opcodes.DCONST_1) {
                            ops.add("d:1.0");
                        } else if (opcode == Opcodes.ICONST_1) {
                            ops.add("i:1");
                        }
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String calledName, String calledDescriptor,
                            boolean isInterface) {
                        ops.add("c:" + owner + "." + calledName + calledDescriptor);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        assertTrue(found[0], OWNER + " 必须声明 " + wanted + "——成员不在了，模组调用它就是 NoSuchMethodError");
        return ops;
    }
}
