package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 只读探针：三件目标制品（lithium / sodium / sodium-extra）在<b>转换层</b>的未承载声明逐条打出来，
 * 并把每一条与真实字节里的注解原文（{@code @Mixin(targets=…)}、{@code @Inject(method=…)}、
 * {@code @Accessor(value=…)}……）并排印在同一行。
 *
 * <h2>为什么是探针而不是判据</h2>
 *
 * <p>这一发回答的是「我们到底丢了哪几条声明」，不是「修好了没有」。判定落点之前必须先有注解原文
 * （见 AGENTS「判定落点前必须先有注解原文」）——没有原文时只能记「未验证」，不许给「落点应该是哪个成员」的裁定。
 * 所以本用例只断言两件按定义为真的事：三件制品都在台账指到的位置、转换要么成功要么带码拒绝（绝不崩）。
 * 明细一律原样打印，由读日志的人核。
 *
 * <p>路径与 {@link Corpus1201ProductionPathTest} 同一口径：台账默认 {@code ~/.capy/work/corpus1201/ledger.tsv}，
 * 可用 {@code -Dunimute.corpus.ledger=…} 覆盖；件按台账的 {@code filename} 取，不写死目录。
 */
class RefMapUnmappedProbeTest {

    /** 这一发要盯的三件：lithium 的 yarn 名 target 与 sodium 系的 @Shadow 成员名。 */
    private static final List<String> TARGETS = List.of(
            "lithium-fabric-mc1.20.1-0.11.4.jar",
            "sodium-fabric-0.5.13+mc1.20.1.jar",
            "sodium-extra-0.5.9+mc1.20.1.jar");

    private static final Path LEDGER = Path.of(
            System.getProperty(
                    "unimute.corpus.ledger",
                    System.getProperty("user.home") + "/.capy/work/corpus1201/ledger.tsv"));

    @Test
    void dumpUnmappedDeclarationsOfTheThreeRefmapArtifacts() throws IOException {
        assertTrue(Files.isRegularFile(LEDGER), "台账必须存在：实际缺 " + LEDGER);
        Map<String, Path> local = readLedger(LEDGER);
        for (String name : TARGETS) {
            Path artifact = local.get(name);
            assertTrue(artifact != null, () -> "台账里没有这件制品: " + name + "（台账 " + LEDGER + "）");
            assertTrue(Files.isRegularFile(artifact), () -> name + " 台账指到的件不在本地：" + artifact);
        }
        for (String name : TARGETS) {
            dumpOne(name, local.get(name));
        }
    }

    private static void dumpOne(String name, Path artifact) throws IOException {
        SourceJar jar;
        switch (SourceJar.read(artifact)) {
            case SourceJar.Outcome.Opened opened -> jar = opened.jar();
            case SourceJar.Outcome.Refused refused -> {
                System.out.println("probe artifact=" + name + " open=REFUSED " + refused);
                return;
            }
        }
        List<String> questions = new ArrayList<>();
        LoaderClaims.Selection selection = LoaderClaims.select(jar);
        if (selection instanceof LoaderClaims.Chosen chosen) {
            FabricConverter.Outcome outcome = new FabricConverter().convert(jar);
            if (outcome instanceof FabricConverter.Outcome.Converted converted) {
                System.out.println("probe artifact=" + name + " format=" + chosen.format() + " load=CONVERTED gaps="
                        + converted.gaps().size() + " observations=" + converted.observations().size());
                for (CapabilityGap gap : converted.gaps()) {
                    System.out.println("probe-unmapped artifact=" + name + " code=" + gap.code() + " declaration="
                            + gap.declaration() + " location=" + gap.location() + " reason="
                            + oneLine(gap.reason()));
                }
                for (UmIr.UnmappedDeclaration note : converted.observations()) {
                    System.out.println("probe-observation artifact=" + name + " declaration=" + note.declaration()
                            + " pointer=" + note.pointer() + " reason=" + oneLine(note.reason()));
                }
            } else if (outcome instanceof FabricConverter.Outcome.Refused refused) {
                System.out.println("probe artifact=" + name + " format=" + chosen.format() + " load=REFUSED code="
                        + refused.refusal().code() + " clause=" + refused.refusal().clause());
                System.out.println("probe-refusal-subject artifact=" + name + " subject="
                        + refused.refusal().subject());
                System.out.println("probe-refusal-detail artifact=" + name + " detail="
                        + oneLine(refused.refusal().detail()));
            } else {
                questions.add(name + " 的转换结果既不是 Converted 也不是 Refused: " + outcome);
            }
        } else {
            questions.add(name + " 的格式判定不是「已选定」而是 " + selection.getClass().getSimpleName());
        }
        assertEquals(List.of(), questions, () -> "转换必须是三态里的两态之一，不许出现算不清的结局");
        dumpMixinBytes(name, jar);
    }

    /**
     * 真实字节里的注解原文：每个混合类的 {@code @Mixin(targets=…)} 与每个方法上的 Mixin 家族注解，
     * 连同该类的 refmap 条目一起打印——「模组要注入哪个成员」只认注解原文，映射表只回答「这个名字指哪个成员」。
     */
    private static void dumpMixinBytes(String name, SourceJar jar) throws IOException {
        for (String configEntry : mixinConfigs(jar)) {
            if (!jar.has(configEntry)) {
                System.out.println("probe-config artifact=" + name + " config=" + configEntry + " present=false");
                continue;
            }
            com.fasterxml.jackson.databind.JsonNode config;
            try {
                config = new com.fasterxml.jackson.databind.ObjectMapper().readTree(jar.requireEntry(configEntry));
            } catch (IOException unreadable) {
                System.out.println("probe-config artifact=" + name + " config=" + configEntry
                        + " unreadable=" + unreadable.getMessage());
                continue;
            }
            String packageName = config.path("package").asText("").replace('.', '/');
            String refmapEntry = config.path("refmap").asText("");
            RefMap refMap = RefMap.empty();
            if (!refmapEntry.isEmpty() && jar.has(refmapEntry)) {
                refMap = RefMap.parse(jar.requireEntry(refmapEntry), SrgMapping.shared(), MappingProfile.minecraft1201());
            }
            for (String key : List.of("mixins", "client", "server")) {
                for (com.fasterxml.jackson.databind.JsonNode item : config.path(key)) {
                    if (!item.isTextual()) {
                        continue;
                    }
                    String simpleName = item.asText();
                    String internal = packageName + "/" + simpleName.replace('.', '/');
                    String classEntry = internal + ".class";
                    if (!jar.has(classEntry)) {
                        System.out.println("probe-class artifact=" + name + " class=" + classEntry + " present=false");
                        continue;
                    }
                    printClassBytes(name, refMap, internal, jar.requireEntry(classEntry));
                }
            }
        }
    }

    private static void printClassBytes(String name, RefMap refMap, String internal, byte[] bytes) {
        ClassAnnotationScan scan = new ClassAnnotationScan();
        new ClassReader(bytes).accept(scan, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        if (scan.mixinTargets.isEmpty() && !scan.sawMixin) {
            return;
        }
        String dottedMixin = internal.replace('/', '.');
        List<String> mappedTargets = new ArrayList<>();
        for (String target : scan.mixinTargets) {
            mappedTargets.add(target + "->" + refMap.renameClass(dottedMixin, target));
        }
        System.out.println("probe-class artifact=" + name + " class=" + internal + " mixin-targets=" + mappedTargets
                + " refmap-annotation-elements=" + scan.annotationElements);
    }

    /** 只读注解原文：{@code @Mixin} 的 value/targets，以及每个方法上的 Mixin 家族注解的 method/value。 */
    private static final class ClassAnnotationScan extends ClassVisitor {

        private static final List<String> MIXIN_FAMILY =
                List.of("Lorg/spongepowered/asm/mixin/", "Lcom/llamalad7/mixinextras/");

        private boolean sawMixin;
        private final List<String> mixinTargets = new ArrayList<>();
        private final List<String> annotationElements = new ArrayList<>();

        ClassAnnotationScan() {
            super(Opcodes.ASM9);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (!"Lorg/spongepowered/asm/mixin/Mixin;".equals(descriptor)) {
                return null;
            }
            sawMixin = true;
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitArray(String name) {
                    return new AnnotationVisitor(Opcodes.ASM9) {
                        @Override
                        public void visit(String elementName, Object value) {
                            collect(name, value);
                        }
                    };
                }

                @Override
                public void visit(String name, Object value) {
                    collect(name, value);
                }

                private void collect(String element, Object value) {
                    if (value instanceof org.objectweb.asm.Type type) {
                        mixinTargets.add(type.getClassName());
                    } else if (value instanceof String text && "targets".equals(element)) {
                        mixinTargets.add(text);
                    }
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] ex) {
            String member = name + descriptor;
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    if (MIXIN_FAMILY.stream().noneMatch(annotationDescriptor::startsWith)) {
                        return null;
                    }
                    String simple = annotationDescriptor.substring(annotationDescriptor.lastIndexOf('/') + 1,
                            annotationDescriptor.length() - 1);
                    return new AnnotationVisitor(Opcodes.ASM9) {
                        @Override
                        public AnnotationVisitor visitArray(String element) {
                            return new AnnotationVisitor(Opcodes.ASM9) {
                                @Override
                                public void visit(String ignored, Object value) {
                                    record(simple, element, value);
                                }
                            };
                        }

                        @Override
                        public void visit(String element, Object value) {
                            record(simple, element, value);
                        }

                        private void record(String annotation, String element, Object value) {
                            String text = String.valueOf(value);
                            annotationElements.add(member + "@" + annotation + "." + element + "=\"" + text + "\"");
                        }
                    };
                }
            };
        }
    }

    /** {@code fabric.mod.json} 声明的 mixin 配置条目（字符串直写或对象形式的 {@code config}）。 */
    private static List<String> mixinConfigs(SourceJar jar) throws IOException {
        if (!jar.has("fabric.mod.json")) {
            return List.of();
        }
        com.fasterxml.jackson.databind.JsonNode root =
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(jar.requireEntry("fabric.mod.json"));
        List<String> entries = new ArrayList<>();
        for (com.fasterxml.jackson.databind.JsonNode item : root.path("mixins")) {
            if (item.isTextual()) {
                entries.add(item.asText());
            } else if (item.hasNonNull("config")) {
                entries.add(item.path("config").asText());
            }
        }
        return entries;
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replace('\n', ' ');
    }

    private static Map<String, Path> readLedger(Path ledger) throws IOException {
        List<String> lines = Files.readAllLines(ledger, StandardCharsets.UTF_8);
        assertTrue(!lines.isEmpty(), "台账不能是空文件：" + ledger);
        List<String> header = List.of(lines.get(0).split("\t", -1));
        int nameColumn = header.indexOf("filename");
        int pathColumn = header.indexOf("local_path");
        assertTrue(nameColumn >= 0 && pathColumn >= 0,
                "台账必须有 filename 与 local_path 两列，实际表头：" + header);
        Map<String, Path> local = new LinkedHashMap<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            assertTrue(columns.length > Math.max(nameColumn, pathColumn), "台账行短于表头：" + line);
            local.put(columns[nameColumn].trim(), Path.of(columns[pathColumn].trim()));
        }
        return local;
    }
}
