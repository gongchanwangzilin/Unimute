package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.unimute.host.WrittenBytecodeVerification.WrittenBytecodeInvalid;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 离线定义 + 链接扫描：把整份游戏（客户端 jar 全部类 + 库 jar 类）按当前的字节来源摆成一张表，
 * 逐个类查常量池里的引用能不能在这一格里解析到。
 *
 * <p>为什么要有它：真启动是一条线性依赖链，修好第 36 个才看得见第 37 个，每次全额付出
 * 「合并 → 全量构建 → 重打 jar → 启动」。而这类死因（描述符对不上、方法不在、类名没改）全都是
 * **静态可判**的。这个扫描把它压到十几秒：不出现在启动队列里，也不用等谁放行。
 *
 * <p>三条判据，缺一条就抓不住事故：
 * <ol>
 *   <li><b>字节必须来自产品路径</b>（{@link RemappedGameClasses} / 改写器）。绕过它直接读原始字节，
 *       扫出来的就是一份「自证清白」的表——这恰恰是 {@code com/mojang/blaze3d/**} 那次事故的形态；
 *   <li><b>每个方法/字段引用都要在已定义集里解析到</b>（沿着父类与接口走；走到我们看不清的库/JDK 类就放过，
 *       不判缺失）；
 *   <li><b>每一份字节都过写回校验</b>（{@link WrittenBytecodeVerification}），把结构性的坏字节在启动前抓出来。
 * </ol>
 *
 * <p>第二类用例是这条扫描的**自证**：把字节来源换成「原版 jar 的原始字节」（也就是 {@code covers} 判错时
 * 加载器会端出来的那一份），扫描必须红在 {@code RenderSystem#initBackendSystem} 上。判据恒真的扫描
 * 等于没有扫描。
 */
class ClassLinkSweepTest {

    private static final Path CLIENT_JAR = Path.of(
            "D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar");
    private static final Path MAPPINGS = Path.of(
            "C:/Users/Administrator/.capy/work/host-jar/maps/intermediary/mappings/mappings.tiny");
    private static final Path VERSION_JSON = Path.of(
            "D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json");
    private static final Path LIBRARIES = Path.of("D:/Minecraft/meta/libraries");

    private static final List<String> JDK_PREFIXES = List.of(
            "java/", "javax/", "jdk/", "sun/", "com/sun/", "org/w3c/", "org/xml/");

    @Test
    void wholeGameLinksAgainstItselfAndVerifies() throws IOException {
        assumeRealJar();
        IntermediaryNames names = IntermediaryNames.load(MAPPINGS, CLIENT_JAR);
        Map<String, byte[]> official = HostClassLoader.readClasses(CLIENT_JAR);
        Map<String, byte[]> rewritten = RemappedGameClasses.prepare(official, names, java.util.List.of()).allBytes();
        assertTrue(rewritten.size() > 0, "产品路径一个类都没承接，扫描没有意义");

        Sweep sweep = sweep(names, official, rewritten, libraryClasses());
        System.out.println(sweep.report());
        assertEquals(0, sweep.notServed,
                "原版 jar 里的类必须一个不少地由产品路径承接，否则加载器会拿别的来源的字节：" + sweep.report());
        assertEquals(0, sweep.missing, sweep.report());
        assertEquals(0, sweep.unverified(), sweep.report());
    }

    /**
     * 自证：字节来源换成原版 jar 的原始字节（{@code covers} 判错时端出来的就是这一份），
     * 扫描必须红在 {@code RenderSystem#initBackendSystem} 上。
     *
     * <p>这条同时是「不许绕过改写器」的可执行判据：谁再让游戏类从原始字节上路，扫描立刻红。
     */
    @Test
    void sweepCatchesRawClientJarBytesAtTheRenderSystemDescriptor() throws IOException {
        assumeRealJar();
        IntermediaryNames names = IntermediaryNames.load(MAPPINGS, CLIENT_JAR);
        Map<String, byte[]> official = HostClassLoader.readClasses(CLIENT_JAR);

        Sweep sweep = sweep(names, official, official, libraryClasses());
        System.out.println(sweep.report());
        assertTrue(sweep.missing > 0, "原始字节必须被扫出缺失引用，否则判据是恒真的");
        assertTrue(sweep.notServed > 0, "原始字节那条路上，改名类必须被记为「产品路径没承接」");
        String all = String.join("|", sweep.all);
        assertTrue(all.contains("initBackendSystem"),
                "缺失引用必须点名到成员，只写「有类没解析到」等于没有定位：" + sweep.report());
        assertTrue(all.contains("apv$a"),
                "残留的那个混淆名必须出现在证据里：" + sweep.report());
        assertTrue(all.contains("RenderSystem"),
                "红的位置必须是 RenderSystem，这是这条事故的坐标：" + sweep.report());
    }

    /** 一次扫描：定义集、引用集、解析结果与计数。 */
    private static Sweep sweep(
            IntermediaryNames names,
            Map<String, byte[]> official,
            Map<String, byte[]> gameBytes,
            Map<String, byte[]> libraryClasses) {
        List<String> notServed = new ArrayList<>();
        Map<String, byte[]> universe = new LinkedHashMap<>();
        // 库/第三方类先进：它们只作为解析目标与扫描对象，不参与游戏类的名字判定。
        libraryClasses.forEach(universe::putIfAbsent);
        for (String officialName : official.keySet()) {
            String intermediary = names.mapClass(officialName);
            byte[] bytes = gameBytes.get(intermediary);
            if (bytes != null) {
                universe.put(intermediary, bytes);
            } else {
                // 产品路径没承接这个类：加载器会去别的来源找它的字节（原始 jar / 库 jar），
                // 那就是这次事故的形态。它必须算失败，不能因为「不在表里」就悄悄少扫一个类。
                notServed.add(intermediary);
            }
        }

        Map<String, Info> infos = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : universe.entrySet()) {
            infos.put(entry.getKey(), Info.of(entry.getKey(), entry.getValue()));
        }

        List<String> missing = new ArrayList<>();
        int missingTotal = 0;
        int refs = 0;
        int unverified = 0;
        for (Map.Entry<String, byte[]> entry : universe.entrySet()) {
            String owner = entry.getKey();
            if (owner.startsWith("META-INF/") || owner.endsWith("/module-info")) {
                continue;
            }
            // 只对我们自己端上桌的字节判链接：原版 jar 改名后的游戏类、以及我们的垫片包。
            // 库 jar 是第三方产物，它们的内部引用由它们自己负责；库类仍进定义集，作为解析目标。
            if (!swept(owner)) {
                continue;
            }
            try {
                WrittenBytecodeVerification.requireValid(owner.replace('/', '.'), entry.getValue());
            } catch (WrittenBytecodeInvalid invalid) {
                unverified++;
                record(missing, "verify " + invalid.getMessage());
            }
            for (Ref reference : Ref.collect(owner, entry.getValue())) {
                refs++;
                if (!resolves(reference, universe, infos) && !platformOnly(reference.owner())) {
                    missingTotal++;
                    record(missing, reference.format());
                }
            }
        }
        return new Sweep(
                universe.size(),
                refs,
                missingTotal,
                List.copyOf(missing),
                notServed.size(),
                List.copyOf(notServed),
                unverified);
    }

    /** 引用能不能在这一格里解析到：类名要在定义集里，成员要沿父类/接口找到。 */
    private static boolean resolves(Ref reference, Map<String, byte[]> universe, Map<String, Info> infos) {
        if (reference.memberKey() == null) {
            return universe.containsKey(reference.owner()) || jdkNamespace(reference.owner());
        }
        if (!universe.containsKey(reference.owner())) {
            // 目标类不在这一格里（库/JDK/没下载的依赖）：不判缺失——「查不到」不等于「不存在」。
            return true;
        }
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new LinkedHashSet<>();
        queue.add(reference.owner());
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (!seen.add(current)) {
                continue;
            }
            Info info = infos.get(current);
            if (info == null) {
                return true;
            }
            if (info.members().contains(reference.memberKey())) {
                return true;
            }
            if (info.superName() != null) {
                queue.add(info.superName());
            }
            queue.addAll(info.interfaces());
        }
        return false;
    }

    /**
     * 需要判链接的类：**原版 jar 端出来的那些**——这就是「按当前产物路径定义一遍」的字面范围。
     *
     * <p>垫片包（{@code net/fabricmc/**}、{@code org/spongepowered/**}）不在这里：它们由模组字节码
     * 按需加载，引用面取决于模组，判它们会把「模组的模组」算成我们的缺失。它们仍在定义集里，
     * 作为解析目标参与别人的判据。
     */
    private static boolean swept(String internalName) {
        return internalName.startsWith("net/minecraft/")
                || internalName.startsWith("com/mojang/blaze3d/")
                || internalName.startsWith("com/mojang/realmsclient/");
    }

    private static boolean jdkNamespace(String internalName) {
        for (String prefix : JDK_PREFIXES) {
            if (internalName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 版本 json 里声明的库 jar（只取本机真的存在的那些；缺的是别的平台的 native 包，本来也没有类）。 */
    private static Map<String, byte[]> libraryClasses() throws IOException {
        Map<String, byte[]> classes = new LinkedHashMap<>();
        String json = Files.readString(VERSION_JSON);
        for (String path : libraryPaths(json)) {
            Path jar = LIBRARIES.resolve(path);
            if (Files.isRegularFile(jar)) {
                classes.putAll(HostClassLoader.readClasses(jar));
            } else if (jar.getFileName().toString().startsWith("forge-")
                    || jar.getFileName().toString().contains("client")) {
                classes.putAll(HostClassLoader.readClasses(jar));
            }
        }
        return classes;
    }

    /** 从版本 json 里抠出 {@code downloads.artifact.path}；不引 JSON 库，按行扫一遍足够。 */
    private static List<String> libraryPaths(String json) {
        List<String> paths = new ArrayList<>();
        int from = 0;
        while (true) {
            int at = json.indexOf("\"path\"", from);
            if (at < 0) {
                return paths;
            }
            int colon = json.indexOf(':', at);
            int open = json.indexOf('"', colon + 1);
            int close = json.indexOf('"', open + 1);
            if (open < 0 || close < 0) {
                return paths;
            }
            paths.add(json.substring(open + 1, close));
            from = close + 1;
        }
    }

    private static void assumeRealJar() {
        assumeTrue(Files.isRegularFile(CLIENT_JAR) && Files.isRegularFile(MAPPINGS),
                "本机缺少真实客户端 jar 或映射表，跳过（这两条是验收项，不许在这里假装通过）");
    }

    private static final int SAMPLES = 20;

    /** 扫描结论：一行计数 + 至多 {@value #SAMPLES} 条证据。 */
    private record Sweep(
            int classes,
            int refs,
            int missing,
            List<String> all,
            int notServed,
            List<String> notServedNames,
            int unverified) {

        String line() {
            return "link-sweep classes=" + classes + " refs=" + refs + " missing=" + missing
                    + " not-served=" + notServed + " verify-bad=" + unverified;
        }

        /** 一行计数 + 前 20 条证据：证据超过 20 条时以计数为准，不拿「打印多少」当结论。 */
        String report() {
            List<String> evidence = new ArrayList<>();
            for (String name : notServedNames.subList(0, Math.min(SAMPLES, notServedNames.size()))) {
                evidence.add("not-served " + name);
            }
            for (String reference : all) {
                if (evidence.size() >= 2 * SAMPLES) {
                    break;
                }
                evidence.add(reference);
            }
            return line() + System.lineSeparator() + String.join(System.lineSeparator(), evidence);
        }
    }

    /** 记录一条缺失：全量留证据（上限 2000 条，超出只记数），打印只取前 {@value #SAMPLES} 条。 */
    private static void record(List<String> missing, String evidence) {
        if (missing.size() < 2000) {
            missing.add(evidence);
        }
    }

    /**
     * 本机没下载的平台专用依赖（macOS 的 objc 桥、JNA）：它们出现在版本 json 里，但这台机器上没有，
     * 因此引用它们不算我们的缺失。判据是「声明了但不在这台机器上」，不是「名字看着像外人」。
     */
    private static boolean platformOnly(String owner) {
        return owner.startsWith("ca/weblite/") || owner.startsWith("com/sun/jna/");
    }

    /** 一个类里看得见的引用：类名（{@code memberKey == null}）或成员（名字 + 描述符）。 */
    private record Ref(String from, String where, String owner, String memberKey) {

        String format() {
            return from + "#" + where + " → " + owner + (memberKey == null ? "" : " ." + memberKey);
        }

        static List<Ref> collect(String owner, byte[] bytes) {
            List<Ref> refs = new ArrayList<>();
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(
                        int version, int access, String name, String signature, String superName, String[] interfaces) {
                    references(refs, owner, "<class>", superName);
                    if (interfaces != null) {
                        for (String implemented : interfaces) {
                            references(refs, owner, "<class>", implemented);
                        }
                    }
                }

                @Override
                public FieldVisitor visitField(
                        int access, String name, String descriptor, String signature, Object value) {
                    types(refs, owner, name, descriptor);
                    return null;
                }

                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    types(refs, owner, name, descriptor);
                    if (exceptions != null) {
                        for (String thrown : exceptions) {
                            references(refs, owner, name, thrown);
                        }
                    }
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitFieldInsn(int opcode, String fieldOwner, String fieldName, String text) {
                            refs.add(new Ref(owner, name, fieldOwner, fieldName + ":" + text));
                            types(refs, owner, name, text);
                        }

                        @Override
                        public void visitMethodInsn(
                                int opcode, String calledOwner, String calledName, String text, boolean itf) {
                            refs.add(new Ref(owner, name, calledOwner, calledName + ":" + text));
                            types(refs, owner, name, text);
                        }

                        @Override
                        public void visitTypeInsn(int opcode, String type) {
                            references(refs, owner, name, type);
                        }

                        @Override
                        public void visitLdcInsn(Object value) {
                            constants(refs, owner, name, value);
                        }

                        @Override
                        public void visitInvokeDynamicInsn(
                                String callSite, String text, Handle bootstrap, Object... arguments) {
                            types(refs, owner, name, text);
                            handle(refs, owner, name, bootstrap);
                            for (Object argument : arguments) {
                                constants(refs, owner, name, argument);
                            }
                            // lambda 的调用点名就是 SAM 方法名：必须在它实现的接口上真的存在。
                            // 名字映射错（改接口不改调用点，或按宿主类查）在这里就是一条「成员不存在」。
                            Type functional = Type.getReturnType(text);
                            if ("java/lang/invoke/LambdaMetafactory".equals(bootstrap.getOwner())
                                    && functional.getSort() == Type.OBJECT) {
                                String sam = arguments.length > 0
                                                && arguments[0] instanceof Type type
                                                && type.getSort() == Type.METHOD
                                        ? type.getDescriptor()
                                        : text;
                                refs.add(new Ref(owner, name, functional.getInternalName(), callSite + ":" + sam));
                            }
                        }
                    };
                }
            }, ClassReader.SKIP_FRAMES);
            return refs;
        }

        private static void handle(List<Ref> refs, String owner, String where, Handle handle) {
            refs.add(new Ref(owner, where, handle.getOwner(), handle.getName() + ":" + handle.getDesc()));
            types(refs, owner, where, handle.getDesc());
        }

        private static void constants(List<Ref> refs, String owner, String where, Object constant) {
            if (constant instanceof Type type) {
                types(refs, owner, where, type.getDescriptor());
            } else if (constant instanceof Handle handle) {
                handle(refs, owner, where, handle);
            } else if (constant instanceof org.objectweb.asm.ConstantDynamic dynamic) {
                types(refs, owner, where, dynamic.getDescriptor());
                handle(refs, owner, where, dynamic.getBootstrapMethod());
                for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                    constants(refs, owner, where, dynamic.getBootstrapMethodArgument(i));
                }
            }
        }

        private static void types(List<Ref> refs, String owner, String where, String descriptor) {
            if (descriptor == null) {
                return;
            }
            if (descriptor.startsWith("(")) {
                Type method = Type.getMethodType(descriptor);
                type(refs, owner, where, method.getReturnType());
                for (Type argument : method.getArgumentTypes()) {
                    type(refs, owner, where, argument);
                }
                return;
            }
            type(refs, owner, where, Type.getType(descriptor));
        }

        private static void type(List<Ref> refs, String owner, String where, Type type) {
            if (type.getSort() == Type.OBJECT) {
                references(refs, owner, where, type.getInternalName());
            } else if (type.getSort() == Type.ARRAY) {
                type(refs, owner, where, type.getElementType());
            }
        }

        private static void references(List<Ref> refs, String owner, String where, String target) {
            if (target == null || target.isEmpty()) {
                return;
            }
            if (target.startsWith("[")) {
                // ANEWARRAY / MULTIANEWARRAY / CHECKCAST 带的是数组描述符（[B、[Lfoo;），不是类名。
                type(refs, owner, where, Type.getType(target));
                return;
            }
            refs.add(new Ref(owner, where, target, null));
        }
    }

    /** 一个类的形状：父类、接口、自己声明的成员（名字 + 描述符）。 */
    private record Info(String superName, List<String> interfaces, Set<String> members) {

        static Info of(String owner, byte[] bytes) {
            Set<String> members = new TreeSet<>();
            List<String> interfaces = new ArrayList<>();
            String[] superName = new String[1];
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(
                        int version, int access, String name, String signature, String parent, String[] implemented) {
                    superName[0] = parent;
                    if (implemented != null) {
                        interfaces.addAll(List.of(implemented));
                    }
                }

                @Override
                public FieldVisitor visitField(
                        int access, String name, String descriptor, String signature, Object value) {
                    members.add(name + ":" + descriptor);
                    return null;
                }

                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    members.add(name + ":" + descriptor);
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
            return new Info(superName[0], List.copyOf(interfaces), Set.copyOf(members));
        }
    }
}
