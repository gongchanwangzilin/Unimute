package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * {@code @At("RETURN")} 落点必须按**被注入方法的真实返回类型**造回调，并把**原返回值**压进去。
 *
 * <p>第五轮崩溃的根因就在这里：{@code emitWithCallbackInfo} 无条件用 {@code CallbackInfoReturnable(String, Z)}
 * 造回调，从不把原返回值压进去，于是两个独立的 {@code @At("RETURN")} 站点读到的都是 {@code null}
 * （{@code pack-stack merged=0 reason=discoverAvailable 返回 null} 与 {@code PackMount.reorder} 的 NPE）。
 *
 * <p>四条用例各自钉一件事，且都断「注入后方法真的返回了被替换的值」——只看不抛异常证明不了任何事：
 *
 * <ul>
 *   <li>{@code boolean} 的 RETURN 站点：读到的原值等于真实返回值，替换后方法返回新值；</li>
 *   <li>{@code long} / {@code double}：原值按各自类型读，不被误装箱成 {@code Object} 的零值；</li>
 *   <li>引用类型：{@code getReturnValue()} 读到的就是原字符串；</li>
 *   <li>{@code void} 方法走无 returnable 的 {@code CallbackInfo} 路径；</li>
 *   <li>{@code cancellable = false} 时 {@code setReturnValue} 必须抛。</li>
 * </ul>
 */
class ReturnValueCallbackTest {

    private static final String HOST = "dev.unimute.inject.fixture.RetHost";
    private static final String MIXINS = "dev.unimute.inject.fixture.RetMixins";
    private static final String HOST_INTERNAL = HOST.replace('.', '/');
    private static final String MIXINS_INTERNAL = MIXINS.replace('.', '/');

    private static Class<?> loadTransformed() throws IOException {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXINS, bytesOf(MIXINS_INTERNAL), 0)),
                new InjectionEngine.Targets(Map.of(HOST_INTERNAL, bytesOf(HOST_INTERNAL)), Map.of()));
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), outcome.ledger().toString());
        byte[] transformed = outcome.transformedClasses().get(HOST_INTERNAL);
        assertTrue(transformed != null, "宿主字节必须被改写: " + outcome.ledger());
        FixtureLoader loader = new FixtureLoader(
                Map.of(HOST_INTERNAL, transformed, MIXINS_INTERNAL, bytesOf(MIXINS_INTERNAL)));
        return loader.loadClass(HOST);
    }

    private static byte[] bytesOf(String internalName) throws IOException {
        String resource = "/" + internalName + ".class";
        try (InputStream stream = ReturnValueCallbackTest.class.getResourceAsStream(resource)) {
            assertTrue(stream != null, "找不到夹具字节 " + resource);
            return stream.readAllBytes();
        }
    }

    private static Object statics(Class<?> host, String field) throws Exception {
        ClassLoader loader = host.getClassLoader();
        return loader.loadClass(MIXINS).getField(field).get(null);
    }

    /** boolean：读到的原值是真值，替换后宿主真的返回 false。 */
    @Test
    void booleanReturnSiteReadsTheRealValueAndReplacesIt() throws Exception {
        Class<?> host = loadTransformed();

        Object returned = host.getMethod("flag").invoke(null);

        assertEquals(Boolean.FALSE, returned, "setReturnValue 之后方法必须真的返回被替换的值");
        assertEquals(Boolean.TRUE, statics(host, "seenFlag"),
                "回调里读到的原返回值必须等于宿主的真实返回值（不是 null 折成的 false）");
    }

    /** long / double：原值按各自类型读，替换后按各自类型返回，没有装箱丢失。 */
    @Test
    void longAndDoubleAreCarriedByTheirOwnTypes() throws Exception {
        Class<?> host = loadTransformed();
        Method big = host.getMethod("big");
        Method ratio = host.getMethod("ratio");

        assertEquals(7L, big.invoke(null), "long 的替换值必须原样返回");
        assertEquals(1234567890123L, statics(host, "seenLong"),
                "long 的原值必须按 J 读，不能走 Object 通道折成 0");
        assertEquals(9.5D, ratio.invoke(null), "double 的替换值必须原样返回");
        assertEquals(2.5D, statics(host, "seenDouble"),
                "double 的原值必须按 D 读，不能走 Object 通道折成 0.0");
    }

    /** 引用类型：getReturnValue() 读到的就是原字符串。 */
    @Test
    void referenceReturnSiteReadsTheSameObject() throws Exception {
        Class<?> host = loadTransformed();

        assertEquals("replaced", host.getMethod("label").invoke(null));
        assertEquals("original", statics(host, "seenLabel"));
    }

    /** void 方法没有可返回的值，走无 returnable 的 CallbackInfo。 */
    @Test
    void voidReturnSiteUsesPlainCallbackInfo() throws Exception {
        Class<?> host = loadTransformed();

        host.getMethod("nothing").invoke(null);

        assertEquals(Boolean.TRUE, statics(host, "voidSawCallbackInfo"), "void 站点的处理器必须被调用到");
    }

    /** cancellable=false 时 setReturnValue 必须抛（上游语义：先 super.cancel()）。 */
    @Test
    void setReturnValueThrowsWhenNotCancellable() throws Exception {
        Class<?> host = loadTransformed();

        InvocationTargetException thrown =
                assertThrows(InvocationTargetException.class, () -> host.getMethod("forbidden").invoke(null));

        Throwable cause = thrown.getCause();
        assertInstanceOf(RuntimeException.class, cause, "cancel 不可取消的注入必须抛，而不是静默替换: " + cause);
    }

    /** 子优先的装载器：夹具类自己定义，其余（shim 等）交回测试类加载器。 */
    private static final class FixtureLoader extends ClassLoader {

        private final Map<String, byte[]> classes;

        private FixtureLoader(Map<String, byte[]> classes) {
            super("return-fixture", ReturnValueCallbackTest.class.getClassLoader());
            Map<String, byte[]> binaryNamed = new TreeMap<>();
            for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
                binaryNamed.put(entry.getKey().replace('/', '.'), entry.getValue());
            }
            this.classes = Map.copyOf(binaryNamed);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> defined = findLoadedClass(name);
                byte[] bytes = classes.get(name);
                if (defined == null && bytes != null) {
                    defined = defineClass(name, bytes, 0, bytes.length);
                }
                if (defined == null) {
                    defined = super.loadClass(name, false);
                }
                if (resolve) {
                    resolveClass(defined);
                }
                return defined;
            }
        }
    }
}
