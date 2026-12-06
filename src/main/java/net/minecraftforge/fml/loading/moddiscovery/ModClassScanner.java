package net.minecraftforge.fml.loading.moddiscovery;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.annotation.ElementType;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.minecraftforge.forgespi.language.ModFileScanData;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 把一个模组 jar 扫成 {@link ModFileScanData}：类/字段/方法上的注解。
 *
 * <p>这是 {@code ModList#getAllScanData()} 与 {@code IModFile#getScanResult()} 的唯一产出方。上游的
 * {@code Scanner} 读的是同一批 {@code .class} 字节（{@code javap -p} 原文：
 * {@code Scanner#scan()} → {@code fileVisitor(Path, ModFileScanData)}），这里用 ASM 直接读，跳过
 * {@code META-INF/}（那里的 {@code .class} 是签名/版本文件，不属于制品声明的类）、
 * {@code module-info.class} 与 {@code package-info.class}。
 *
 * <p><b>为什么不是空表</b>：空注解表的含义是「扫过了，这个制品一个注解都没有」。Jade、journeymap、
 * touhoulittlemaid 三件靠 {@code getAllScanData()} 找自己或别的模组的注解（Jade 用它发现
 * {@code @JadePlugin}），交空表等于把它们的插件发现静默清零——那是「静默错」，比缺成员更贵。
 *
 * <p><b>读不动的制品不是「没有注解」</b>：jar 打不开、条目读失败一律抛
 * {@link UncheckedIOException} 并带上制品路径，不降级成空结果。
 */
final class ModClassScanner {

    private ModClassScanner() {}

    static ModFileScanData scan(Path jarPath) {
        ModFileScanData data = new ModFileScanData();
        try (ZipFile zip = new ZipFile(jarPath.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!isScannableClass(entry.getName())) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    new ClassReader(in).accept(new Collector(data),
                            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                } catch (IOException unreadableEntry) {
                    throw new UncheckedIOException(
                            "扫不动模组文件里的类条目 " + entry.getName() + "（制品 " + jarPath + "）", unreadableEntry);
                }
            }
        } catch (IOException unreadableJar) {
            throw new UncheckedIOException("打不开模组文件做类扫描（制品 " + jarPath + "）", unreadableJar);
        }
        return data;
    }

    private static boolean isScannableClass(String entryName) {
        return entryName.endsWith(".class")
                && !entryName.startsWith("META-INF/")
                && !entryName.endsWith("module-info.class")
                && !entryName.endsWith("package-info.class");
    }

    /** 逐类收集：类、字段、方法上的注解 → 注解表。 */
    private static final class Collector extends ClassVisitor {

        private final ModFileScanData data;
        private Type currentClass;

        Collector(ModFileScanData data) {
            super(Opcodes.ASM9);
            this.data = data;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            currentClass = Type.getObjectType(name);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            return collector(Type.getType(descriptor), ElementType.TYPE, currentClass, null);
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    return collector(Type.getType(annotationDescriptor), ElementType.FIELD, currentClass, name);
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    return collector(Type.getType(annotationDescriptor), ElementType.METHOD, currentClass, name);
                }
            };
        }

        private AnnotationVisitor collector(Type annotationType, ElementType targetType, Type clazz, String memberName) {
            Map<String, Object> values = new LinkedHashMap<>();
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String name, Object value) {
                    values.put(name, value);
                }

                @Override
                public void visitEnum(String name, String enumDescriptor, String value) {
                    values.put(name, value);
                }

                @Override
                public AnnotationVisitor visitAnnotation(String name, String annotationDescriptor) {
                    Map<String, Object> nested = new LinkedHashMap<>();
                    values.put(name, nested);
                    return nestedCollector(nested);
                }

                @Override
                public AnnotationVisitor visitArray(String name) {
                    List<Object> items = new ArrayList<>();
                    values.put(name, items);
                    return arrayCollector(items);
                }

                @Override
                public void visitEnd() {
                    data.getAnnotations().add(new ModFileScanData.AnnotationData(
                            annotationType, targetType, clazz, memberName, Map.copyOf(values)));
                }
            };
        }

        private static AnnotationVisitor nestedCollector(Map<String, Object> target) {
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String name, Object value) {
                    target.put(name, value);
                }

                @Override
                public void visitEnum(String name, String enumDescriptor, String value) {
                    target.put(name, value);
                }

                @Override
                public AnnotationVisitor visitAnnotation(String name, String annotationDescriptor) {
                    Map<String, Object> nested = new LinkedHashMap<>();
                    target.put(name, nested);
                    return nestedCollector(nested);
                }
            };
        }

        private static AnnotationVisitor arrayCollector(List<Object> target) {
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String name, Object value) {
                    target.add(value);
                }

                @Override
                public void visitEnum(String name, String enumDescriptor, String value) {
                    target.add(value);
                }
            };
        }
    }
}
