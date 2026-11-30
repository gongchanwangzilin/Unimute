package dev.unimute.preflight.host;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 平台类（JDK）的事实：宿主索引之外、但继承链一定会经过的那一层。
 *
 * <p>为什么不并进 {@link HostClassIndex}：索引是「这个版本宿主的字节码清单」，平台类不在那份清单里，
 * 混进去会让 {@code classCount} 这类数字失去含义。但继承链从每个 MC 类都会走到
 * {@code java.lang.AutoCloseable}、{@code java.util.List} 这些类型上，链断在平台类上的后果是
 * 把「成员确实不存在」误报成「继承推断不支持」——**假缺口**，而且是指向最不可操作方向的假缺口。
 *
 * <p>事实从<b>运行我们自己的那个 JVM</b> 读（{@code java/lang/X.class} 资源）：这就是运行期事实，
 * 不是猜的、也不是从映射表推的。同一个 JVM 上结果确定；按类名缓存，链路重复访问不重复解析。
 */
final class PlatformFacts {

    /** 一个平台类型：与索引里的 {@link HostClassIndex.ClassFacts} 同形的事实，外加它的全部父类型。 */
    record Type(HostClassIndex.ClassFacts facts, Set<String> superTypes) {

        Type {
            superTypes = Collections.unmodifiableSet(new TreeSet<>(superTypes));
        }
    }

    private static final Map<String, Optional<Type>> CACHE = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong LOOKUPS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong LOADED = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong MISSING = new java.util.concurrent.atomic.AtomicLong();
    /** 读不了的平台类：class 文件版本比我们链接的 ASM 还新。与 {@link #MISSING} 分开计，见 {@link #supported}。 */
    private static final java.util.concurrent.atomic.AtomicLong TOO_NEW = new java.util.concurrent.atomic.AtomicLong();

    /**
     * 我们链接的 ASM 认识的最高 class 文件版本（major）。
     *
     * <p>为什么要有这道闸：这里读的是<b>运行我们自己的那个 JVM</b> 的 class 资源，版本由玩家的 JDK 决定，
     * 不受我们控制。玩家换一个比我们链接的 ASM 还新的 JDK，构造 {@code ClassReader} 会抛
     * {@code IllegalArgumentException}（{@code Unsupported class file major version N}），那是一个未捕获异常、
     * 整包崩掉，看起来就是「加载器坏了」——而真相是这条探测读不懂一个更新版本的文件格式。
     *
     * <p>不 catch 那个异常：catch 住会把「我们链接的 ASM 落后于运行期」这件事藏起来，同一个原因会以别的形态
     * 在别处再冒出来。判版本需要在构造之前，才知道该不该构造。换 ASM 版本时这个常量要跟着换。
     */
    private static final int MAX_SUPPORTED_MAJOR = Opcodes.V26 & 0xFFFF;
    private static final java.util.concurrent.atomic.AtomicBoolean SUMMARY_HOOK = new java.util.concurrent.atomic.AtomicBoolean();

    private PlatformFacts() {}

    /** 平台类名判定：只有这些前缀才去 JVM 里找，别的名字一律回空（不猜、不扫盘）。 */
    static boolean isPlatformName(String dotted) {
        return dotted.startsWith("java.") || dotted.startsWith("javax.") || dotted.startsWith("jdk.")
                || dotted.startsWith("sun.") || dotted.startsWith("com.sun.");
    }

    /** 按需读一个平台类型；名字不是平台类、或这个 JVM 里没有它，都回空。 */
    static Optional<Type> type(String dotted) {
        if (!isPlatformName(dotted)) {
            return Optional.empty();
        }
        LOOKUPS.incrementAndGet();
        registerSummaryHook();
        return CACHE.computeIfAbsent(dotted, PlatformFacts::read);
    }

    /**
     * 进程退出前打一行统计：查了多少次、真从 JVM 读到多少个、缺多少个、缓存了几项。
     *
     * <p>为什么挂关闭钩子而不是让调用方打：这一层的调用方在继承链深处，链探完没有一个统一的收尾点；
     * 没有这行数字，谁也看不出「缓存生效了」还是「每条目标都重新反射一遍」。
     * 只注册一次，进程里不常驻任何线程。
     */
    private static void registerSummaryHook() {
        if (SUMMARY_HOOK.compareAndSet(false, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(PlatformFacts::printSummary, "unimute-platform-facts"));
        }
    }

    private static void printSummary() {
        System.out.println("平台类事实（PlatformFacts）：查询 " + LOOKUPS.get() + " 次，从 JVM 读到 "
                + LOADED.get() + " 个，JVM 里没有 " + MISSING.get() + " 个，class 版本过新 " + TOO_NEW.get()
                + " 个（code=" + dev.unimute.inject.LedgerCodes.PLATFORM_FACTS_UNREADABLE + "）"
                + "，缓存 " + CACHE.size() + " 项");
    }

    private static Optional<Type> read(String dotted) {
        String resource = dotted.replace('.', '/') + ".class";
        Optional<Type> parsed = Optional.ofNullable(ClassLoader.getSystemResourceAsStream(resource))
                .flatMap(PlatformFacts::parse);
        if (parsed.isEmpty()) {
            MISSING.incrementAndGet();
        }
        return parsed;
    }

    /**
     * 解析拿到的 class 资源。读不出来就抛：读不到自己的 class 资源是环境异常，
     * 不是「这个类型不存在」，静默回空会把它伪装成继承链上的一个断点。
     */
    private static Optional<Type> parse(InputStream stream) {
        try (InputStream in = stream) {
            byte[] bytes = in.readAllBytes();
            if (!supported(bytes)) {
                TOO_NEW.incrementAndGet();
                return Optional.empty();
            }
            Collector collector = new Collector();
            new ClassReader(bytes).accept(
                    collector, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            LOADED.incrementAndGet();
            return Optional.of(new Type(collector.facts(), collector.superTypes()));
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException(
                    "平台类的 class 资源读不出来（这是环境异常，不是「该类型不存在」）", unreadable);
        }
    }

    /**
     * 这份 class 字节的版本，我们链接的 ASM 读不读得了。
     *
     * <p>读不了时<b>不构造</b> {@code ClassReader}：那个构造会抛 {@code IllegalArgumentException}，是我们的
     * 依赖跟不上运行期，不是「这个类型不存在」。所以它既不进 {@code MISSING}（那会是假缺口：把一个读不懂的类
     * 说成 JVM 里没有），也不该让整次预检崩掉——平台类事实只用来补全继承链，缺了只是推断变窄。
     *
     * <p>不是 class 文件的字节原样交给 {@code ClassReader}：那种错是畸形输入，归它自己的报错，不在这里吞。
     */
    static boolean supported(byte[] bytes) {
        if (bytes.length < 8 || (bytes[0] & 0xFF) != 0xCA || (bytes[1] & 0xFF) != 0xFE) {
            return true;
        }
        int major = ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
        return major <= MAX_SUPPORTED_MAJOR;
    }

    private static final class Collector extends ClassVisitor {

        private String superName;
        private final Set<String> interfaces = new TreeSet<>();
        private final Set<String> methods = new TreeSet<>();
        private final Set<String> fields = new TreeSet<>();
        private final Map<String, Integer> methodAccess = new TreeMap<>();
        private final Map<String, Integer> fieldAccess = new TreeMap<>();
        private int classAccess;

        Collector() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            this.classAccess = access;
            this.superName = superName;
            if (interfaces != null) {
                for (String iface : interfaces) {
                    this.interfaces.add(iface.replace('/', '.'));
                }
            }
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            String member = name + descriptor;
            methods.add(member);
            methodAccess.put(member, access);
            return null;
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            String member = name + ":" + descriptor;
            fields.add(member);
            fieldAccess.put(member, access);
            return null;
        }

        HostClassIndex.ClassFacts facts() {
            Optional<String> parent = Optional.ofNullable(superName).map(name -> name.replace('/', '.'));
            return new HostClassIndex.ClassFacts(parent, methods, fields, classAccess, methodAccess, fieldAccess);
        }

        Set<String> superTypes() {
            Set<String> supers = new TreeSet<>(interfaces);
            Optional.ofNullable(superName)
                    .map(name -> name.replace('/', '.'))
                    .filter(name -> !"java.lang.Object".equals(name))
                    .ifPresent(supers::add);
            return supers;
        }
    }
}
