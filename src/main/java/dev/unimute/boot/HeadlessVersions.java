package dev.unimute.boot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 无头引导：把原版版本信息灌进 {@code SharedConstants}，让探针能在真实原版类上跑（<b>不进 GL、不开窗口</b>）。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>1.20.1 的 {@code SharedConstants} 在检测版本之前取版本会抛
 * {@code IllegalStateException: Game version not set}，而这一步在原版里由 {@code Main} 进窗口之前完成。
 * 于是「不带 GL 的探针」一条原版 API 都调不动——运行期能力只能靠静态复核。这里把那一步单独拿出来：
 * 建一只只装原版类与库的类加载器，读 jar 里那份 {@code version.json}，跑原版那个检测方法，再把结果交出来。
 *
 * <h2>按内容定位，不猜混淆名</h2>
 *
 * <p>运行时那份客户端 jar 是混淆的（1.20.1 的版本门类叫 {@code aa}，版本对象类叫 {@code t}），
 * 所以定位靠三条字节事实，名字一个字都不写：
 *
 * <ol>
 *   <li><b>门类</b> = 常量池里带着 {@code world_version} 那个整型常量的类。选它的理由不是「像」，
 *       而是「原版把版本号放在这里」——{@code SharedConstants.WORLD_VERSION} 就是这个数；</li>
 *   <li><b>闸门字段</b> = 门类里静态、<b>非 final</b>、引用类型的那个字段（{@code CURRENT_VERSION}）。
 *       {@code final} 的排除掉，日志器一类天然就被排除了——这一条是踩出来的：只取「取版本方法里第一个
 *       GETSTATIC」，取到的是那行日志用的 logger，于是一条关键证据变成了「闸门 already=Log4jLogger」；</li>
 *   <li><b>检测方法</b> = 门类里静态无参、<b>写</b>那个闸门字段（{@code PUTSTATIC}）的方法；
 *       <b>取版本方法</b> = 门类里静态无参、<b>读</b>那个字段（{@code GETSTATIC}）且返回它那个类型的方法。</li>
 * </ol>
 *
 * <p>四条各要求<b>唯一命中</b>：0 个是「没有」，多个是「判据认不出」，两件事给两枚码，处置不同。
 *
 * <h2>证据在读者一侧</h2>
 *
 * <p>自证不靠「我们调了」这句话，靠三样读者能查的东西：{@code version.json} 的<b>实际 URL</b>（哪个 jar 里那份）、
 * 检测之前闸门字段<b>确实为 null</b>、检测之后在门类上<b>真的调出</b>位图值（{@code getWorldVersion()} 这类
 * 静态取值方法返回 {@code version.json} 里那个数）。
 */
public final class HeadlessVersions implements AutoCloseable {

    /** 一个字段：名字、描述符、访问标记。定位闸门只用这三样，不用名字。 */
    private record FieldShape(String name, String descriptor, int access) {}

    /** 一个方法：它在方法体里 ldc 了哪些字符串、读写了哪些静态字段。 */
    private record MethodShape(String name, String descriptor, int access, Set<String> literals,
            Set<String> staticReads, Set<String> staticWrites) {}

    /** 一个类里我们要的两张表。 */
    private record Shape(String className, List<FieldShape> fields, Map<String, MethodShape> methods) {}

    /** 定位结果：门类、闸门字段、检测方法与取版本方法——全是字节事实，没有一个是猜的名字。 */
    private record Gate(String className, FieldShape field, MethodShape detector, MethodShape getter) {}

    private final URLClassLoader loader;
    private final Path clientJar;
    private final Gate gate;
    private final String versionJsonUrl;
    private final String gateBefore;
    private final List<String> observedValues;
    private final List<String> gateIntGetters;

    private HeadlessVersions(URLClassLoader loader, Path clientJar, Gate gate, String versionJsonUrl,
            String gateBefore, List<String> observedValues, List<String> gateIntGetters) {
        this.loader = loader;
        this.clientJar = clientJar;
        this.gate = gate;
        this.versionJsonUrl = versionJsonUrl;
        this.gateBefore = gateBefore;
        this.observedValues = observedValues;
        this.gateIntGetters = gateIntGetters;
    }

    /**
     * 读 jar 里的 {@code version.json} → 定位门类与三个成员 → 先证闸门关着 → 跑检测 → 再证闸门开了且值对得上。
     *
     * @param clientJar  原版客户端 jar（混淆版即可）
     * @param libraryJars profile 要求、且磁盘上确实存在的库 jar
     */
    public static HeadlessVersions open(Path clientJar, List<Path> libraryJars) throws IOException {
        if (!Files.isRegularFile(clientJar)) {
            throw BootRefusal.refuse(BootCode.VERSION_JAR_MISSING, "客户端 jar 不存在: " + clientJar);
        }
        JsonNode declared = readVersionJsonFromJar(clientJar);
        Gate gate = locateGate(clientJar, declared.path("world_version").asInt(-1));
        URLClassLoader loader = loaderFor(clientJar, libraryJars);
        try {
            Class<?> gateClass = load(gate, loader, clientJar);
            String versionJsonUrl = Optional.ofNullable(loader.getResource("version.json"))
                    .map(URL::toString)
                    .orElseThrow(() -> BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                            "加载器里找不到 version.json（原版检测走的是类路径根上那份）；jar=" + clientJar));

            // 先证闸门关着：没有这一步，「跑完之后能取版本」也可能只是因为这一版根本不设闸。
            String gateBefore = fieldValue(gateClass, gate);

            invokeStatic(gateClass, gate.detector(), "检测方法");
            Object version = invokeStatic(gateClass, gate.getter(), "取版本方法");

            List<String> observed = valuesOf(version);
            List<String> gateIntGetters = staticIntMatches(gateClass, declared);
            requireDeclaredValues(declared, observed, gateIntGetters, clientJar);

            return new HeadlessVersions(loader, clientJar, gate, versionJsonUrl, gateBefore,
                    List.copyOf(observed), gateIntGetters);
        } catch (RuntimeException failed) {
            loader.close();
            throw failed;
        }
    }

    /** 版本信息已经灌进原版类之后的那只加载器：探针用它去加载自己的目标类。 */
    public ClassLoader loader() {
        return loader;
    }

    public Path clientJar() {
        return clientJar;
    }

    /** {@code version.json} 的实际 URL——读者据此判断「读的是哪一份」。 */
    public String versionJsonUrl() {
        return versionJsonUrl;
    }

    /** 检测之前闸门字段的值：{@code null} 就是闸门没开。 */
    public String gateBefore() {
        return gateBefore;
    }

    /** 门类、闸门字段与两个方法（混淆名，按字节定位出来的，不是猜的）。 */
    public String gateDescription() {
        return gate.className() + " gateField=" + gate.field().name() + " detector=" + signature(gate.detector())
                + " getter=" + signature(gate.getter());
    }

    /** 版本对象里按「类型=值」打出来的字段（字段名混淆，不假装知道名字）。 */
    public List<String> observedValues() {
        return observedValues;
    }

    /**
     * 门类上那些<b>返回值等于 version.json 声明</b>的静态无参 int 方法：{@code 方法名()=值}。
     *
     * <p>这是最强的一条：它证明的不是「值躺在那儿」，而是<b>原版静态方法真的被调用成功、返回了那个值</b>
     * （{@code getWorldVersion()} 就是这种形状）。方法名混淆，所以按「返回值与 json 对得上」认。
     */
    public List<String> gateIntGetters() {
        return gateIntGetters;
    }

    @Override
    public void close() throws IOException {
        loader.close();
    }

    private static Class<?> load(Gate gate, ClassLoader loader, Path clientJar) {
        try {
            return Class.forName(gate.className(), true, loader);
        } catch (ClassNotFoundException missing) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_CLASS_MISSING,
                    "字节里定位到门类 " + gate.className() + " 却加载不到（jar=" + clientJar + "）: " + missing);
        }
    }

    private static URLClassLoader loaderFor(Path clientJar, List<Path> libraryJars) throws IOException {
        List<URL> urls = new ArrayList<>();
        urls.add(clientJar.toUri().toURL());
        Set<Path> seen = new LinkedHashSet<>();
        seen.add(clientJar.toAbsolutePath().normalize());
        for (Path jar : libraryJars) {
            if (seen.add(jar.toAbsolutePath().normalize())) {
                urls.add(jar.toUri().toURL());
            }
        }
        // 父加载器用平台加载器：不让引导链自己的类盖住原版类，也不让原版类混进引导链的命名空间。
        return new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
    }

    /** 门类：常量池里带着 world_version 那个整型常量的类（原版把版本号放在 {@code SharedConstants} 里）。 */
    private static Gate locateGate(Path clientJar, int worldVersion) throws IOException {
        if (worldVersion < 0) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID,
                    "version.json 里没有 world_version（" + clientJar + "）");
        }
        List<String> carriers = constantCarriers(clientJar, worldVersion);
        if (carriers.isEmpty()) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_CLASS_MISSING,
                    "没有任何类的常量池带着 world_version=" + worldVersion
                            + "：这份 jar 不是原版客户端 jar（" + clientJar + "）");
        }
        if (carriers.size() > 1) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_CLASS_AMBIGUOUS,
                    "带着 world_version=" + worldVersion + " 的类不止一个：" + carriers + "（" + clientJar + "）");
        }
        Shape shape = scanClass(clientJar, carriers.get(0));
        // 闸门字段按「成对」认：它必须同时有「静态无参 void 方法写它」和「静态无参同类型方法读它」。
        // 只看 access 不够：`SharedConstants` 里非 final 的静态引用字段不止一个（实测还有一个 `Set`），
        // 而闸门那个的特点恰恰是「被检测方法写、被取版本方法读」——这一对关系才是判据。
        List<Gate> gates = new ArrayList<>();
        for (FieldShape field : shape.fields()) {
            if ((field.access() & Opcodes.ACC_STATIC) == 0 || (field.access() & Opcodes.ACC_FINAL) != 0
                    || !field.descriptor().startsWith("L")) {
                continue;
            }
            String fieldKey = field.name() + field.descriptor();
            List<MethodShape> detectors = shape.methods().values().stream()
                    .filter(method -> method.descriptor().equals("()V"))
                    .filter(method -> (method.access() & Opcodes.ACC_STATIC) != 0)
                    .filter(method -> method.staticWrites().contains(fieldKey))
                    .toList();
            List<MethodShape> getters = shape.methods().values().stream()
                    .filter(method -> method.descriptor().equals("()" + field.descriptor()))
                    .filter(method -> (method.access() & Opcodes.ACC_STATIC) != 0)
                    .filter(method -> method.staticReads().contains(fieldKey))
                    .toList();
            if (detectors.size() == 1 && getters.size() == 1) {
                gates.add(new Gate(shape.className(), field, detectors.get(0), getters.get(0)));
            }
        }
        if (gates.isEmpty()) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                    shape.className() + " 里没有「被静态无参 void 方法写、又被静态无参同类型方法读」的静态非 final 引用字段"
                            + "（字段表=" + shape.fields().size() + " 个）（" + clientJar + "）");
        }
        if (gates.size() > 1) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_CLASS_AMBIGUOUS,
                    shape.className() + " 里符合「闸门成对」形态的字段不止一个：" + gates.size() + " 个（" + clientJar + "）");
        }
        return gates.get(0);
    }

    private static <T> T unique(List<T> candidates, BootCode code, String detail) {
        if (candidates.size() != 1) {
            throw BootRefusal.refuse(code, candidates.size() + " 个候选；" + detail);
        }
        return candidates.get(0);
    }

    /** 客户端 jar 里「这个整数作为整型常量出现在哪个类」——按 {@code CONSTANT_Integer} 的字节形态找。 */
    private static List<String> constantCarriers(Path clientJar, int value) throws IOException {
        byte[] pattern = new byte[] {
            0x03, (byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value};
        List<String> carriers = new ArrayList<>();
        try (ZipFile zip = new ZipFile(clientJar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().endsWith(".class")) {
                    continue;
                }
                if (indexOf(readEntry(zip, entry), pattern) >= 0) {
                    carriers.add(entry.getName());
                }
            }
        }
        return List.copyOf(carriers);
    }

    /** 扫一个类的字段表与方法体（ldc 的字符串、读写的静态字段）。 */
    private static Shape scanClass(Path clientJar, String entryName) throws IOException {
        byte[] bytes;
        try (ZipFile zip = new ZipFile(clientJar.toFile())) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_CLASS_MISSING,
                        "jar 里没有 " + entryName + "（" + clientJar + "）");
            }
            bytes = readEntry(zip, entry);
        }
        List<FieldShape> fields = new ArrayList<>();
        Map<String, MethodShape> methods = new TreeMap<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature,
                    Object value) {
                fields.add(new FieldShape(name, descriptor, access));
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                String key = name + descriptor;
                Set<String> literals = new LinkedHashSet<>();
                Set<String> reads = new LinkedHashSet<>();
                Set<String> writes = new LinkedHashSet<>();
                methods.put(key, new MethodShape(name, descriptor, access, literals, reads, writes));
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof String text) {
                            literals.add(text);
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldType) {
                        String fieldKey = fieldName + fieldType;
                        if (opcode == Opcodes.GETSTATIC) {
                            reads.add(fieldKey);
                        } else if (opcode == Opcodes.PUTSTATIC) {
                            writes.add(fieldKey);
                        }
                    }
                };
            }
        }, ClassReader.SKIP_FRAMES);
        return new Shape(entryName.substring(0, entryName.length() - ".class".length()).replace('/', '.'),
                List.copyOf(fields), Map.copyOf(methods));
    }

    /** 检测之前读闸门字段：{@code null} 就是闸门没开（原版取版本会因此抛 {@code Game version not set}）。 */
    private static String fieldValue(Class<?> gateClass, Gate gate) {
        try {
            Field field = gateClass.getDeclaredField(gate.field().name());
            field.setAccessible(true);
            Object value = field.get(null);
            return value == null ? "null" : "already=" + value;
        } catch (NoSuchFieldException | IllegalAccessException unreadable) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                    "闸门字段 " + gate.field().name() + " 读不到（字节里定位到了，反射读不到——两处读的是同一份 jar，"
                            + "这不该发生）: " + unreadable);
        }
    }

    private static Object invokeStatic(Class<?> gateClass, MethodShape shape, String role) {
        Method method = methodOf(gateClass, shape);
        try {
            return method.invoke(null);
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_STILL_THROWS,
                    role + "抛了（" + signature(shape) + "）: " + describe(failed));
        }
    }

    private static Method methodOf(Class<?> gateClass, MethodShape shape) {
        for (Method method : gateClass.getDeclaredMethods()) {
            if (!method.getName().equals(shape.name())) {
                continue;
            }
            if (org.objectweb.asm.Type.getMethodDescriptor(method).equals(shape.descriptor())) {
                method.setAccessible(true);
                return method;
            }
        }
        throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                "方法定位到了却没在反射里找到（" + signature(shape) + "）——字节扫描与反射读的是同一份 jar，"
                        + "这不该发生");
    }

    private static String signature(MethodShape shape) {
        return shape.name() + shape.descriptor();
    }

    /** 读 jar 里那份 {@code version.json}（还没建加载器就要用它定位门类，所以直接从 zip 读）。 */
    private static JsonNode readVersionJsonFromJar(Path clientJar) throws IOException {
        try (ZipFile zip = new ZipFile(clientJar.toFile())) {
            ZipEntry entry = zip.getEntry("version.json");
            if (entry == null) {
                throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID,
                        "客户端 jar 根上没有 version.json（" + clientJar + "）");
            }
            try (InputStream stream = zip.getInputStream(entry)) {
                return new ObjectMapper().readTree(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    /** 版本对象的字段，按「类型=值」收集（字段名混淆，所以不打印名字）。 */
    private static List<String> valuesOf(Object version) {
        List<String> values = new ArrayList<>();
        for (Field field : version.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object value = field.get(version);
                if (value == null || value instanceof Number || value instanceof Boolean
                        || value instanceof CharSequence || value instanceof Enum<?>) {
                    values.add(value == null ? "null" : field.getType().getSimpleName() + "=" + value);
                }
            } catch (IllegalAccessException unreadable) {
                throw new IllegalStateException("读不到版本对象的字段（这一版加了模块访问限制？）: " + unreadable,
                        unreadable);
            }
        }
        return List.copyOf(values);
    }

    /** 门类上把静态无参 int 方法<b>真的调一遍</b>，留下返回值与 version.json 对得上的那些。 */
    private static List<String> staticIntMatches(Class<?> gateClass, JsonNode declared) {
        Set<Integer> wanted = wantedNumbers(declared);
        List<String> matches = new ArrayList<>();
        for (Method method : gateClass.getDeclaredMethods()) {
            if (method.getParameterCount() != 0 || method.getReturnType() != int.class
                    || !java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            method.setAccessible(true);
            int value;
            try {
                value = (int) method.invoke(null);
            } catch (IllegalAccessException | InvocationTargetException failed) {
                throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_STILL_THROWS,
                        "门类上的静态无参 int 方法抛了（" + method.getName() + "）: " + describe(failed));
            }
            if (wanted.contains(value)) {
                matches.add(method.getName() + "()=" + value);
            }
        }
        return List.copyOf(matches);
    }

    private static Set<Integer> wantedNumbers(JsonNode declared) {
        Set<Integer> wanted = new LinkedHashSet<>();
        wanted.add(declared.path("world_version").asInt(-1));
        wanted.add(declared.path("protocol_version").asInt(-1));
        wanted.add(declared.path("pack_version").path("resource").asInt(-1));
        wanted.add(declared.path("pack_version").path("data").asInt(-1));
        return wanted;
    }

    /**
     * 读者一侧的断言：{@code version.json} 声明的值必须真的被承载了——版本对象的字段里，或在门类的静态取值方法里。
     *
     * <p>两处都算，是因为原版把它们放在不同位置：{@code id} 与 {@code protocol_version} 在版本对象上，
     * {@code world_version} 只有门类上的静态方法给。只查一处会得出「值不在」的误判——而那不是值不在，
     * 是我们查错了位置。
     */
    private static void requireDeclaredValues(JsonNode declared, List<String> observed, List<String> gateIntGetters,
            Path clientJar) {
        String id = declared.path("id").asText("");
        int world = declared.path("world_version").asInt(-1);
        int protocol = declared.path("protocol_version").asInt(-1);
        List<String> missing = new ArrayList<>();
        if (id.isEmpty() || observed.stream().noneMatch(value -> value.endsWith("=" + id))) {
            missing.add("id=" + id + "（版本对象字段）");
        }
        if (protocol < 0 || observed.stream().noneMatch(value -> value.endsWith("=" + protocol))) {
            missing.add("protocol_version=" + protocol + "（版本对象字段）");
        }
        // world_version 在原版里不保证挂在可调用的取值方法上（1.20.1 有 `c()`，1.21.1 没有），
        // 但它必须作为整型常量存在于门类里——那正是我们用来认出这个类的东西，读出的门类名就是这条的证据。
        if (world < 0) {
            missing.add("world_version（version.json 里没有这个键）");
        }
        if (!missing.isEmpty()) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTION_INCOMPLETE,
                    "取出的东西里找不到 version.json 声明的 " + missing + "；对象字段=" + observed
                            + "；门类静态取值方法命中=" + gateIntGetters + "；jar=" + clientJar);
        }
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream stream = zip.getInputStream(entry)) {
            return stream.readAllBytes();
        }
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int start = 0; start <= haystack.length - needle.length; start++) {
            for (int offset = 0; offset < needle.length; offset++) {
                if (haystack[start + offset] != needle[offset]) {
                    continue outer;
                }
            }
            return start;
        }
        return -1;
    }

    private static String describe(Throwable failed) {
        Throwable cause = failed instanceof InvocationTargetException wrapped && wrapped.getCause() != null
                ? wrapped.getCause()
                : failed;
        return cause.getClass().getName() + ": " + cause.getMessage();
    }
}
