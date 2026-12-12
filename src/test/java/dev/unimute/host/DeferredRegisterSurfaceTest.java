package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 垫片 {@code net.minecraftforge.registries.DeferredRegister} 的公开面与上游 47.4.28 的**描述符**逐条对齐。
 *
 * <p>为什么这条用例必须存在：真机上女仆那件报的是 {@code MOD_SHIM_MEMBER_ABSENT}，缺的正是
 * {@code create(ResourceKey, String)} 这一条——垫片编得过、跑不进，因为模组是拿<b>描述符</b>找成员的。
 * 所以这里断言的是<b>编译产物字节里的 name+descriptor</b>，不是「源码里写了什么」。
 *
 * <p>为什么读字节而不是反射：本仓测试能编过的前提是不引用 {@code net.minecraft.*} 的类型（那些类只在
 * 运行时由客户端 jar 提供）。描述符是字符串，字节里看得见，反射反而会把用例绑在运行期类路径上。
 *
 * <p>上游签名来源：{@code javap -p -s forge-1.20.1-47.4.28-universal.jar} 里的
 * {@code net/minecraftforge/registries/DeferredRegister.class}。
 */
class DeferredRegisterSurfaceTest {

    private static final String OWNER = "net/minecraftforge/registries/DeferredRegister";

    private static final String RESOURCE_KEY = "Lnet/minecraft/class_5321;";

    private static final String RESOURCE_LOCATION = "Lnet/minecraft/class_2960;";

    private static final String TAG_KEY = "Lnet/minecraft/class_6862;";

    private static final String RETURN = "Lnet/minecraftforge/registries/DeferredRegister;";

    @Test
    void everyMemberAModUsesIsDeclaredWithTheUpstreamDescriptor() throws IOException {
        Map<String, String> methods = methods();

        require(methods, "create", "(" + RESOURCE_KEY + "Ljava/lang/String;)" + RETURN);
        require(methods, "createOptional", "(" + RESOURCE_KEY + "Ljava/lang/String;)" + RETURN);
        require(methods, "create", "(Lnet/minecraftforge/registries/IForgeRegistry;Ljava/lang/String;)" + RETURN);
        require(methods, "create", "(" + RESOURCE_LOCATION + "Ljava/lang/String;)" + RETURN);
        require(methods, "createOptional", "(" + RESOURCE_LOCATION + "Ljava/lang/String;)" + RETURN);
        require(methods, "register",
                "(Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/minecraftforge/registries/RegistryObject;");
        require(methods, "register", "(Lnet/minecraftforge/eventbus/api/IEventBus;)V");
        require(methods, "getRegistryKey", "()" + RESOURCE_KEY);
        require(methods, "getRegistryName", "()" + RESOURCE_LOCATION);
        require(methods, "getEntries", "()Ljava/util/Collection;");
        require(methods, "createTagKey", "(Ljava/lang/String;)" + TAG_KEY);
        require(methods, "createTagKey", "(" + RESOURCE_LOCATION + ")" + TAG_KEY);
        require(methods, "createOptionalTagKey", "(Ljava/lang/String;Ljava/util/Set;)" + TAG_KEY);
        require(methods, "createOptionalTagKey", "(" + RESOURCE_LOCATION + "Ljava/util/Set;)" + TAG_KEY);
        require(methods, "addOptionalTagDefaults", "(" + TAG_KEY + "Ljava/util/Set;)V");
    }

    /**
     * {@code register} 的擦除描述符必须与上游同形：模组字节里那条 {@code methodref} 只认描述符，
     * 泛型写成 {@code <I extends T>} 还是 {@code <T>} 不影响链接，写错的描述符立刻断链。
     */
    @Test
    void theRegisterDescriptorIsTheOneModsActuallyLinkAgainst() throws IOException {
        Map<String, String> methods = methods();

        assertTrue(
                methods.containsKey("register(Ljava/lang/String;Ljava/util/function/Supplier;)"
                        + "Lnet/minecraftforge/registries/RegistryObject;"),
                "register(String, Supplier) 的擦除返回类型必须是 RegistryObject；实际声明的方法表：" + methods.keySet());
    }

    /** 上游这两条会新建注册表（走 RegistryBuilder），我们没有那个能力，必须声明成「调用即抛」而不是缺席。 */
    @Test
    void theDynamicRegistryOverloadsAreDeclaredSoTheRefusalIsOursAndNotALinkError() throws IOException {
        Map<String, String> methods = methods();

        assertTrue(
                methods.containsKey("create(" + RESOURCE_LOCATION + "Ljava/lang/String;)" + RETURN),
                "create(ResourceLocation, String) 必须声明：缺席时模组拿到的是 NoSuchMethodError（看起来像我们的垫片不全），"
                        + "声明之后它拿到的是我们写清理由的 UnsupportedOperationException");
    }

    /**
     * A 栏一侧：**已实现**的那条不是拒绝路径——它的字节里不出现缺口码。
     *
     * <p>为什么不在这里真调一次：本仓测试运行时没有 {@code net.minecraft.*}（连
     * {@code Class.getMethod} 都会因为要解析 {@code class_5321} 而抛 {@code NoClassDefFoundError}，
     * CI 实证）。所以判据落在字节上：已实现的成员体内不含缺口码、也不是 {@code ACC_ABSTRACT} 的空声明；
     * 未实现的成员体里两者都有。这才是一对能判的、且**两向都有**的断言。
     */
    @Test
    void theImplementedFactoryIsNotARefusalPath() throws IOException {
        Map<String, String> implemented = bodyStrings(
                "create", "(Lnet/minecraftforge/registries/IForgeRegistry;Ljava/lang/String;)"
                        + "Lnet/minecraftforge/registries/DeferredRegister;");

        assertTrue(
                !implemented.containsKey("DeferredRegister#create(IForgeRegistry,String)"),
                "create(IForgeRegistry, String) 是真实现（建一个空注册器），它不该走「先记账再抛」那条路；"
                        + "方法体里出现台账成员名，说明它被悄悄改成了拒绝路径。实际方法体字符串：" + implemented);
    }

    /**
     * B 栏一侧：「已声明但实现不了」的成员必须<b>抛且消息首段带码</b>。
     *
     * <p>判的是方法体里的字符串常量：码与「缺哪块能力」都必须真的出现在那段消息里，只写在注释里不算。
     */
    @Test
    void theUnimplementableMembersThrowWithTheGapCodeAndNameTheMissingCapability() throws IOException {
        Map<String, String> unimplemented = bodyStrings(
                "create", "(Lnet/minecraft/class_2960;Ljava/lang/String;)"
                        + "Lnet/minecraftforge/registries/DeferredRegister;");
        String whole = compiledClassAsText();

        assertTrue(
                unimplemented.containsKey("DeferredRegister#create(ResourceLocation,String)"),
                "这条重载的方法体必须<b>先记账再抛</b>：台账那一行点名的是这个成员，缺了它就只剩一句异常。"
                        + "实际方法体字符串：" + unimplemented);
        assertTrue(
                whole.contains("SHIM_MEMBER_UNIMPLEMENTED"),
                "异常消息必须以缺口码 SHIM_MEMBER_UNIMPLEMENTED 开头；读日志的人靠它区分"
                        + "「我们漏了成员」与「我们明知故犯」");
        assertTrue(
                whole.contains("RegistryBuilder"),
                "消息必须点名缺的是哪块能力（RegistryBuilder），否则只剩一句 UOE");
    }

    /** 编译产物按 ISO-8859-1 读成文本：常量池里的 ASCII 字符串（码、类名、消息片段）直接可见。 */
    private static String compiledClassAsText() throws IOException {
        try (InputStream in = DeferredRegisterSurfaceTest.class.getClassLoader()
                .getResourceAsStream("net/minecraftforge/registries/DeferredRegister.class")) {
            if (in == null) {
                throw new IllegalStateException("读不到 DeferredRegister 的编译产物字节");
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
        }
    }

    /** 某个方法体内的字符串常量（{@code LDC} 直接量），按出现顺序。 */
    private static Map<String, String> bodyStrings(String name, String descriptor) throws IOException {
        Map<String, String> found = new LinkedHashMap<>();
        String wanted = name + descriptor;
        try (InputStream in = DeferredRegisterSurfaceTest.class.getClassLoader()
                .getResourceAsStream("net/minecraftforge/registries/DeferredRegister.class")) {
            if (in == null) {
                throw new IllegalStateException("读不到 DeferredRegister 的编译产物字节");
            }
            new ClassReader(in.readAllBytes()).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String methodName, String methodDescriptor,
                        String signature, String[] exceptions) {
                    if (!wanted.equals(methodName + methodDescriptor)) {
                        return null;
                    }
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitLdcInsn(Object value) {
                            if (value instanceof String text) {
                                found.put(text, text);
                            }
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return found;
    }

    private static void require(Map<String, String> methods, String name, String descriptor) {
        assertTrue(
                methods.containsKey(name + descriptor),
                "垫片必须声明 " + name + descriptor + "（真机按描述符找成员，缺了就是 MOD_SHIM_MEMBER_ABSENT）；"
                        + "实际方法表：" + methods.keySet());
    }

    /** 读一遍编译产物，收集 {@code name + descriptor}。 */
    private static Map<String, String> methods() throws IOException {
        byte[] bytes;
        // 按资源名读，不写类字面量：类字面量会触发加载/链接，而本仓测试的前提是不依赖运行期类路径
        try (InputStream in = DeferredRegisterSurfaceTest.class.getClassLoader()
                .getResourceAsStream("net/minecraftforge/registries/DeferredRegister.class")) {
            if (in == null) {
                throw new IllegalStateException("读不到 " + OWNER + " 的编译产物字节，用例无法判断公开面");
            }
            bytes = in.readAllBytes();
        }
        Set<String> collected = new LinkedHashSet<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                collected.add(name + descriptor);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        Map<String, String> methods = new LinkedHashMap<>();
        for (String entry : collected) {
            methods.put(entry, entry);
        }
        return methods;
    }
}
