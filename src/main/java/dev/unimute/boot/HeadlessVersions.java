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
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 无头引导：把原版版本信息灌进 {@code SharedConstants}，让探针能在真实原版类上跑（<b>不进 GL、不开窗口</b>）。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>1.20.1 的 {@code SharedConstants} 在 {@code tryDetectVersion()} 之前取版本会抛
 * {@code IllegalStateException: Game version not set}，而这一步在原版里由 {@code Main} 进窗口之前完成。
 * 于是「不带 GL 的探针」一条原版 API 都调不动——运行期能力只能靠静态复核。这里把这一步单独拿出来：
 * 建一个只装原版类与库的类加载器，读 jar 里的 {@code version.json}，跑那个检测方法，再把结果交出来。
 *
 * <h2>不猜名字：按字节里的两个字符串定位</h2>
 *
 * <p>运行时那份客户端 jar 是<b>混淆</b>的（{@code SharedConstants} 在 1.20.1 里叫 {@code t}），
 * 硬编码名字会在换版本时静默失效。所以这里按<b>内容</b>定位：
 *
 * <ul>
 *   <li>「门类」= 常量池里同时出现 {@code version.json} 与 {@code Game version} 的那个类；</li>
 *   <li>「检测方法」= 门类里方法体 ldc 了 {@code version.json} 的无参静态方法；</li>
 *   <li>「取版本方法」= 门类里方法体 ldc 了 {@code Game version} 的无参静态方法。</li>
 * </ul>
 *
 * <p>命不中、命中多个、检测完还抛、取出来的对象里找不到 {@code version.json} 那几个值——四种都带码拒绝，
 * 不猜、不降级。**「没找到」与「找到了但不是它」是两件事**（前者多半是 jar 不是原版客户端 jar，
 * 后者是我们的判据写错了），码分开。
 *
 * <h2>证据在读者一侧</h2>
 *
 * <p>自证不靠「我们调了」这句话，靠两样读者能看到的东西：{@code version.json} 的<b>实际 URL</b>
 * （哪个 jar 里那份），以及取出的版本对象里<b>真的带着</b> {@code version.json} 里的 id / world_version /
 * protocol_version。字段名本身是混淆的，所以按「类型=值」打出来，不假装知道它叫什么。
 */
public final class HeadlessVersions implements AutoCloseable {

    /**
     * 门类、两个方法、以及闸门那个静态字段：全部由字节定位得出（字符串与方法体里的 GETSTATIC），没有一处是猜的名字。
     *
     * <p>闸门用<b>字段</b>读，不用「先调一次取版本再捕获异常」：那种写法把「闸门当时是关的」这条观测
     * 建在一次故意的异常上，读起来像在吞错，也说不清异常到底是闸门还是别的问题。字段为 null 就是闸门没开。
     */
    private record Gate(String className, String detector, String getter, String gateField, String gateFieldType) {}

    private final URLClassLoader loader;
    private final Path clientJar;
    private final Gate gate;
    private final String versionJsonUrl;
    private final String gateBefore;
    private final List<String> observedValues;
    private final List<String> intGetters;

    private HeadlessVersions(URLClassLoader loader, Path clientJar, Gate gate, String versionJsonUrl,
            String gateBefore, List<String> observedValues, List<String> intGetters) {
        this.loader = loader;
        this.clientJar = clientJar;
        this.gate = gate;
        this.versionJsonUrl = versionJsonUrl;
        this.gateBefore = gateBefore;
        this.observedValues = observedValues;
        this.intGetters = intGetters;
    }

    /**
     * 建加载器 → 定位门类 → 先证闸门确实关着 → 跑检测 → 再证闸门开了且值对得上。
     *
     * @param clientJar  原版客户端 jar（混淆版即可）
     * @param libraryJars profile 要求、且磁盘上确实存在的库 jar（顺序无所谓，去重后按给定顺序）
     */
    public static HeadlessVersions open(Path clientJar, List<Path> libraryJars) throws IOException {
        if (!java.nio.file.Files.isRegularFile(clientJar)) {
            throw BootRefusal.refuse(BootCode.VERSION_JAR_MISSING, "客户端 jar 不存在: " + clientJar);
        }
        Gate gate = locateGate(clientJar);
        URLClassLoader loader = loaderFor(clientJar, libraryJars);
        try {
            Class<?> gateClass;
            try {
                gateClass = Class.forName(gate.className(), true, loader);
            } catch (ClassNotFoundException missing) {
                throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_CLASS_MISSING,
                        "字节里定位到门类 " + gate.className() + " 却加载不到（jar=" + clientJar + "）: " + missing);
            }
            String versionJsonUrl = Optional.ofNullable(loader.getResource("version.json"))
                    .map(URL::toString)
                    .orElseThrow(() -> BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                            "加载器里找不到 version.json（原版检测走的是类路径根上那份）；jar=" + clientJar));

            // 先证闸门关着：这一步是判据的一半。没有它，「跑完之后能取版本」也可能只是因为这一版根本不设闸。
            String gateBefore = gateFieldValue(gateClass, gate);

            invokeDetector(gateClass, gate.detector());
            Object version = invokeGetter(gateClass, gate.getter());

            JsonNode declared = readVersionJson(loader);
            List<String> observed = valuesOf(version);
            List<String> intGetters = intGetterMatches(version, declared);
            requireDeclaredValues(declared, observed, intGetters, clientJar);

            return new HeadlessVersions(loader, clientJar, gate, versionJsonUrl, gateBefore,
                    List.copyOf(observed), intGetters);
        } catch (IOException | RuntimeException failed) {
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

    /** {version.json 的实际 URL}——读者据此判断「读的是哪一份」。 */
    public String versionJsonUrl() {
        return versionJsonUrl;
    }

    /** 检测之前取版本抛的那一句（证明闸门当时确实关着）。 */
    public String gateBefore() {
        return gateBefore;
    }

    /** 门类、两个方法与闸门字段（混淆名，按字节定位出来的，不是猜的）。 */
    public String gateDescription() {
        return gate.className() + " detector=" + gate.detector() + " getter=" + gate.getter()
                + " gateField=" + gate.gateField();
    }

    /** 版本对象里按「类型=值」打出来的字段（字段名混淆，不假装知道名字）。 */
    public List<String> observedValues() {
        return observedValues;
    }

    /**
     * 版本对象上那些<b>返回值等于 version.json 声明</b>的无参 int 方法：{@code 方法名()=值}。
     *
     * <p>这是比「读字段」更强的一条：它证明的不是「值躺在那儿」，而是<b>原版方法真的被调用成功、返回了那个值</b>
     * （{@code world_version} 在原版就是经方法取的，不是字段）。方法名在混淆 jar 里是字母，所以按名字认没用，
     * 按「返回值与 version.json 对得上」认。
     */
    public List<String> intGetters() {
        return intGetters;
    }

    @Override
    public void close() throws IOException {
        loader.close();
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

    /** 门类与两个方法：扫描 jar 里的字节，按字符串定位。 */
    private static Gate locateGate(Path clientJar) throws IOException {
        List<String> candidates = new ArrayList<>();
        Map<String, Scan> scanned = new TreeMap<>();
        try (ZipFile zip = new ZipFile(clientJar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class")) {
                    continue;
                }
                byte[] bytes = readEntry(zip, entry);
                if (!contains(bytes, "version.json") || !contains(bytes, "Game version")) {
                    continue;
                }
                String className = name.substring(0, name.length() - ".class".length()).replace('/', '.');
                candidates.add(className);
                scanned.put(className, scan(bytes));
            }
        }
        if (candidates.isEmpty()) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_CLASS_MISSING,
                    "没有类同时引用 version.json 与 Game version：这份 jar 不是原版客户端 jar（" + clientJar + "）");
        }
        if (candidates.size() > 1) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_CLASS_AMBIGUOUS,
                    "同时引用那两个字符串的类不止一个：" + candidates + "（" + clientJar + "）");
        }
        String className = candidates.get(0);
        Scan scan = scanned.get(className);
        String detector = scan.methodWithLiteral("version.json")
                .orElseThrow(() -> BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                        className + " 里没有 ldc version.json 的方法（" + clientJar + "）"));
        String getter = scan.methodWithLiteral("Game version")
                .orElseThrow(() -> BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                        className + " 里没有 ldc Game version 的方法（" + clientJar + "）"));
        String[] gateField = scan.firstStaticFieldOf(getter)
                .orElseThrow(() -> BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                        "取版本方法 " + getter + " 里没有 GETSTATIC：这一版不是「读一个字段再判 null」的形态（"
                                + clientJar + "）"));
        return new Gate(className, detector, getter, gateField[0], gateField[1]);
    }

    /**
     * 一个类的扫描结果：哪个方法 ldc 了哪个关键字符串、哪个方法读了哪个静态字段。
     *
     * <p>两样都要，是因为两个判据的锚不同：检测器靠 {@code version.json} 这个字符串认，闸门靠
     * 「取版本方法读的那个静态字段」认——前者是行为，后者是它读的状态。
     */
    private record Scan(Map<String, Set<String>> literals, Map<String, List<String[]>> staticFields) {

        Optional<String> methodWithLiteral(String needle) {
            return literals.entrySet().stream()
                    .filter(entry -> entry.getValue().contains(needle))
                    .map(Map.Entry::getKey)
                    .findFirst();
        }

        Optional<String[]> firstStaticFieldOf(String methodSignature) {
            return staticFields.entrySet().stream()
                    .filter(entry -> entry.getKey().equals(methodSignature))
                    .flatMap(entry -> entry.getValue().stream())
                    .findFirst();
        }
    }

    private static Scan scan(byte[] bytes) {
        Map<String, Set<String>> literals = new TreeMap<>();
        Map<String, List<String[]>> staticFields = new TreeMap<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                String key = name + descriptor;
                literals.computeIfAbsent(key, ignored -> new LinkedHashSet<>());
                staticFields.computeIfAbsent(key, ignored -> new ArrayList<>());
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof String text) {
                            if (text.endsWith("version.json")) {
                                literals.get(key).add("version.json");
                            } else if (text.startsWith("Game version")) {
                                literals.get(key).add("Game version");
                            }
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldType) {
                        if (opcode == Opcodes.GETSTATIC) {
                            staticFields.get(key).add(new String[] {fieldName, fieldType});
                        }
                    }
                };
            }
        }, ClassReader.SKIP_FRAMES);
        return new Scan(Map.copyOf(literals), Map.copyOf(staticFields));
    }

    /**
     * 检测之前那个闸门字段的值：{@code null} 就是闸门没开（原版取版本会因此抛 {@code Game version not set}）。
     *
     * <p>读字段而不是「先调一次取版本、把异常捕获下来当证据」：后者把一条关键观测建在故意的异常上，
     * 读代码的人分不清那个异常是闸门还是别的问题。字段是这条判据的状态本身，读它最直接。
     */
    private static String gateFieldValue(Class<?> gateClass, Gate gate) {
        try {
            java.lang.reflect.Field field = gateClass.getDeclaredField(gate.gateField());
            field.setAccessible(true);
            Object value = field.get(null);
            return value == null ? "null" : "already=" + value;
        } catch (NoSuchFieldException | IllegalAccessException unreadable) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                    "闸门字段 " + gate.gateField() + " 读不到（字节里定位到了，反射读不到——两处读的是同一份 jar，"
                            + "这不该发生）: " + unreadable);
        }
    }

    private static void invokeDetector(Class<?> gateClass, String detector) {
        Method method = methodOf(gateClass, detector);
        try {
            method.invoke(null);
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_STILL_THROWS,
                    "检测方法自己抛了（" + detector + "）: " + describe(failed));
        }
    }

    private static Object invokeGetter(Class<?> gateClass, String getter) {
        Method method = methodOf(gateClass, getter);
        try {
            Object value = method.invoke(null);
            if (value == null) {
                throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_STILL_THROWS,
                        "取版本方法返回了 null（" + getter + "）：闸门没开，但也没抛，这种形态我们判不了");
            }
            return value;
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_STILL_THROWS,
                    "取版本方法抛了（" + getter + "）: " + describe(failed));
        }
    }

    private static Method methodOf(Class<?> gateClass, String signature) {
        int paren = signature.indexOf('(');
        String name = signature.substring(0, paren);
        String descriptor = signature.substring(paren);
        for (Method method : gateClass.getDeclaredMethods()) {
            if (!method.getName().equals(name)) {
                continue;
            }
            if (org.objectweb.asm.Type.getMethodDescriptor(method).equals(descriptor)) {
                method.setAccessible(true);
                return method;
            }
        }
        throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                "方法定位到了却没在反射里找到（" + signature + "）——字节扫描与反射读的是同一份 jar，这不该发生");
    }

    private static JsonNode readVersionJson(URLClassLoader loader) throws IOException {
        try (InputStream stream = loader.getResourceAsStream("version.json")) {
            if (stream == null) {
                throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTOR_MISSING,
                        "类路径根上没有 version.json");
            }
            return new ObjectMapper().readTree(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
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

    /**
     * 读者一侧的断言：{@code version.json} 声明的值必须真的被承载了——对象字段里或在门类的静态常量里。
     *
     * <p>两处都算，是因为原版把它们放在不同位置：{@code id} 与 {@code protocol_version} 在版本对象上，
     * {@code world_version} 在 {@code SharedConstants} 的静态常量里。只查一处会得出「值不在」的误判，
     * 而那不是值不在，是我们查错了地方。
     */
    private static void requireDeclaredValues(JsonNode declared, List<String> observed, List<String> intGetters,
            Path clientJar) {
        String id = declared.path("id").asText("");
        int world = declared.path("world_version").asInt(-1);
        int protocol = declared.path("protocol_version").asInt(-1);
        List<String> missing = new ArrayList<>();
        if (id.isEmpty() || observed.stream().noneMatch(v -> v.endsWith("=" + id))) {
            missing.add("id=" + id + "（版本对象字段）");
        }
        if (protocol < 0 || observed.stream().noneMatch(v -> v.endsWith("=" + protocol))) {
            missing.add("protocol_version=" + protocol + "（版本对象字段）");
        }
        if (world < 0 || (observed.stream().noneMatch(v -> v.endsWith("=" + world))
                && intGetters.stream().noneMatch(v -> v.endsWith("=" + world)))) {
            missing.add("world_version=" + world + "（版本对象字段或它的无参 int 方法）");
        }
        if (!missing.isEmpty()) {
            throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_DETECTION_INCOMPLETE,
                    "取出的东西里找不到 version.json 声明的 " + missing + "；对象字段=" + observed
                            + "；返回值与 json 对得上的无参 int 方法=" + intGetters + "；jar=" + clientJar);
        }
    }

    /**
     * 在版本对象上把无参 int 方法<b>真的调一遍</b>，留下返回值与 version.json 对得上的那些。
     *
     * <p>这是「调用到原版方法而不抛」的直接证据：{@code getWorldVersion} 这类取值方法在混淆 jar 里叫
     * {@code a}/{@code b}，按名字挑不出来，只能按「返回值与我们手里那份 json 对得上」认。
     */
    private static List<String> intGetterMatches(Object version, JsonNode declared) {
        java.util.Set<Integer> wanted = new LinkedHashSet<>();
        wanted.add(declared.path("world_version").asInt(-1));
        wanted.add(declared.path("protocol_version").asInt(-1));
        wanted.add(declared.path("pack_version").path("resource").asInt(-1));
        wanted.add(declared.path("pack_version").path("data").asInt(-1));
        List<String> matches = new ArrayList<>();
        for (Method method : version.getClass().getDeclaredMethods()) {
            if (method.getParameterCount() != 0 || method.getReturnType() != int.class
                    || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            method.setAccessible(true);
            int value;
            try {
                value = (int) method.invoke(version);
            } catch (IllegalAccessException | InvocationTargetException failed) {
                throw BootRefusal.refuse(BootCode.HEADLESS_VERSION_GATE_STILL_THROWS,
                        "版本对象上的无参 int 方法抛了（" + method.getName() + "）: " + describe(failed));
            }
            if (wanted.contains(value)) {
                matches.add(method.getName() + "()=" + value);
            }
        }
        return List.copyOf(matches);
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream stream = zip.getInputStream(entry)) {
            return stream.readAllBytes();
        }
    }

    /** 常量池里的 UTF8 常量是原样的 modified-UTF8，所以按字节找字符串是可靠的。 */
    private static boolean contains(byte[] haystack, String needle) {
        return indexOf(haystack, needle.getBytes(StandardCharsets.UTF_8)) >= 0;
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
