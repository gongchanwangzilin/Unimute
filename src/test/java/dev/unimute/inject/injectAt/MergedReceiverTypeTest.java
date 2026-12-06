package dev.unimute.inject.injectAt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.SourceRef;
import dev.unimute.inject.overwrite.OverwriteTransform;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 合入之后「谁是接收者」这件事的判据：住宿主的是宿主类，不是混响类。
 *
 * <p>判据卡在字节码事实上，不卡在「不再抛 VerifyError」上：{@code VerifyError} 只在真的加载类时才出现，
 * 而这类错一旦漏到运行期就是玩家那一侧的 {@code EXIT=3}，那时候已经没有哪一行日志能指向这里了。
 *
 * <p>上游语义依据 {@code MixinTargetContext#transformMethod}：先 {@code transformDescriptor}，再逐条指令把
 * {@code MethodInsn / FieldInsn / TypeInsn / LdcInsn / InvokeDynamicInsn} 的 owner 与描述符换成目标类；
 * {@code CallbackInjector#invokeCallback} 只在处理器非 static 时压 {@code this}。
 */
class MergedReceiverTypeTest {

    private static final String HOST = "bench.Host";
    private static final String MIXIN = "bench.Mixin";
    private static final String CALLBACK_INFO = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
    private static final String SUPPLIER = "java/util/function/Supplier";
    /** invokedynamic 的调用点名字：夹具与期望共用同一个字面量，免得两边写法漂移。 */
    private static final String LAMBDA_CALL_SITE = "get";

    /** 实例处理器合入后：宿主里那条成员的接收者是宿主，注入点发出的调用 owner 也是宿主。 */
    @Test
    void mergedInstanceHandlerIsInvokedOnTheHostClass() {
        byte[] mixinBytes = TransformFixtures.classFile(MIXIN, "java/lang/Object", List.of(),
                List.of(
                        new TransformFixtures.MethodSpec("onTick", "()V", Opcodes.ACC_PUBLIC,
                                visitor -> {
                                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                                    visitor.visitMethodInsn(
                                            Opcodes.INVOKEVIRTUAL, "bench/Mixin", "helper", "()V", false);
                                    visitor.visitInsn(Opcodes.RETURN);
                                }),
                        new TransformFixtures.MethodSpec("helper", "()V", Opcodes.ACC_PUBLIC,
                                TransformFixtures.EMPTY_VOID)));
        List<InjectionPlan> plans = List.of(injectPlan("onTick()V"));

        MixinMerge.Applied merged = merge(instanceHost(), mixinBytes, plans);

        HandlerMethod handler = merged.handlers().get(MIXIN + "#onTick()V");
        assertEquals(HOST.replace('.', '/'), handler.owner(), "合入后处理器的所属类是宿主");
        assertFalse(handler.isStatic(), "实例处理器合入后仍是实例成员");
        assertTrue(declares(merged.hostBytes(), "onTick()V"), "宿主里必须有合入后的 onTick()V");

        TransformResult result = InjectTransform.apply(merged.hostBytes(), plans,
                new MergedHandlerLookup(TransformFixtures.handlers(MIXIN, mixinBytes), merged.handlers()), Map.of());
        TransformResult.Transformed transformed = assertInstanceOf(TransformResult.Transformed.class, result);
        assertTrue(TransformFixtures.steps(transformed.bytes(), "tick()V")
                        .contains("call bench/Host onTick ()V"),
                "注入点发出的调用 owner 必须是宿主类");
        assertTrue(referencesTo(transformed.bytes(), "bench/Mixin").isEmpty(),
                "改写后的类里不许再有 owner 指向混响类的引用：" + referencesTo(transformed.bytes(), "bench/Mixin"));
    }

    /**
     * 静态处理器把混响类类型写在第一个形参上（上游需要 {@code @Coerce} 的那一形态）：
     * 合入后那个形参的类型必须是宿主类，否则压进去的宿主 {@code this} 与描述符对不上。
     *
     * <p>上游原话：{@code Argument 1: expected Lmixin; but found Lhost;}——这条用例就是它纸面形态。
     */
    @Test
    void mergedStaticHandlerTakesTheHostTypeWhereTheMixinUsedToBe() {
        String declaredDescriptor = "(Lbench/Mixin;L" + CALLBACK_INFO + ";)V";
        byte[] mixinBytes = TransformFixtures.classFile(MIXIN, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec("onTick", declaredDescriptor,
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, TransformFixtures.EMPTY_VOID)));
        List<InjectionPlan> plans = List.of(injectPlan("onTick" + declaredDescriptor));

        MixinMerge.Applied merged = merge(TransformFixtures.host("tick", "()V", TransformFixtures.EMPTY_VOID),
                mixinBytes, plans);

        HandlerMethod handler = merged.handlers().get(MIXIN + "#onTick" + declaredDescriptor);
        String mergedDescriptor = "(Lbench/Host;L" + CALLBACK_INFO + ";)V";
        assertEquals(mergedDescriptor, handler.descriptor(),
                "接收者形参类型必须是宿主类，而不是混响类");
        assertTrue(declares(merged.hostBytes(), "onTick" + mergedDescriptor),
                "宿主里被写出去的成员必须与登记的描述符逐字相同");
        assertFalse(declares(merged.hostBytes(), "onTick" + declaredDescriptor),
                "宿主里不许留下形参仍写着混响类的那份成员");
    }

    /**
     * {@code @Overwrite} 换体：{@code this::helper} 的 {@code INVOKEDYNAMIC} 调用点描述符首形参同样是接收者。
     *
     * <p>真实事故形态：c2me 的 {@code MixinChunkStatus.method_12154} 里就是一条
     * {@code (LMixinChunkStatus;Lnet/minecraft/class_3218;...)Ljava/util/function/Supplier;} 的调用点，
     * 换体后宿主 {@code this} 压在一个仍写着混响类的形参上，校验器四点里三条卡在这里。
     */
    @Test
    void overwriteBodyDoesNotKeepTheMixinInLambdaCallSites() {
        Handle implMethod = new Handle(Opcodes.H_INVOKESPECIAL, "bench/Mixin", "lambda$tick$0",
                "(Lbench/Mixin;)Ljava/util/function/Supplier;", false);
        Handle bootstrap = new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
                        + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;", false);
        byte[] mixinBytes = TransformFixtures.classFile(MIXIN, "java/lang/Object", List.of(),
                List.of(
                        new TransformFixtures.MethodSpec("tick", "()V", Opcodes.ACC_PUBLIC,
                                visitor -> {
                                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                                    visitor.visitInvokeDynamicInsn(LAMBDA_CALL_SITE, "(Lbench/Mixin;)L" + SUPPLIER + ";",
                                            bootstrap, Type.getMethodType("()L" + SUPPLIER + ";"), implMethod,
                                            Type.getMethodType("()L" + SUPPLIER + ";"));
                                    visitor.visitInsn(Opcodes.POP);
                                    visitor.visitInsn(Opcodes.RETURN);
                                }),
                        new TransformFixtures.MethodSpec("lambda$tick$0", "(Lbench/Mixin;)L" + SUPPLIER + ";",
                                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                                visitor -> {
                                    visitor.visitInsn(Opcodes.ACONST_NULL);
                                    visitor.visitInsn(Opcodes.ARETURN);
                                })));

        TransformResult result = OverwriteTransform.apply(
                instanceHost(), overwritePlan("tick()V"), mixinBytes, Map.of());

        TransformResult.Transformed transformed = assertInstanceOf(TransformResult.Transformed.class, result);
        List<String> leftovers = referencesTo(transformed.bytes(), "bench/Mixin");
        assertTrue(leftovers.isEmpty(), "换体后不许再有 owner 指向混响类的引用：" + leftovers);
        // 提取器打印的是 invokedynamic 的**调用点名字**（夹具自己写的那个），不是操作码。
        // 夹具写的是 LAMBDA_CALL_SITE，所以期望也用它，别再写第二个字面量。
        assertEquals(List.of("call " + LAMBDA_CALL_SITE + " bench/Host lambda$tick$0 (Lbench/Host;)L" + SUPPLIER + ";"),
                lambdaCallSites(transformed.bytes()),
                "调用点描述符、引导句柄 owner 与句柄描述符三处都要换成宿主类");
    }

    /** 宿主上的目标方法是实例方法：实例处理器要有 {@code this} 可压，静态方法里压不了。 */
    private static byte[] instanceHost() {
        return TransformFixtures.classFile(HOST, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec("tick", "()V", Opcodes.ACC_PUBLIC,
                        TransformFixtures.EMPTY_VOID)));
    }

    private static MixinMerge.Applied merge(byte[] hostBytes, byte[] mixinBytes, List<InjectionPlan> plans) {
        MixinMerge.Result merged = MixinMerge.merge(hostBytes, HOST.replace('.', '/'), mixinBytes, plans, Map.of());
        return assertInstanceOf(MixinMerge.Applied.class, merged);
    }

    private static InjectionPlan injectPlan(String handler) {
        return new InjectionPlan(HOST, "tick", "()V", InjectionKind.INJECT, handler,
                Optional.of(new InjectionPoint(AtKind.HEAD, Optional.empty(),
                        java.util.OptionalInt.empty())),
                Optional.empty(), new SourceRef(MIXIN, "@Inject", handler));
    }

    private static InjectionPlan overwritePlan(String member) {
        return new InjectionPlan(HOST, "tick", "()V", InjectionKind.OVERWRITE, member,
                Optional.empty(), Optional.empty(), new SourceRef(MIXIN, "@Overwrite", member));
    }

    /** 类里有没有声明这个成员（{@code name+descriptor}）。 */
    private static boolean declares(byte[] bytes, String member) {
        boolean[] found = {false};
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if ((name + descriptor).equals(member)) {
                    found[0] = true;
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found[0];
    }

    /** 整个类里 owner 指向 {@code owner} 的引用：方法调用、字段访问、类型指令、类常量与引导句柄。 */
    private static List<String> referencesTo(byte[] bytes, String owner) {
        List<String> found = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(
                            int opcode, String called, String calledName, String calledDescriptor, boolean itf) {
                        if (called.equals(owner)) {
                            found.add(name + descriptor + " -> call " + called + " " + calledName
                                    + calledDescriptor);
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String declared, String fieldName, String fieldDescriptor) {
                        if (declared.equals(owner)) {
                            found.add(name + descriptor + " -> field " + declared + " " + fieldName
                                    + fieldDescriptor);
                        }
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        if (type.equals(owner)) {
                            found.add(name + descriptor + " -> type " + type);
                        }
                    }

                    @Override
                    public void visitInvokeDynamicInsn(
                            String dynName, String dynDescriptor, Handle bootstrap, Object... arguments) {
                        if (dynDescriptor.contains("L" + owner + ";")) {
                            found.add(name + descriptor + " -> indy desc " + dynDescriptor);
                        }
                        List<Object> constants = new ArrayList<>();
                        constants.add(bootstrap);
                        constants.addAll(List.of(arguments));
                        for (Object constant : constants) {
                            if (constant instanceof Handle handle
                                    && (handle.getOwner().equals(owner)
                                    || handle.getDesc().contains("L" + owner + ";"))) {
                                found.add(name + descriptor + " -> indy handle " + handle.getOwner() + "."
                                        + handle.getName() + handle.getDesc());
                            }
                            if (constant instanceof Type type && type.getDescriptor().contains("L" + owner + ";")) {
                                found.add(name + descriptor + " -> indy type " + type.getDescriptor());
                            }
                        }
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof Type type && type.getDescriptor().contains("L" + owner + ";")) {
                            found.add(name + descriptor + " -> ldc " + type.getDescriptor());
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return List.copyOf(found);
    }

    /** 类里每条 {@code INVOKEDYNAMIC} 的调用点与引导句柄，用来看三处是不是一起换了。 */
    private static List<String> lambdaCallSites(byte[] bytes) {
        List<String> found = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitInvokeDynamicInsn(
                            String dynName, String dynDescriptor, Handle bootstrap, Object... arguments) {
                        if (arguments.length > 0 && arguments[1] instanceof Handle impl) {
                            found.add("call " + dynName
                                    + " " + impl.getOwner() + " " + impl.getName() + " " + impl.getDesc());
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return List.copyOf(found);
    }
}
