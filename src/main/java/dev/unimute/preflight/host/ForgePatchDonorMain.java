package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/**
 * 离线派生「补丁 donor」制品：把 Forge 补丁客户端 jar 里我们需要的几个成员，机械重映射成 intermediary 命名，装进一个我们自己的 jar。
 *
 * <p>为什么要有这份产物：几个注入了真实语义的成员（{@code Brain#copyFromBuilder} 要灌五个私有字段、
 * {@code IForgeBlock#getExpDrop} 要转发 {@code getBlock()}）**手写方法体一定偏**，而运行期又不许读 Forge jar
 * （上游不进运行期）。折中只能是构建期派生一次、产物是我们自己的、按内容寻址。
 *
 * <p>输入 jar 的形态（实测，不是约定）：类名是 **mojmap**（{@code net/minecraft/world/entity/ai/Brain}），
 * 原版成员是 **SRG**（{@code m_21923_}），**Forge 新增成员保持 mojmap 名**（{@code copyFromBuilder}、
 * {@code getPlayerDataFolder}）。所以三套查表各管一段：
 * <ul>
 *   <li>类名与描述符 → {@code mojmap → intermediary}；</li>
 *   <li>{@code m_/f_} 形态的成员名 → {@code srg → intermediary}；</li>
 *   <li>其余成员名 → identity（上游就是这个名字，我们没有别的名字可给）。</li>
 * </ul>
 * 三档的结果都计数并写进 provenance：identity 是成功的一档，不许与「查不到」折在一起。
 *
 * <p>产物里每个类**只留被点名的成员**：donor 的用途是「把这些成员追加到运行期同名类上」，
 * 多带的成员会与宿主自己的实现撞车（重复成员不是 {@code ClassFormatError} 就是 {@code NoSuchMethodError}，
 * 而且症状都出现在别人身上）。
 */
public final class ForgePatchDonorMain {

    /** provenance 的入口名：消费方与产出方共用这一个常量，不各写一份。 */
    public static final String PROVENANCE_ENTRY = "META-INF/unimute-patch-donors.properties";

    /** 四项必需 provenance：缺一项就无法分辨「上游没有这个成员」与「我们没生成」。 */
    public static final List<String> PROVENANCE_KEYS =
            List.of("source.forge.jar.sha256", "source.srg-intermediary.sha256", "generator.class.sha256", "format");

    public static final String FORMAT = "unimute-patch-donors/1";

    /** 需要的五个 donor 条目（一源可出两标签），按 **mojmap 类名 + 源侧成员名** 点名（输入 jar 里的写法，不是 intermediary）。 */
    private static final String SIX_ARG_GET_EXP_DROP = "("
            + "Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/util/RandomSource;"
            + "Lnet/minecraft/core/BlockPos;II)I";

    private static final String FIVE_ARG_GET_EXP_DROP = "("
            + "Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/util/RandomSource;"
            + "Lnet/minecraft/core/BlockPos;II)I";

    private static final List<Target> TARGETS = List.of(
            new Target("net/minecraft/world/entity/ai/Brain", "copyFromBuilder",
                    "(Lnet/minecraftforge/common/util/BrainBuilder;)V",
                    "(Lnet/minecraftforge/common/util/BrainBuilder;)V",
                    "net/minecraft/world/entity/ai/Brain", null, false, "BrainPatchDonor"),
            new Target("net/minecraft/world/level/storage/PlayerDataStorage", "getPlayerDataFolder",
                    "()Ljava/io/File;", "()Ljava/io/File;",
                    "net/minecraft/world/level/storage/PlayerDataStorage", null, false, "PlayerDataStoragePatchDonor"),
            new Target("net/minecraftforge/common/extensions/IForgeItem", "getEntityLifespan",
                    "(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;)I",
                    "(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;)I",
                    "net/minecraft/world/item/Item", null, false, "ItemPatchDonor"),
            new Target("net/minecraftforge/common/extensions/IForgeBlock", "getExpDrop",
                    SIX_ARG_GET_EXP_DROP, SIX_ARG_GET_EXP_DROP,
                    "net/minecraft/world/level/block/Block", null, false, "BlockPatchDonor"),
            new Target("net/minecraftforge/common/extensions/IForgeBlockState", "getExpDrop",
                    FIVE_ARG_GET_EXP_DROP, FIVE_ARG_GET_EXP_DROP,
                    "net/minecraft/world/level/block/state/BlockBehaviour$BlockStateBase",
                    "net/minecraft/world/level/block/state/BlockState", true, "BlockStateBasePatchDonor"));

    /** donor 条目名 = 前缀 + 标签 + ".class"；标签与 ForgeVanillaPatchTable 的 donorClass 逐字一致。 */
    static final String DONOR_PREFIX = "dev/unimute/patch/donor/";

    /** 名字的唯一来源：标签 / 条目名 / 源类三列，取不到的源写一行 MISSING。 */
    static final String MAP_ENTRY = "META-INF/unimute-patch-donors.map";

    /**
     * 按「源类 + 成员名 + 完整描述符」点名：同名重载是常态，按名字或参数个数取会静默取错那一条
     * （BlockStateBase 要 5 参版、Block 要 6 参版，两条同名同源不同形）。
     *
     * <p>{@code sourceDescriptor} 是接口那条真实存在的成员；{@code targetDescriptor} 是表要落在宿主类上的形状。
     * 两者不同时只允许一种合成规则：{@code targetDescriptor} = 接口条去掉首参，且首参类型是宿主类或它的 state 类型
     * （Forge 在运行时对 vanilla 做的就是这件事，我们把它显式化并留痕）。不满足就抛，不做「差不多就合」。
     */
    record Target(
            String sourceClass,
            String sourceMember,
            String sourceDescriptor,
            String targetDescriptor,
            String hostClass,
            String hostState,
            boolean delegate,
            String donorLabel) {

        String donorClass() {
            return DONOR_PREFIX + donorLabel;
        }

        boolean synthesized() {
            return delegate || !sourceDescriptor.equals(targetDescriptor);
        }
    }

    private ForgePatchDonorMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("REFUSED/USAGE: 参数不足（至少 <mojmap-intermediary.tiny> <srg-intermediary.tiny>"
                    + " <out目录|out.jar>） —— 用法: ForgePatchDonorMain <mojmap-intermediary.tiny>"
                    + " <srg-intermediary.tiny> "
                    + "<out目录|out.jar> --source <forge jar>… [--alias <固定名文件>]");
            System.err.println("  --source 可重复：补丁客户端 jar 提供 MC 类的补丁成员，"
                    + "universal jar 提供 net/minecraftforge/** 的 default 方法");
            System.exit(2);
            return;
        }
        Path mojmapToIntermediary = Path.of(args[0]);
        Path srgToIntermediary = Path.of(args[1]);
        Path output = Path.of(args[2]);
        List<Path> sources = new ArrayList<>();
        Path alias = null;
        for (int index = 3; index + 1 < args.length; index += 2) {
            switch (args[index]) {
                case "--source" -> sources.add(Path.of(args[index + 1]));
                case "--alias" -> alias = Path.of(args[index + 1]);
                default -> throw new IllegalArgumentException("不认识的参数: " + args[index]);
            }
        }
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("至少要给一个 --source：donor 不是凭空造的");
        }
        HostNameMappings classes = HostNameMappings.fromTinyV2("intermediary", mojmapToIntermediary);
        HostNameMappings members = HostNameMappings.fromTinyV2("intermediary", srgToIntermediary);
        Projection projection = project(sources, srgToIntermediary, classes, members);
        Path jar = Files.isDirectory(output)
                ? writeAddressed(projection, output)
                : write(projection, output);
        String sha = sha256(jar);
        System.out.println("jar=" + jar);
        System.out.println("sha256=" + sha);
        System.out.println("classes=" + projection.classes().size());
        for (Map.Entry<String, List<String>> kept : projection.members().entrySet()) {
            System.out.println("members." + kept.getKey() + "=" + String.join(",", kept.getValue()));
        }
        System.out.println("member.descriptors.mapped=" + projection.mappedNames());
        System.out.println("member.descriptors.identity=" + projection.identityNames());
        if (alias != null) {
            Files.copy(jar, alias, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if (!sha256(alias).equals(sha)) {
                throw new IllegalStateException("固定名的字节与按内容寻址的产物不一致: " + alias);
            }
            System.out.println("alias=" + alias);
        }
    }

    /**
     * 成员名的三档，互斥且相加等于成员总数：换过名（{@link #MAPPED}）、本来就是这个名（{@link #IDENTITY}）、
     * 该换却没换（{@link #UNMAPPED_SRG}）。
     *
     * <p>按「结果以不像 SRG」去数会把两件相反的事记成一个数：映射成功的名字以 {@code method_}/
     * {@code field_} 开头，根本没映射的 SRG 名以 {@code m_}/{@code f_} 开头——上一版拿后者当「映射过」，
     * 于是 {@code mapped=0} 既可能是「四个名字都不需要映射」，也可能是「一个都没映射上」。
     * 现在第三档直接抛：带着 SRG 名的 donor 在我们宿主里不存在那个成员，生成出来也只会是运行期找不到。
     */
    enum MemberTier {
        MAPPED,
        IDENTITY,
        UNMAPPED_SRG;

        static MemberTier tierOf(String sourceName, String projectedName) {
            if (!sourceName.equals(projectedName)) {
                return MAPPED;
            }
            return DonorRemapper.isSrgName(sourceName) ? UNMAPPED_SRG : IDENTITY;
        }
    }

    /** 一个类的产物字节 + 它保留下来的成员名（intermediary 写法），供入口打印可核对的清单。 */
    private record Kept(String internalName, byte[] bytes, List<String> members) {}

    private record Projection(
            Map<String, Kept> classes,
            Map<String, String> missing,
            String sha256,
            int mappedNames,
            int identityNames,
            int synthesized,
            int receiverCastSynthesized,
            Map<String, String> synthesizedNotes,
            String sourceJarSha256,
            String srgTableSha256) {
        Map<String, List<String>> members() {
            Map<String, List<String>> out = new LinkedHashMap<>();
            classes.forEach((name, kept) -> out.put(name, kept.members()));
            return out;
        }
    }

    private static Projection project(
            List<Path> sources, Path srgToIntermediary, HostNameMappings classes, HostNameMappings members)
            throws IOException {
        Map<String, Kept> kept = new LinkedHashMap<>();
        Map<String, String> missing = new LinkedHashMap<>();
        Map<String, String> synthesizedNotes = new LinkedHashMap<>();
        int mapped = 0;
        int synthesized = 0;
        int receiverCastSynthesized = 0;
        int identity = 0;
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (Path source : sources) {
            readEntries(source).forEach(entries::putIfAbsent);
        }
        DonorRemapper remapper = new DonorRemapper(classes, members);
        for (Target target : TARGETS) {
            byte[] source = entries.get(target.sourceClass() + ".class");
            if (source == null) {
                missing.put(target.donorClass(), "source-absent");
                continue;
            }
            String donorClass = target.donorClass();
            List<String> names = new ArrayList<>();
            ClassWriter writer = new ClassWriter(0);
            ClassReader reader = new ClassReader(source);
            boolean[] sawTarget = {false};
            int[] descMapped = {0};
            int[] descIdentity = {0};
            reader.accept(
                    new ClassRemapper(writer, remapper) {
                        @Override
                        public void visit(
                                int version,
                                int access,
                                String name,
                                String signature,
                                String superName,
                                String[] interfaces) {
                            // donor 是「载体」不是接口：照抄源接口的访问标志会产出
                            // ClassFormatError: Illegal class modifiers（0x201 = PUBLIC|INTERFACE 而缺 ABSTRACT）。
                            int carrier = (access | org.objectweb.asm.Opcodes.ACC_SUPER)
                                    & ~(org.objectweb.asm.Opcodes.ACC_INTERFACE
                                            | org.objectweb.asm.Opcodes.ACC_ABSTRACT
                                            | org.objectweb.asm.Opcodes.ACC_ANNOTATION
                                            | org.objectweb.asm.Opcodes.ACC_ENUM);
                            super.visit(version, carrier, donorClass, signature, superName, interfaces);
                        }

                        @Override
                        public org.objectweb.asm.MethodVisitor visitMethod(
                                int access, String name, String descriptor, String signature, String[] exceptions) {
                            if (!target.sourceMember().equals(name)
                                    || !target.sourceDescriptor().equals(descriptor)) {
                                return null;
                            }
                            sawTarget[0] = true;
                            String projected = remapper.mapMethodDesc(descriptor);
                            if (projected.equals(descriptor)) {
                                descIdentity[0]++;
                            } else {
                                descMapped[0]++;
                            }
                            names.add(remapper.mapMethodName(reader.getClassName(), name, projected) + projected);
                            if (target.delegate()) {
                                // 接口里那条是没有 Code 的抽象方法，照抄进普通类就是
                                // ClassFormatError: Absent Code attribute；这一档只留合成出来的那条。
                                return null;
                            }
                            return super.visitMethod(access, name, descriptor, signature, exceptions);
                        }

                        @Override
                        public org.objectweb.asm.FieldVisitor visitField(
                                int access, String name, String descriptor, String signature, Object value) {
                            // donor 只承载方法：字段随宿主自己的类走，重复字段是崩溃而不是覆盖。
                            return null;
                        }
                    },
                    ClassReader.EXPAND_FRAMES);
            if (!sawTarget[0]) {
                throw new IllegalStateException("输入 jar 的 " + target.sourceClass() + " 里没有成员 "
                        + target.sourceMember() + target.sourceDescriptor()
                        + "（只有描述符逐字相同的那一条才算，同名重载不算），donor 不能凭空造一个");
            }
            mapped += descMapped[0];
            identity += descIdentity[0];
            for (String name : names) {
                if (MemberTier.tierOf(target.sourceMember(), name.substring(0, name.indexOf('(')))
                        == MemberTier.UNMAPPED_SRG) {
                    throw new IllegalStateException("成员名仍是 SRG 形态，donor 在宿主里查不到这个成员："
                            + target.sourceClass() + "#" + target.sourceMember() + " → " + name);
                }
            }
            byte[] donorBytes = writer.toByteArray();
            if (target.synthesized()) {
                donorBytes = synthesizeDelegation(donorBytes, target, remapper, entries);
                names.clear();
                names.add(target.sourceMember() + remapper.mapMethodDesc(target.targetDescriptor()));
                synthesized++;
                if (target.delegate()) {
                    receiverCastSynthesized++;
                }
                synthesizedNotes.put(
                        donorClass,
                        "delegation source=" + target.sourceClass() + "#" + target.sourceMember()
                                + target.sourceDescriptor() + " rule="
                                + (target.delegate() ? RECEIVER_CAST_RULE : SYNTHESIS_RULE));
            }
            kept.put(donorClass, new Kept(donorClass, donorBytes, List.copyOf(names)));
        }
        if (!remapper.unmappedMojmapTypes().isEmpty()) {
            throw new IllegalStateException("donor 描述符里有 mojmap 类型在映射表里查不到，绝不静默放过："
                    + String.join(", ", remapper.unmappedMojmapTypes()));
        }
        return new Projection(
                kept,
                missing,
                digest(kept),
                mapped,
                identity,
                synthesized,
                receiverCastSynthesized,
                synthesizedNotes,
                sha256(sources.get(0)),
                sha256(srgToIntermediary));
    }

    /** 产物 sha：对「条目名 + 字节」按固定顺序求哈希，保证同一输入逐字节相同。 */
    private static String digest(Map<String, Kept> classes) {
        MessageDigest sha = sha256();
        classes.values().stream().sorted((a, b) -> a.internalName().compareTo(b.internalName())).forEach(entry -> {
            sha.update(entry.internalName().getBytes(StandardCharsets.UTF_8));
            sha.update((byte) 0);
            sha.update(entry.bytes());
            sha.update((byte) 0);
        });
        return HexFormat.of().formatHex(sha.digest());
    }

    private static Path write(Projection projection, Path out) throws IOException {
        Path parent = out.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(out))) {
            for (Kept kept : projection.classes().values()) {
                jar.putNextEntry(new JarEntry(kept.internalName() + ".class"));
                jar.write(kept.bytes());
                jar.closeEntry();
            }
            jar.putNextEntry(new JarEntry(MAP_ENTRY));
            jar.write(mapText(projection).getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            jar.putNextEntry(new ZipEntry(PROVENANCE_ENTRY));
            jar.write(provenanceText(projection).getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return out;
    }

    /** 按内容寻址：先写临时文件，算出**这个 jar 文件本身**的 sha，再改名。 */
    private static Path writeAddressed(Projection projection, Path directory) throws IOException {
        Path temporary = Files.createTempFile(directory, "forge-patch-donors-", ".tmp.jar");
        try {
            write(projection, temporary);
            String sha = sha256(temporary);
            Path addressed = directory.resolve("forge-patch-donors-1.20.1-" + sha.substring(0, 8) + ".jar");
            Files.move(temporary, addressed, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return addressed;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }


    /** 合成规则的唯一编号：只允许「目标 = 接口条去掉首参，首参是宿主类或它的 state 类型」。 */
    static final String SYNTHESIS_RULE = "delegation-drop-self";

    /** 源与目标同形、只是接收者需要强转到 state 类型时的那一档。 */
    static final String RECEIVER_CAST_RULE = "delegation-receiver-cast";

    /**
     * 把「接口那条成员」显式化成宿主类上要的那条重载：this.<接口>.<name>(this, 其余参数…)。
     * 只做直委托，不返回默认值、不填空实现——合成出来的东西必须能被执行，不能是占位。
     */
    private static byte[] synthesizeDelegation(
            byte[] base, Target target, DonorRemapper remapper, Map<String, byte[]> entries) {
        String owner = remapper.map(target.sourceClass());
        String interfaceDescriptor = remapper.mapMethodDesc(target.sourceDescriptor());
        String targetDescriptor = remapper.mapMethodDesc(target.targetDescriptor());
        if (target.delegate()) {
            requireReceiverCast(target, entries);
        } else {
            requireDropSelfRule(target);
        }
        ClassReader reader = new ClassReader(base);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(writer, 0);
        org.objectweb.asm.MethodVisitor method = writer.visitMethod(
                org.objectweb.asm.Opcodes.ACC_PUBLIC,
                target.sourceMember(),
                targetDescriptor,
                null,
                null);
        method.visitCode();
        method.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 0);
        if (target.delegate()) {
            method.visitTypeInsn(org.objectweb.asm.Opcodes.CHECKCAST, remapper.map(target.hostState()));
        } else {
            method.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 0);
        }
        int slot = 1;
        for (String type : parameterTypes(targetDescriptor)) {
            method.visitVarInsn(
                    type.startsWith("L") ? org.objectweb.asm.Opcodes.ALOAD : org.objectweb.asm.Opcodes.ILOAD, slot);
            slot++;
        }
        method.visitMethodInsn(
                org.objectweb.asm.Opcodes.INVOKEINTERFACE,
                owner,
                target.sourceMember(),
                interfaceDescriptor,
                true);
        method.visitInsn(org.objectweb.asm.Opcodes.IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * 接收者强转那一档的证明：state 是宿主的子类、且 state 实现了要调的那个接口。差一条就抛。
     *
     * <p>为什么不能只看第一条：`BlockState` 实现的是 `IForgeBlockState` 而不是 `IForgeBlock`，
     * 只看父子关系会让 `INVOKEINTERFACE IForgeBlock` 在装载期被 Verifier 挡下（真实事故）。
     */
    static void requireReceiverCast(Target target, Map<String, byte[]> entries) {
        if (target.hostState() == null) {
            throw new IllegalStateException("SHAPE_MISMATCH: 接收者强转需要宿主 state 类型，"
                    + target.hostClass() + " 那一行没写");
        }
        java.util.Set<String> supertypes = supertypes(entries, target.hostState());
        if (!supertypes.contains(target.hostClass())) {
            throw new IllegalStateException("SHAPE_MISMATCH: " + target.hostState() + " 的父类链里没有 "
                    + target.hostClass() + "，不能把 this 强转成它");
        }
        if (!supertypes.contains(target.sourceClass())) {
            throw new IllegalStateException("SHAPE_MISMATCH: " + target.hostState() + " 没有实现 "
                    + target.sourceClass() + "，强转过去也派发不到这条 default 方法");
        }
    }

    /** 沿 superName 与 interfaces 走一遍（表里的名字都是 mojmap，输入 jar 也是 mojmap）。 */
    private static java.util.Set<String> supertypes(Map<String, byte[]> entries, String internalName) {
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        java.util.ArrayDeque<String> pending = new java.util.ArrayDeque<>();
        pending.add(internalName);
        while (!pending.isEmpty()) {
            String current = pending.removeFirst();
            if (seen.add(current)) {
                org.objectweb.asm.ClassReader facts = new org.objectweb.asm.ClassReader(bytesRequired(entries, current));
                enqueue(pending, facts.getSuperName());
                for (String implemented : facts.getInterfaces()) {
                    enqueue(pending, implemented);
                }
            }
        }
        seen.remove("java/lang/Object");
        return seen;
    }

    /** `java/lang/Object` 是父类链的终点，不是我们要证明的对象；空名不入队。 */
    private static void enqueue(java.util.ArrayDeque<String> pending, String internalName) {
        if (internalName != null && !"java/lang/Object".equals(internalName)) {
            pending.add(internalName);
        }
    }

    /** 拿不到字节就是「证不了」，直接抛：父子关系宁可不合，也不许猜。 */
    private static byte[] bytesRequired(Map<String, byte[]> entries, String internalName) {
        byte[] bytes = entries.get(internalName + ".class");
        if (bytes == null) {
            throw new IllegalStateException("SHAPE_MISMATCH: 输入 jar 里没有 " + internalName
                    + " 的字节，无法证明父子关系与接口实现，拒绝合成");
        }
        return bytes;
    }

    /** 规则很窄，不满足就抛：接口条去掉首参必须逐字等于目标条，首参必须是宿主类或它的 state 类型。 */
    static void requireDropSelfRule(Target target) {
        List<String> interfaceParameters = parameterTypes(target.sourceDescriptor());
        List<String> targetParameters = parameterTypes(target.targetDescriptor());
        if (interfaceParameters.isEmpty()
                || !interfaceParameters.subList(1, interfaceParameters.size()).equals(targetParameters)) {
            throw new IllegalStateException(
                    "SHAPE_MISMATCH: 目标描述符与接口描述符不是「只差首参」的关系，拒绝合成 " + target.sourceClass()
                            + "#" + target.sourceMember() + " " + target.sourceDescriptor() + " → "
                            + target.targetDescriptor());
        }
        String firstInternal = interfaceParameters.get(0);
        firstInternal = firstInternal.substring(1, firstInternal.length() - 1);
        boolean isHost = firstInternal.equals(target.hostClass());
        boolean isState = target.hostState() != null && firstInternal.equals(target.hostState());
        if (!isHost && !isState) {
            throw new IllegalStateException(
                    "SHAPE_MISMATCH: 接口成员的首参是 " + interfaceParameters.get(0) + "，既不是宿主类 "
                            + target.hostClass() + " 也不是它的 state 类型 " + target.hostState() + "，拒绝合成");
        }
    }

    private static List<String> parameterTypes(String descriptor) {
        List<String> types = new ArrayList<>();
        int index = 1;
        while (index < descriptor.length() && descriptor.charAt(index) != ')') {
            char symbol = descriptor.charAt(index);
            if (symbol == 'L') {
                int end = descriptor.indexOf(';', index);
                types.add(descriptor.substring(index, end + 1));
                index = end + 1;
            } else {
                types.add(String.valueOf(symbol));
                index++;
            }
        }
        return types;
    }

    /** 清单正文：每行三列，缺源也必须有一行，否则消费方分不清「没这一行」和「生成时没取到」。 */
    static String mapText(Projection projection) {
        StringBuilder text = new StringBuilder();
        for (Target target : TARGETS) {
            String donor = target.donorClass();
            text.append(donor).append('\t');
            if (projection.classes().containsKey(donor)) {
                text.append(donor).append(".class\t").append(target.sourceClass()).append('\n');
            } else {
                text.append("MISSING\t").append(target.sourceClass()).append(" reason=")
                        .append(projection.missing().getOrDefault(donor, "source-absent")).append('\n');
            }
        }
        return text.toString();
    }

    private static String provenanceText(Projection projection) {
        StringBuilder text = new StringBuilder();
        text.append("format=").append(FORMAT).append('\n');
        text.append("source.forge.jar.sha256=").append(projection.sourceJarSha256()).append('\n');
        text.append("source.srg-intermediary.sha256=").append(projection.srgTableSha256()).append('\n');
        text.append("generator=").append(ForgePatchDonorMain.class.getName()).append('\n');
        text.append("rows=").append(TARGETS.size()).append('\n');
        text.append("complete=").append(projection.classes().size()).append('\n');
        text.append("missing=").append(projection.missing().size()).append('\n');
        text.append("generator.class.sha256=").append(generatorFingerprint()).append('\n');
        text.append("classes=").append(projection.classes().size()).append('\n');
        text.append("member.descriptors.mapped=").append(projection.mappedNames()).append('\n');
        text.append("member.descriptors.identity=").append(projection.identityNames()).append('\n');
        text.append("synthesized=").append(projection.synthesized()).append('\n');
        text.append("synthesized.cast=").append(projection.receiverCastSynthesized()).append('\n');
        projection.synthesizedNotes()
                .forEach((donor, note) -> text.append("synthesized.")
                        .append(donor)
                        .append('=')
                        .append(note)
                        .append('\n'));
        return text.toString();
    }

    /** 生成器自身指纹：只取语义面（丢调试属性），与索引产物同一口径。 */
    public static String generatorFingerprint() {
        try (java.io.InputStream raw =
                ForgePatchDonorMain.class.getResourceAsStream("ForgePatchDonorMain.class")) {
            if (raw == null) {
                throw new IllegalStateException("读不到生成器自己的 class 字节，产物无法自证由哪一版产出");
            }
            byte[] normalized = normalize(raw.readAllBytes());
            return HexFormat.of().formatHex(sha256().digest(normalized));
        } catch (IOException unreadable) {
            throw new IllegalStateException("读生成器 class 字节失败", unreadable);
        }
    }

    /** 去掉 SourceFile 与行号表之后重新写一遍 class：编译参数变了，指纹不变。 */
    private static byte[] normalize(byte[] original) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9, writer) {
            @Override
            public void visitSource(String source, String debug) {
                // 调试面不进指纹。
            }

            @Override
            public org.objectweb.asm.MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                org.objectweb.asm.MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
                return new org.objectweb.asm.MethodVisitor(org.objectweb.asm.Opcodes.ASM9, delegate) {
                    @Override
                    public void visitLineNumber(int line, org.objectweb.asm.Label start) {
                        // 行号不进指纹。
                    }
                };
            }
        }, 0);
        return writer.toByteArray();
    }

    private static Map<String, byte[]> readEntries(Path jar) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        int skipped = 0;
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(jar))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (!entry.getName().endsWith(".class")) {
                    skipped++;
                    continue;
                }
                entries.put(entry.getName(), in.readAllBytes());
            }
        }
        System.out.println("source " + jar.getFileName() + ": entries.class=" + entries.size()
                + " entries.skipped=" + skipped + " reasons:not-a-class");
        return entries;
    }

    /** 三套查表各管一段：类名/描述符走 mojmap→intermediary，{@code m_/f_} 成员名走 srg→intermediary。 */
    static final class DonorRemapper extends Remapper {
        private final HostNameMappings classes;
        private final HostNameMappings members;

        DonorRemapper(HostNameMappings classes, HostNameMappings members) {
            this.classes = classes;
            this.members = members;
        }

        /** 查不到的 mojmap 类型：不能静默留在描述符里，否则产物只在运行期才炸。 */
        private final java.util.Set<String> unmappedMojmapTypes = new java.util.LinkedHashSet<>();

        java.util.Set<String> unmappedMojmapTypes() {
            return unmappedMojmapTypes;
        }

        @Override
        public String map(String internalName) {
            String mapped = classes.classNameOrSame(internalName);
            if (mapped.equals(internalName)
                    && internalName.startsWith("net/minecraft/")
                    && !internalName.startsWith("net/minecraftforge/")
                    && !internalName.contains("/class_")) {
                unmappedMojmapTypes.add(internalName);
            }
            return mapped;
        }

        @Override
        public String mapMethodName(String owner, String name, String descriptor) {
            if (!isSrgName(name)) {
                return name;
            }
            String mapped = members.methodName(owner, name, descriptor);
            return mapped.isEmpty() ? name : mapped;
        }

        @Override
        public String mapFieldName(String owner, String name, String descriptor) {
            if (!isSrgName(name)) {
                return name;
            }
            String mapped = members.fieldName(owner, name, descriptor);
            return mapped.isEmpty() ? name : mapped;
        }

        @Override
        public String mapRecordComponentName(String owner, String name, String descriptor) {
            return name;
        }

        static boolean isSrgName(String name) {
            if (name.length() < 4 || name.charAt(1) != '_' || !name.endsWith("_")) {
                return false;
            }
            return (name.charAt(0) == 'm' || name.charAt(0) == 'f') && name.substring(2, name.length() - 1).chars()
                    .allMatch(Character::isDigit);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unsupported) {
            throw new IllegalStateException("JVM 必须提供 SHA-256", unsupported);
        }
    }

    static String sha256(Path file) throws IOException {
        return HexFormat.of().formatHex(sha256().digest(Files.readAllBytes(file)));
    }

    /** 读一份 donor jar 的 provenance；缺项直接抛，不返回半份。 */
    public static Map<String, String> provenance(Path jar) throws IOException {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(PROVENANCE_ENTRY);
            if (entry == null) {
                throw new IllegalStateException("donor jar 里没有 " + PROVENANCE_ENTRY + "，无法自证来源: " + jar);
            }
            Map<String, String> properties = new LinkedHashMap<>();
            try (var reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int split = line.indexOf('=');
                    if (split > 0) {
                        properties.put(line.substring(0, split), line.substring(split + 1));
                    }
                }
            }
            for (String key : PROVENANCE_KEYS) {
                if (!properties.containsKey(key)) {
                    throw new IllegalStateException("donor provenance 缺 " + key + ": " + jar);
                }
            }
            return Map.copyOf(properties);
        }
    }

    /** 入口只用来给「这部分有没有被消费」留一个可调用点；产品侧读 provenance 走 {@link #provenance}。 */
    public static Optional<String> generatorOf(Path jar) throws IOException {
        return Optional.ofNullable(provenance(jar).get("generator.class.sha256"));
    }
}
