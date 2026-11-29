package dev.unimute.host;

import dev.unimute.preflight.host.HostNameMappings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;

/**
 * 「原版 jar 的混淆名 → intermediary 名」的对照与继承解析：运行期宿主的类名翻译器。
 *
 * <p>为什么需要它：注入产物与模组字节码里写的都是 intermediary 名（{@code net/minecraft/class_2378}），
 * 而 {@code D:/Minecraft/meta} 的原版 jar 里存的是混淆名（{@code hr}）。直接 {@code defineClass} 会让
 * 每一个跨类引用在链接期 {@code NoClassDefFoundError}。Fabric 的 Knot 在启动期做的正是这件事，
 * 我们自己做，因为运行时主导权必须在我们手里。
 *
 * <p>成员名必须<b>沿继承链</b>解析：tiny 表把方法登记在**声明它的类**下面，子类 override 与调用点写的是
 * 子类名。只查 {@code (owner, name, desc)} 会漏掉继承来的成员，结果就是接口改了名、实现侧没改——
 * 那正是 {@code AbstractMethodError} 的来源。因此本类把整个 jar 的超类/接口链读进来，
 * 从调用点往上走到第一个有登记的类型为止；走不到时**原样返回**（合成方法、lambda 体本来就不被映射），
 * 不做名字猜测。
 *
 * <p>范围：只翻译名字，不做任何语义判断。{@link #rewrite} 用这些名字改写字节码。
 */
public final class IntermediaryNames {

    private final HostNameMappings mappings;
    /** 混淆内部名 → 混淆超类内部名（无超类时缺键）。 */
    private final Map<String, String> superOf;
    /** 混淆内部名 → 混淆接口内部名（按 jar 内顺序）。 */
    private final Map<String, List<String>> interfacesOf;

    private IntermediaryNames(
            HostNameMappings mappings, Map<String, String> superOf, Map<String, List<String>> interfacesOf) {
        this.mappings = mappings;
        this.superOf = Map.copyOf(superOf);
        Map<String, List<String>> copy = new HashMap<>();
        interfacesOf.forEach((owner, parents) -> copy.put(owner, List.copyOf(parents)));
        this.interfacesOf = Map.copyOf(copy);
    }

    /**
     * 读一份 Tiny v2（命名空间 {@code official} → {@code intermediary}）与原版 jar 的类结构。
     *
     * @param tiny       Fabric 的 {@code mappings.tiny}
     * @param vanillaJar 原版客户端 jar（混淆名）；只读结构与类名，不读方法体
     */
    public static IntermediaryNames load(Path tiny, Path vanillaJar) throws IOException {
        // 缺输入不是「空表」，是「我们没拿到映射表」：裸 NPE 与「加载器崩了」在外部判据里分不开。
        // 接缝（HostLauncher.launch）会先按 MAPPINGS_ABSENT 拒绝；这里是直调时的守卫。
        if (tiny == null) {
            throw new IllegalArgumentException(
                    "映射表路径为空：没有 mappings 就无法把 intermediary 名解析成官方名（接缝按 MAPPINGS_ABSENT 拒绝）");
        }
        if (vanillaJar == null) {
            throw new IllegalArgumentException("原版 jar 路径为空：没有类结构可读，映射无从核对");
        }
        HostNameMappings mappings = HostNameMappings.fromTinyV2("intermediary", tiny);
        Map<String, String> superOf = new HashMap<>();
        Map<String, List<String>> interfacesOf = new HashMap<>();
        try (ZipFile zip = new ZipFile(vanillaJar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || name.startsWith("META-INF/")) {
                    continue;
                }
                ClassReader reader = new ClassReader(zip.getInputStream(entry));
                String owner = reader.getClassName();
                if (reader.getSuperName() != null) {
                    superOf.put(owner, reader.getSuperName());
                }
                String[] interfaces = reader.getInterfaces();
                if (interfaces.length > 0) {
                    interfacesOf.put(owner, List.of(interfaces));
                }
            }
        }
        return new IntermediaryNames(mappings, superOf, interfacesOf);
    }

    /** 这套对照覆盖多少个类（报告用，不进可比输出）。 */
    public int classCount() {
        return mappings.classCount();
    }

    /** 混淆内部名 → intermediary 内部名；表里没有就原样返回（未混淆的类两边同名）。 */
    public String mapClass(String officialInternalName) {
        return mappings.classNameOrSame(officialInternalName);
    }

    /** intermediary 内部名 → 混淆内部名；表里没有就返回 {@code null}（这个类不是游戏类）。 */
    public String officialName(String intermediaryInternalName) {
        return mappings.sourceClassName(intermediaryInternalName).orElse(null);
    }

    /** 混淆描述符 → intermediary 描述符。 */
        public String mapDesc(String officialDescriptor) {
        if (officialDescriptor.startsWith("(")) {
            Type method = Type.getMethodType(officialDescriptor);
            StringBuilder text = new StringBuilder("(");
            for (Type argument : method.getArgumentTypes()) {
                text.append(mapType(argument));
            }
            return text.append(')').append(mapType(method.getReturnType())).toString();
        }
        return mapType(Type.getType(officialDescriptor));
    }

    private String mapType(Type type) {
        return switch (type.getSort()) {
            case Type.OBJECT -> "L" + mapClass(type.getInternalName()) + ";";
            // 维度必须照抄：{@code Type.getElementType()} 给的是**去掉全部维度**的根元素类型
            // （`[[I` 的元素类型是 `I`，不是 `[I`），少补一层就把 `int[][]` 改写成 `int[]`——
            // 帧里声明 `[[I`、指令却按一层数组取元素，JVM 报的就是 class_2244#method_30836 @31 aaload。
            case Type.ARRAY -> "[".repeat(type.getDimensions()) + mapType(type.getElementType());
            default -> type.getDescriptor();
        };
    }

    /**
     * 混淆方法名 → intermediary 方法名，沿继承链找登记点。
     *
     * @param ownerInternal 调用点/声明处（混淆名）
     * @param descriptor    混淆描述符（与 tiny 表的登记口径一致）
     */
    public String mapMethod(String ownerInternal, String name, String descriptor) {
        for (String candidate : hierarchy(ownerInternal)) {
            var mapped = mappings.mappedMember(candidate, name, descriptor, HostNameMappings.MemberKind.METHOD);
            if (mapped.isPresent()) {
                return mapped.get();
            }
        }
        return name;
    }

    /** 混淆字段名 → intermediary 字段名，沿继承链找登记点。 */
    public String mapField(String ownerInternal, String name, String descriptor) {
        for (String candidate : hierarchy(ownerInternal)) {
            var mapped = mappings.mappedMember(candidate, name, descriptor, HostNameMappings.MemberKind.FIELD);
            if (mapped.isPresent()) {
                return mapped.get();
            }
        }
        return name;
    }

    /** 从某个类型开始的自上而下查找序：自己 → 超类链 → 各层接口；顺序固定，不依赖遍历(random)。 */
    private List<String> hierarchy(String ownerInternal) {
        Set<String> ordered = new LinkedHashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.add(ownerInternal);
        while (!pending.isEmpty()) {
            String current = pending.removeFirst();
            if (!ordered.add(current)) {
                continue;
            }
            List<String> parents = new ArrayList<>();
            String superName = superOf.get(current);
            if (superName != null) {
                parents.add(superName);
            }
            parents.addAll(interfacesOf.getOrDefault(current, List.of()));
            pending.addAll(parents);
        }
        return List.copyOf(ordered);
    }
}
