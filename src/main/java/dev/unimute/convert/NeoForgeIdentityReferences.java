package dev.unimute.convert;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 制品字节里「问加载器是不是 NeoForge」的引用面扫描。
 *
 * <p><b>为什么要扫</b>：1.20.1 的 Forge 与 NeoForge 共用 {@code META-INF/mods.toml}、共用
 * {@code net.minecraftforge} 包名、依赖里写的都是 {@code modId="forge"}（见 {@code docs/real-mod-corpus.md}
 * 的逐字段对照），所以「这件是 Forge 还是 NeoForge」在描述符里没有判据。我们因此按 Forge 线作答
 * （{@link dev.unimute.adapt.identity.ForgeLineIdentity}），而这个作答只有一个可观测的后果：
 * <b>模组自己去问身份</b>。这一层负责把「谁真的问了」数出来，好让观测行能给出两个可复算的数
 * （推定 forge-line 的件数 N、其中引用了身份查询符号的件数 M）。
 *
 * <p><b>按引用计，不区分可达性</b>：常量池里出现一个符号不等于运行期会走到那行代码——死代码、只被
 * 反射用到的字符串、写在 {@code Class.forName} 里的名字都可能留下同一个符号。本类**只按引用计**，
 * 报告里也必须这么写；把「按引用计」说成「确实会问」是另一种假证据。
 *
 * <p><b>读不动就抛，不吞</b>：某个 {@code .class} 条目 ASM 解析失败时抛
 * {@link IllegalStateException} 并点名条目——「扫不动」与「没引用」在报表里必须是两个结论。
 */
public final class NeoForgeIdentityReferences {

    /** NeoForge 专用的包前缀：1.20.1 的 Forge 线制品一处都不引用它（语料 45 件实测 0）。 */
    public static final String NEOFORGED_PREFIX = "net/neoforged/";

    /** 上游 {@code net.neoforged.neoforge.common.NeoForge} 之类的身份门面方法名。 */
    public static final String IS_NEOFORGE_METHOD = "isNeoForge";

    private NeoForgeIdentityReferences() {}

    /** 一件制品里的命中：类条目 + 该类里命中的符号（去重、稳定序）。 */
    public record Hit(String classEntry, List<String> symbols) {

        public Hit {
            symbols = List.copyOf(symbols);
        }
    }

    /** 扫描结果。 */
    public record Scan(List<Hit> hits) {

        public Scan {
            hits = List.copyOf(hits);
        }

        /** 引用了身份查询符号的类条目数。 */
        public int classCount() {
            return hits.size();
        }

        /** 命中的符号全集（去重、稳定序）。 */
        public List<String> symbols() {
            Set<String> all = new LinkedHashSet<>();
            for (Hit hit : hits) {
                all.addAll(hit.symbols());
            }
            return List.copyOf(all);
        }
    }

    /** 扫描一件制品：逐个 {@code .class} 条目看常量池里的类型/成员引用。 */
    public static Scan scan(SourceJar jar) throws IOException {
        List<Hit> hits = new ArrayList<>();
        for (String entry : jar.entryNames()) {
            if (!entry.endsWith(".class") || entry.equals("module-info.class")) {
                continue;
            }
            byte[] bytes = jar.requireEntry(entry);
            List<String> symbols = new ArrayList<>(symbolsIn(bytes, entry));
            if (!symbols.isEmpty()) {
                hits.add(new Hit(entry, symbols));
            }
        }
        return new Scan(hits);
    }

    private static Set<String> symbolsIn(byte[] bytes, String entry) {
        Set<String> found = new LinkedHashSet<>();
        ClassReader reader;
        try {
            reader = new ClassReader(bytes);
        } catch (RuntimeException unreadable) {
            throw new IllegalStateException(
                    "类条目读不动，无法判断它有没有引用身份查询符号: " + entry + " (" + unreadable.getMessage() + ")",
                    unreadable);
        }
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version,
                    int access,
                    String name,
                    String signature,
                    String superName,
                    String[] interfaces) {
                noteType(superName);
                if (interfaces != null) {
                    for (String iface : interfaces) {
                        noteType(iface);
                    }
                }
            }

            @Override
            public FieldVisitor visitField(
                    int access, String name, String descriptor, String signature, Object value) {
                noteDescriptor(descriptor);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                noteDescriptor(descriptor);
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String name, String descriptor, boolean isInterface) {
                        noteType(owner);
                        noteMember(owner, name);
                        noteDescriptor(descriptor);
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                        noteType(owner);
                        noteDescriptor(descriptor);
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        noteType(type);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof String text) {
                            // 反射形态的类名（Class.forName("net.neoforged.…")）同样算引用：
                            // 它证明作者打算在运行期碰那条 API，与本类「按引用计」的口径一致。
                            noteDotted(text);
                        }
                    }
                };
            }

            private void noteType(String internalName) {
                java.util.Optional.ofNullable(internalName)
                        .filter(name -> name.startsWith(NEOFORGED_PREFIX))
                        .ifPresent(found::add);
            }

            private void noteDotted(String text) {
                String internal = text.replace('.', '/');
                if (internal.startsWith(NEOFORGED_PREFIX)) {
                    found.add(internal);
                }
            }

            private void noteDescriptor(String descriptor) {
                java.util.Optional.ofNullable(descriptor).ifPresent(this::collectDescriptorTypes);
            }

            private void collectDescriptorTypes(String descriptor) {
                int at = descriptor.indexOf("L" + NEOFORGED_PREFIX);
                while (at >= 0) {
                    int end = descriptor.indexOf(';', at);
                    found.add(descriptor.substring(at + 1, end < 0 ? descriptor.length() : end));
                    at = descriptor.indexOf("L" + NEOFORGED_PREFIX, at + 1);
                }
            }

            private void noteMember(String owner, String name) {
                // 只认「问上游身份面」的那一种：owner 必须是 NeoForge 的包。
                // 反例（真实存在）：PuzzlesLib 的 `fuzs/puzzleslib/api/core/v1/ModLoader#isNeoForge()` 是模组
                // 自己的加载器包装方法（实现体是 `NEOFORGE == this`），它问的是它自己，不是我们。
                // 把这种也算成「模组在问身份」，观测里的 M 就变成了一个假数。
                if (IS_NEOFORGE_METHOD.equals(name) && owner != null && owner.startsWith(NEOFORGED_PREFIX)) {
                    found.add(owner + "#" + name);
                }
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found;
    }
}
