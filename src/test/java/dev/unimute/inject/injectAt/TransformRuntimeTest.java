package dev.unimute.inject.injectAt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.injectAt.TransformFixtures.Body;
import dev.unimute.inject.injectAt.TransformFixtures.FieldSpec;
import dev.unimute.inject.injectAt.TransformFixtures.MethodSpec;
import dev.unimute.inject.redirect.RedirectTransform;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 变换后的类真的能加载并执行：合成宿主与处理器，依次跑 {@code @Inject} 与 {@code @Redirect} 变换，
 * 再用独立类加载器装载、调用宿主方法，断言处理器按计划顺序真的被执行到。
 *
 * <p>结构性往返只能证明"指令写在那里"，这个用例补上"运行期行为确实是注入后的行为"：
 * {@code HEAD} 先于 {@code INVOKE}，{@code INVOKE} 先于被重定向的调用，{@code RETURN} 最后——
 * 处理器把各自的字母拼进一条轨迹，轨迹本身就是顺序证据。重定向处理器返回 {@code true}，
 * 而原始桩方法返回 {@code false}，所以返回值也是"重定向真的生效"的证据。
 */
class TransformRuntimeTest {

    private static final String GATE = "dev.unimute.inject.fixture.Gate";
    private static final String HITS = "dev.unimute.inject.fixture.Hits";
    private static final String RENDER_SYSTEM = TransformFixtures.RENDER_SYSTEM;

    private static final String GATE_RUN = "run(L" + RENDER_SYSTEM + ";)Z";
    private static final String TRACE = "Ljava/lang/StringBuilder;";

    @Test
    void transformedClassRunsInjectedAndRedirectedHandlersInOrder() throws Exception {
        TransformResult injected = InjectTransform.apply(
                gate(),
                List.of(
                        TransformFixtures.injectPlanFor(GATE, HITS, GATE_RUN, "onHead()V", AtKind.HEAD, null, null),
                        TransformFixtures.injectPlanFor(GATE, HITS, GATE_RUN, "beforeCall()V", AtKind.INVOKE,
                                TransformFixtures.RENDER_GATE, null),
                        TransformFixtures.injectPlanFor(GATE, HITS, GATE_RUN, "onReturn()V", AtKind.RETURN, null, null)),
                handlerTable());
        TransformResult redirected = RedirectTransform.apply(
                accepted(injected).bytes(),
                List.of(TransformFixtures.redirectPlanFor(
                        GATE,
                        HITS,
                        GATE_RUN,
                        "redirectIsOnRenderThread(L" + RENDER_SYSTEM + ";)Z",
                        AtKind.INVOKE,
                        TransformFixtures.RENDER_GATE,
                        null)),
                handlerTable());

        BytesLoader loader = new BytesLoader(Map.of(GATE, accepted(redirected).bytes(), HITS, hits(), RENDER_SYSTEM, renderSystem()));
        Class<?> gate = loader.loadClass(GATE);
        Class<?> renderSystem = loader.loadClass(RENDER_SYSTEM.replace('/', '.'));
        Object instance = renderSystem.getConstructor().newInstance();
        Method run = gate.getMethod("run", renderSystem);
        Object outcome = run.invoke(null, instance);

        assertEquals(Boolean.TRUE, outcome);
        Class<?> hits = loader.loadClass(HITS);
        Object trace = hits.getField("trace").get(null);
        assertEquals("HIRE", trace.toString());
    }

    private static TransformResult.Transformed accepted(TransformResult result) {
        String detail = result instanceof TransformResult.Rejected rejected
                ? rejected.rejections().stream().map(TransformRejection::summary).toList().toString()
                : "";
        return assertInstanceOf(TransformResult.Transformed.class, result, detail);
    }

    private static HandlerLookup handlerTable() {
        return TransformFixtures.handlers(HITS, hits());
    }

    private static byte[] gate() {
        Body body = visitor -> {
            visitor.visitVarInsn(Opcodes.ALOAD, 0);
            visitor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, RENDER_SYSTEM, "isOnRenderThread", "()Z", false);
            visitor.visitInsn(Opcodes.IRETURN);
        };
        return TransformFixtures.classFile(GATE, "java/lang/Object", List.of(),
                List.of(new MethodSpec("run", "(L" + RENDER_SYSTEM + ";)Z", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, body)));
    }

    private static byte[] renderSystem() {
        Body constructor = visitor -> {
            visitor.visitVarInsn(Opcodes.ALOAD, 0);
            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            visitor.visitInsn(Opcodes.RETURN);
        };
        Body query = visitor -> {
            visitor.visitInsn(Opcodes.ICONST_0);
            visitor.visitInsn(Opcodes.IRETURN);
        };
        return TransformFixtures.classFile(RENDER_SYSTEM, "java/lang/Object", List.of(), List.of(
                new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, constructor),
                new MethodSpec("isOnRenderThread", "()Z", Opcodes.ACC_PUBLIC, query)));
    }

    private static byte[] hits() {
        Body initialize = visitor -> {
            visitor.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
            visitor.visitInsn(Opcodes.DUP);
            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false);
            visitor.visitFieldInsn(Opcodes.PUTSTATIC, HITS.replace('.', '/'), "trace", TRACE);
            visitor.visitInsn(Opcodes.RETURN);
        };
        return TransformFixtures.classFile(HITS, "java/lang/Object",
                List.of(new FieldSpec("trace", TRACE, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)),
                List.of(
                        new MethodSpec("<clinit>", "()V", Opcodes.ACC_STATIC, initialize),
                        new MethodSpec("onHead", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, append("H")),
                        new MethodSpec("beforeCall", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, append("I")),
                        new MethodSpec("onReturn", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, append("E")),
                        new MethodSpec(
                                "redirectIsOnRenderThread", "(L" + RENDER_SYSTEM + ";)Z",
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, redirect())));
    }

    private static Body append(String letter) {
        return visitor -> {
            visitor.visitFieldInsn(Opcodes.GETSTATIC, HITS.replace('.', '/'), "trace", TRACE);
            visitor.visitLdcInsn(letter);
            visitor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
            visitor.visitInsn(Opcodes.POP);
            visitor.visitInsn(Opcodes.RETURN);
        };
    }

    private static Body redirect() {
        return visitor -> {
            visitor.visitFieldInsn(Opcodes.GETSTATIC, HITS.replace('.', '/'), "trace", TRACE);
            visitor.visitLdcInsn("R");
            visitor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
            visitor.visitInsn(Opcodes.POP);
            visitor.visitInsn(Opcodes.ICONST_1);
            visitor.visitInsn(Opcodes.IRETURN);
        };
    }

    /** 只装这几个合成类的类加载器；找不到的类交回父加载器，让它按自己的规矩失败。 */
    private static final class BytesLoader extends ClassLoader {

        private final Map<String, byte[]> classes;

        private BytesLoader(Map<String, byte[]> classes) {
            super("transform-fixture", ClassLoader.getPlatformClassLoader());
            Map<String, byte[]> binaryNamed = new java.util.TreeMap<>();
            for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
                binaryNamed.put(entry.getKey().replace('/', '.'), entry.getValue());
            }
            this.classes = Map.copyOf(binaryNamed);
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = classes.get(name);
            if (bytes == null) {
                return super.findClass(name);
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
