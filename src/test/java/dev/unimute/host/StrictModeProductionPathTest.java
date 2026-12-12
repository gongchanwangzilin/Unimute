package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LedgerCodes;
import dev.unimute.inject.InjectionEngine;
import dev.unimute.inject.TypeAssignability;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 玩家的 {@code --strict} 必须**原样**传到注入引擎，并且它只改结局、不改码；同时{@code defaultRequire=1}
 * 不许代替玩家打开严格模式。
 *
 * <p><b>为什么要这两件事一起验。</b>此前引擎里写着「严格模式不需要单独开关：调用方在 {@code --strict} 下传 1 即可」，
 * 于是「这份配置要求至少几处匹配」（模组的声明）与「不许有任何能力缺口」（玩家的选择）被同一个数承载。
 * 后果是模组写一句 {@code defaultRequire: 1} 就等于替玩家开了严格模式——玩家没点头、模组也没这个意思，
 * 而结局是整件被拒。两条判据拆开之后，本类分别钉住它们。
 *
 * <p><b>入口是产品那一个。</b>{@link InjectionWiring#apply} 正是 {@code LoaderMain} 在 {@code --execute} 时、
 * {@code HostLauncher.launch} 在真启动时调的那段装配代码；夹具是合成制品（{@code ModJarBuilder} 现场写出），
 * 只证明判据路径，不参与真实通过率。
 *
 * <p>缺口用上游 0.8.5 的 {@code @At.desc} 表达：形态合法、我们没实现这一维，是**能力缺口**——正是
 * {@code --strict} 要升级的那一档。用它而不是「零匹配」，是因为零匹配属于模组自己说可以没有的东西
 * （{@code require=0} 的缺席），两档的归属完全不同。
 */
class StrictModeProductionPathTest {

    private static final String HOST_INTERNAL = "net/minecraft/client/MinecraftClient";
    private static final String HOST_ENTRY = HOST_INTERNAL + ".class";
    private static final String MIXIN_INTERNAL = "com/example/mixin/StrictProbeMixin";
    private static final String MIXIN_CLASS = "com.example.mixin.StrictProbeMixin";
    private static final String MOD_FILE = "strict-probe.jar";

    @Test
    void strictOffKeepsTheGapAsAbsentAndStillCarriesTheOtherInjection(@TempDir Path directory) throws IOException {
        InjectionWiring.Applied applied = apply(directory, 0, false);

        assertEquals(1, applied.applied(),
                "宽松档里能落的那一处必须照常落（缺口不是失败，同一类的其余声明继续）: " + applied.ledgerLines());
        assertEquals(1, applied.absent(),
                "缺口在宽松档是 `absent`（模组没要、我们没做到，玩家少一处功能但知情）: " + applied.absentLines());
        assertEquals(0, applied.refused(), "宽松档不许把能力缺口记成拒绝: " + applied.ledgerLines());
        assertEquals(1, gapEntries(applied, InjectionEngine.Status.SKIPPED).size(),
                "缺口必须在台账上留一行 SKIPPED，带 AT_ELEMENT_UNSUPPORTED: " + applied.absentLines());
    }

    @Test
    void strictOnRefusesTheSameGapWithTheSameCode(@TempDir Path directory) throws IOException {
        InjectionWiring.Applied applied = apply(directory, 0, true);

        List<InjectionEngine.LedgerEntry> refused = gapEntries(applied, InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(),
                "严格档里同一条缺口必须变成拒绝（不是换一个码，也不是多出来一条）: " + applied.ledgerLines());
        assertEquals(LedgerCodes.AT_ELEMENT_UNSUPPORTED, refused.get(0).code(),
                "strict 只改结局不改码：按码聚合的报表在宽松/严格两档上看到的必须是同一批名字");
        assertEquals(0, applied.absent(), "严格档不许再把同一条事实记成缺席: " + applied.absentLines());
        assertEquals(0, applied.applied(),
                "这个混合类整类不承载（缺口升级为拒绝时，本类一条计划都不落——不是「落一半再拒」）: "
                        + applied.ledgerLines());
    }

    @Test
    void defaultRequireOneWithStrictOffDoesNotEscalate(@TempDir Path directory) throws IOException {
        InjectionWiring.Applied applied = apply(directory, 1, false);

        assertEquals(1, applied.applied(),
                "`defaultRequire: 1` 只管「至少匹配几处」，不许顺手把宽松档变成严格档: " + applied.ledgerLines());
        assertEquals(0, applied.refused(),
                "模组的计数要求不能替玩家做「不许有缺口」的决定: " + applied.ledgerLines());
        assertEquals(1, gapEntries(applied, InjectionEngine.Status.SKIPPED).size(),
                "缺口照旧是缺口（一行 SKIPPED）: " + applied.absentLines());
    }

    @Test
    void theStrictValueWePassIsTheOneThatGovernsTheEngine(@TempDir Path directory) throws IOException {
        InjectionWiring.Applied lenient = apply(directory, 0, false);
        InjectionWiring.Applied strict = apply(directory, 0, true);

        assertTrue(lenient.ledgerLines().stream().anyMatch(line -> line.contains("strict=false")),
                "装配自证行必须印出它实际递给引擎的那个布尔: " + lenient.ledgerLines());
        assertTrue(strict.ledgerLines().stream().anyMatch(line -> line.contains("strict=true")),
                "装配自证行必须印出它实际递给引擎的那个布尔: " + strict.ledgerLines());
        // 同一行里的那个值就是引擎拿到的值：同一个输入、只改这一个布尔，结局必须跟着变。
        assertEquals(1, gapEntries(lenient, InjectionEngine.Status.SKIPPED).size(),
                "strict=false 递进去，缺口留在 SKIPPED: " + lenient.absentLines());
        assertEquals(1, gapEntries(strict, InjectionEngine.Status.REFUSED).size(),
                "strict=true 递进去，同一条缺口变 REFUSED —— 印出来的值与真正生效的值必须是同一个: "
                        + strict.ledgerLines());
    }

    private static List<InjectionEngine.LedgerEntry> gapEntries(InjectionWiring.Applied applied,
            InjectionEngine.Status status) {
        return applied.ledger().stream()
                .filter(entry -> MIXIN_CLASS.equals(entry.mixinClass()))
                .filter(entry -> LedgerCodes.AT_ELEMENT_UNSUPPORTED.equals(entry.code()))
                .filter(entry -> entry.status() == status)
                .toList();
    }

    private static InjectionWiring.Applied apply(Path directory, int defaultRequire, boolean strict)
            throws IOException {
        Path host = hostJar(directory.resolve("host" + defaultRequire + strict));
        Path modJar = ModJarBuilder.write(directory.resolve("mods" + defaultRequire + strict), MOD_FILE,
                Map.of(MIXIN_INTERNAL + ".class", probeMixin()));
        InjectionWiring.Applied applied = InjectionWiring.apply(
                List.of(probeMod(defaultRequire)), Map.of(MOD_FILE, modJar), HostClassLoader.readClasses(host),
                TypeAssignability.NONE, strict);
        applied.ledger().stream()
                .filter(entry -> MIXIN_CLASS.equals(entry.mixinClass()))
                .forEach(entry -> System.out.println("STRICT-EVIDENCE " + entry.describe()
                        + " code=" + entry.code() + " status=" + entry.status()));
        return applied;
    }

    private static Path hostJar(Path directory) throws IOException {
        Files.createDirectories(directory);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes(HOST_INTERNAL));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    private static UmIr.Mod probeMod(int defaultRequire) {
        UmIr.MixinClass mixin = new UmIr.MixinClass(
                MIXIN_CLASS,
                MIXIN_INTERNAL + ".class",
                List.of(
                        new UmIr.InjectionTarget(
                                HOST_INTERNAL,
                                "tick()V",
                                UmIr.InjectionStrategy.INJECT,
                                new UmIr.Origin("FABRIC", "strict.mixins.json", "/mixins/0")),
                        new UmIr.InjectionTarget(
                                HOST_INTERNAL,
                                "tick()V",
                                UmIr.InjectionStrategy.INJECT,
                                new UmIr.Origin("FABRIC", "strict.mixins.json", "/mixins/1"))),
                new UmIr.Origin("FABRIC", "strict.mixins.json", "/mixins/0"));
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(MOD_FILE, "0".repeat(63) + "3", 1024L),
                new UmIr.Identity("strictprobe", "1.0.0", "strictprobe"),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        "strict.mixins.json",
                        "strict.mixins.json",
                        "com.example.mixin",
                        true,
                        defaultRequire,
                        List.of(),
                        List.of(mixin),
                        new UmIr.Origin("FABRIC", "strict.mixins.json", "/mixins/0"))),
                List.of(),
                List.of());
    }

    /**
     * 一个混合类两个处理器：{@code onReturn} 是普通 {@code @At("RETURN")}（会落地），{@code onDesc} 带
     * {@code @At.desc}（上游 0.8.5 元素，我们没实现——能力缺口，strict 升级的那一档）。
     */
    private static byte[] probeMixin() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                MIXIN_INTERNAL, null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST_INTERNAL));
        targets.visitEnd();
        mixin.visitEnd();
        handler(writer, "onReturn", false);
        handler(writer, "onDesc", true);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void handler(ClassWriter writer, String name, boolean withDesc) {
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, name, "()V", null, null);
        AnnotationVisitor inject = body.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        inject.visit("method", "tick()V");
        AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "RETURN");
        if (withDesc) {
            AnnotationVisitor desc = at.visitAnnotation("desc", "Lorg/spongepowered/asm/mixin/injection/Desc;");
            desc.visit("value", "L" + HOST_INTERNAL + ";tick()V");
            desc.visitEnd();
        }
        at.visitEnd();
        inject.visitEnd();
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 1);
        body.visitEnd();
    }
}
