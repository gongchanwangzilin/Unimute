package dev.unimute.preflight.version;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 用例夹具：用 ASM 现造一件最小制品的 jar。
 *
 * <p>为什么不用编好的 class 文件当夹具：夹具的字节要能被读着的人当场核对——「这个方法里到底调了谁」在一段
 * {@code visitMethodInsn} 里比在一个二进制文件里清楚得多。造出来的 jar 只存在于 {@code build/} 临时目录，
 * 不进仓库。
 */
final class FixtureJars {

    /** 一次调用：目标类 + 方法名 + 描述符（静态调用，无参）。 */
    record Call(String owner, String name, String descriptor) {}

    /** 一个方法：名字 + 描述符 + 可选的一次静态调用 + 可选的 {@code @Inject} 目标。 */
    record Method(String name, String descriptor, Call call, String injectTarget) {}

    /** 一个字段：名字 + 描述符 + 是否标 {@code @Shadow}。 */
    record Field(String name, String descriptor, boolean shadow) {}

    /** 一次二维数组新建：{@code ANEWARRAY} 的 operand 是描述符（{@code [Lelement;}），不是内部名。 */
    record MultiArray(String name, String element) {}

    /** 一个类。 */
    static final class Spec {
        private final String name;
        private String superName = "java/lang/Object";
        private List<String> interfaces = List.of();
        private List<String> mixinTargets = List.of();
        private final List<Method> methods = new ArrayList<>();
        private final List<Field> fields = new ArrayList<>();
        private final List<MultiArray> multiArrays = new ArrayList<>();

        Spec(String name) {
            this.name = name;
        }

        String name() {
            return name;
        }

        Spec superName(String value) {
            this.superName = value;
            return this;
        }

        Spec interfaces(String... value) {
            this.interfaces = List.of(value);
            return this;
        }

        Spec mixins(String... targets) {
            this.mixinTargets = List.of(targets);
            return this;
        }

        Spec call(String methodName, Call call) {
            methods.add(new Method(methodName, "()V", call, null));
            return this;
        }

        Spec override(String methodName, String descriptor) {
            methods.add(new Method(methodName, descriptor, null, null));
            return this;
        }

        Spec inject(String methodName, String target) {
            methods.add(new Method(methodName, "()V", null, target));
            return this;
        }

        /** 发一条 {@code ANEWARRAY [Lelement;}：这一格专门用来钉「描述符与内部名混在一起」的解析。 */
        Spec multiArray(String methodName, String element) {
            multiArrays.add(new MultiArray(methodName, element));
            return this;
        }

        Spec shadowField(String fieldName, String descriptor) {
            fields.add(new Field(fieldName, descriptor, true));
            return this;
        }

        byte[] bytes() {
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName,
                    interfaces.toArray(new String[0]));
            if (!mixinTargets.isEmpty()) {
                AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
                AnnotationVisitor targets = mixin.visitArray("targets");
                for (String target : mixinTargets) {
                    targets.visit(null, target);
                }
                targets.visitEnd();
                mixin.visitEnd();
            }
            for (Field field : fields) {
                org.objectweb.asm.FieldVisitor visitor =
                        writer.visitField(Opcodes.ACC_PUBLIC, field.name(), field.descriptor(), null, null);
                if (field.shadow()) {
                    visitor.visitAnnotation("Lorg/spongepowered/asm/mixin/Shadow;", true).visitEnd();
                }
                visitor.visitEnd();
            }
            for (Method method : methods) {
                MethodVisitor visitor = writer.visitMethod(
                        Opcodes.ACC_PUBLIC, method.name(), method.descriptor(), null, null);
                if (method.injectTarget() != null) {
                    AnnotationVisitor inject = visitor.visitAnnotation(
                            "Lorg/spongepowered/asm/mixin/injection/Inject;", true);
                    AnnotationVisitor targets = inject.visitArray("method");
                    targets.visit(null, method.injectTarget());
                    targets.visitEnd();
                    inject.visitEnd();
                }
                visitor.visitCode();
                if (method.call() != null) {
                    visitor.visitMethodInsn(Opcodes.INVOKESTATIC, method.call().owner(), method.call().name(),
                            method.call().descriptor(), false);
                }
                visitor.visitInsn(Opcodes.RETURN);
                visitor.visitMaxs(0, 0);
                visitor.visitEnd();
            }
            for (MultiArray allocation : multiArrays) {
                MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, allocation.name(), "()V", null, null);
                visitor.visitCode();
                visitor.visitInsn(Opcodes.ICONST_0);
                visitor.visitTypeInsn(Opcodes.ANEWARRAY, "[L" + allocation.element() + ";");
                visitor.visitInsn(Opcodes.POP);
                visitor.visitInsn(Opcodes.RETURN);
                visitor.visitMaxs(0, 0);
                visitor.visitEnd();
            }
            writer.visitEnd();
            return writer.toByteArray();
        }
    }

    private FixtureJars() {}

    static Spec spec(String name) {
        return new Spec(name);
    }

    /** 把若干类写成一个 jar。 */
    static Path jar(Path directory, String fileName, Map<String, byte[]> classes) throws IOException {
        return jar(directory, fileName, classes, Map.of());
    }

    /** 同上，外加若干**原样写入**的文本条目（{@code fabric.mod.json}、{@code META-INF/mods.toml} 这类描述符）。 */
    static Path jar(Path directory, String fileName, Map<String, byte[]> classes,
            Map<String, String> textEntries) throws IOException {
        Files.createDirectories(directory);
        Path jar = directory.resolve(fileName);
        Map<String, byte[]> entries = new LinkedHashMap<>(classes);
        try (OutputStream out = Files.newOutputStream(jar);
                JarOutputStream jarOut = new JarOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                jarOut.putNextEntry(new JarEntry(entry.getKey() + ".class"));
                jarOut.write(entry.getValue());
                jarOut.closeEntry();
            }
            for (Map.Entry<String, String> entry : textEntries.entrySet()) {
                jarOut.putNextEntry(new JarEntry(entry.getKey()));
                jarOut.write(entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                jarOut.closeEntry();
            }
        }
        return jar;
    }
}
