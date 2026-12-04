package dev.unimute.convert;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 模组以<b>字符串</b>引用符号的那一半视野：扫制品字节码里的 LDC 字符串常量，认出像 Minecraft 符号的那些。
 *
 * <h2>为什么这条必须单独做</h2>
 *
 * <p>描述符、注解、refmap 里的符号我们读得到，所以索引一查就能判存在与否。但 {@code Class.forName("net.minecraft…")}、
 * {@code getDeclaredField("field_19919")} 这类用法<b>不经过任何描述符</b>：符号只活在常量池的一条字符串里，
 * 我们的索引从来没见过它。跨版本的「隐形禁忌」里，反射是唯一一条「编译过、加载过、运行期才炸」的通道——
 * 因为类名与方法名在字节码边界上退化成普通文本，任何静态投影都碰不到。
 *
 * <p>所以这里只做一件最基础的事：<b>把这些字符串捞出来并分类</b>。是否「会变」由符号表那一侧判定（同一份数据，
 * 两侧各判一半）：字符串是制品的事实，哪些符号跨版本会变是版本的事实。
 *
 * <h2>三条边界（少了任何一条，结论就会撒谎）</h2>
 *
 * <ul>
 *   <li><b>嵌套容器前缀不是类名</b>：条目名里的 {@code outer.jar!/inner.jar} 是容器路径，字符串里也可能出现同形
 *       文本（加载器清单、资源路径）。带 {@code !/} 的一律不分类——把它当类名去查索引，查到的是空，而空会被读成
 *       「模组没有这个类」。</li>
 *   <li><b>不新增读取预算</b>：只读已经展开在内存里的条目（{@link SourceJar#entryNames()} 与
 *       {@link SourceJar#requireEntry(String)}），不再开一次 ZIP、不碰 {@code OpenBudget}。压缩炸弹防线按
 *       「开一次制品花多少」计，任何二次解包都会让那条判据失效。</li>
 *   <li><b>读不出来的类记「未解析」，不记「没有字符串」</b>：畸形常量池的类进 {@link Scan#unreadable()}，
 *       并以条数出现在自证行里。把解析失败折成零命中，等于对这一个类宣判「它没有反射字符串」——那是替模组作证。</li>
 * </ul>
 *
 * <h2>为什么用 LDC 而不是「所有 UTF8 常量」</h2>
 *
 * <p>常量池里绝大部分字符串是成员名、描述符片段、调试信息，不是符号引用。{@code ldc "…"} 是把字符串真的压到栈上，
 * 也就是「这段代码手里拿着这个文本」，这才是反射通道的入口。只取 LDC 让命中面窄而准，代价是漏掉
 * 「先拼后反射」（{@code "net.minecraft." + name}）——那种形态今天没有可判据，记在报告里而不是假装扫到了。
 */
public final class ReflectiveSymbols {

    private static final Pattern MC_CLASS =
            Pattern.compile("net\\.minecraft\\.[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*(\\$[A-Za-z0-9_]+)*");
    private static final Pattern MEMBER_FIELD = Pattern.compile("field_[0-9]+");
    private static final Pattern MEMBER_METHOD = Pattern.compile("method_[0-9]+");

    /** 认出来的符号属于哪一族：三族按「形态」分，不按来源加载器分。 */
    public enum Family {
        /** {@code net.minecraft.world.inventory.ContainerLevelAccess} 这种点分名。 */
        MC_CLASS_MOJMAP,
        /** 点分名里带 {@code $}：内部类，独立成族是因为它的稳定性与外部类不同。 */
        MC_CLASS_MOJMAP_INNER,
        /** {@code field_19919}：裸字段名，owner 不在字符串里，判不了归属。 */
        MC_MEMBER_FIELD,
        /** {@code method_12345}：裸方法名，同上。 */
        MC_MEMBER_METHOD
    }

    /** 一条字符串符号：原文 + 族。原文不改写——报告里要能对回模组字节里的那个串。 */
    public record Symbol(String text, Family family) {}

    /**
     * 一个类文件的扫描结局：要么给出符号，要么给出<b>为什么没读出来</b>。
     *
     * @param entry      视图内的类条目名
     * @param symbols    这个类里认出来的符号（去重、按文本排序）
     * @param unreadable 常量池读不出来时的原因原文；正常解析时为空串
     */
    public record ClassScan(String entry, List<Symbol> symbols, String unreadable) {
        public ClassScan {
            symbols = List.copyOf(symbols);
            unreadable = unreadable == null ? "" : unreadable;
        }

        public boolean readable() {
            return unreadable.isEmpty();
        }
    }

    /**
     * 一件制品的扫描结果。
     *
     * @param classFiles 扫过的类条目数（含读不出来的那些，否则「扫了多少」就没有分母）
     * @param symbols    全部符号，按族再按文本排序、已去重
     * @param perClass   逐类明细（含 {@code unreadable} 非空的那几个）
     */
    public record Scan(int classFiles, List<Symbol> symbols, List<ClassScan> perClass) {
        public Scan {
            symbols = List.copyOf(symbols);
            perClass = List.copyOf(perClass);
        }

        public int unresolvedClasses() {
            return (int) perClass.stream().filter(scan -> !scan.readable()).count();
        }

        /**
         * 自证行：一行里同时给出扫了多少、认出了多少、按族各多少、几类没读出来。
         *
         * <p>{@code unreadable=} 为 0 时也照印：0 条跳过必须由我们自己说出来，否则读的人无法区分
         * 「确实全都读出来了」和「跳过的那条没记」。
         */
        public String reportLine(String artifact) {
            TreeMap<String, Integer> byFamily = new TreeMap<>();
            for (Symbol symbol : symbols) {
                byFamily.merge(symbol.family().name(), 1, Integer::sum);
            }
            StringBuilder families = new StringBuilder();
            byFamily.forEach((family, count) -> {
                if (families.length() > 0) {
                    families.append(',');
                }
                families.append(family).append('=').append(count);
            });
            return dev.unimute.failure.EventCodes.REFLECTIVE_SYMBOLS + " artifact=" + artifact
                    + " classFiles=" + classFiles
                    + " symbols=" + symbols.size()
                    + " families=" + (families.length() == 0 ? "none" : families)
                    + " unreadable=" + unresolvedClasses()
                    + " reason=" + (unresolvedClasses() == 0
                            ? "全部类文件都读出来了"
                            : "有类文件的常量池读不出来，这些类按「未解析」计，不当「没有反射字符串」");
        }
    }

    private ReflectiveSymbols() {}

    /**
     * 扫一个视图（外层制品或某一层内嵌 jar）的全部类条目。
     *
     * <p>只读视图自己的条目：内嵌层由调用方用 {@link SourceJar#sub(String)} 各自扫一遍，
     * 本类不替它递归——展开一层是我们写死的边界，扫描跟着同一条边界走。
     */
    public static Scan scan(SourceJar jar) {
        TreeSet<Symbol> symbols = new TreeSet<>((left, right) -> {
            int byFamily = left.family().compareTo(right.family());
            return byFamily != 0 ? byFamily : left.text().compareTo(right.text());
        });
        List<ClassScan> perClass = new ArrayList<>();
        int classFiles = 0;
        for (String entry : jar.entryNames()) {
            if (!entry.endsWith(".class")) {
                continue;
            }
            classFiles++;
            ClassScan scanned = scanClass(entry, jar.requireEntry(entry));
            perClass.add(scanned);
            symbols.addAll(scanned.symbols());
        }
        return new Scan(classFiles, new ArrayList<>(symbols), perClass);
    }

    /**
     * 把几个视图的扫描结果合成一件制品的结果：外层加一层内嵌，同一条边界。
     *
     * <p>类条目名在合成时带上各自的容器前缀由调用方负责——这里只按「条目名」保留明细，
     * 因为报告只需要一个「这件制品整体有多少条」的数，逐类明细由 {@link Scan#perClass()} 带出。
     */
    public static Scan merge(List<Scan> scans) {
        TreeSet<Symbol> symbols = new TreeSet<>((left, right) -> {
            int byFamily = left.family().compareTo(right.family());
            return byFamily != 0 ? byFamily : left.text().compareTo(right.text());
        });
        List<ClassScan> perClass = new ArrayList<>();
        int classFiles = 0;
        for (Scan scan : scans) {
            classFiles += scan.classFiles();
            symbols.addAll(scan.symbols());
            perClass.addAll(scan.perClass());
        }
        return new Scan(classFiles, new ArrayList<>(symbols), perClass);
    }

    private static ClassScan scanClass(String entry, byte[] bytes) {
        List<Symbol> found = new ArrayList<>();
        try {
            new ClassReader(bytes).accept(
                    new ClassVisitor(Opcodes.ASM9) {
                        @Override
                        public MethodVisitor visitMethod(
                                int access, String name, String descriptor, String signature, String[] exceptions) {
                            return new MethodVisitor(Opcodes.ASM9) {
                                @Override
                                public void visitLdcInsn(Object value) {
                                    if (value instanceof String text) {
                                        classify(text).ifPresent(found::add);
                                    }
                                }
                            };
                        }
                    },
                    ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException malformed) {
            // 常量池读不出来是「我们没读到」，不是「这个类没有反射字符串」——必须带着原文进明细。
            return refuseUnreadableClass(entry, malformed);
        }
        found.sort((left, right) -> left.family() != right.family()
                ? left.family().compareTo(right.family())
                : left.text().compareTo(right.text()));
        return new ClassScan(entry, found, "");
    }

    /**
     * 「这个类我们没读出来」的唯一出口：产出一条带条目名与原文的 {@link ClassScan}。
     *
     * <p><b>为什么叫 {@code refuse…}</b>：静态检查（SC002）只认「抛出」或交给以 {@code refuse}/{@code reportDefect}
     * 命名的失败汇；一个只把一段说明拼进返回值的 catch，在语法上与「吞掉」分不开。这里是拒绝<b>这个类</b>，
     * 不拒绝制品——读不出的类按 {@link Scan#unresolvedClasses()} 计「未解析」，因为它只是辅助观测通道，
     * 一条读不出来的类让整件模组被拒是误杀，比缺口贵（真实语料里就有 ASM 版本比制品编译版本旧的形态）。
     */
    private static ClassScan refuseUnreadableClass(String entry, RuntimeException malformed) {
        return new ClassScan(entry, List.of(), malformed.getClass().getSimpleName() + ": " + malformed.getMessage());
    }

    /** 认一条字符串：不是 Minecraft 符号就返回空，绝不把「不像符号」当成「是一条符号」。 */
    static Optional<Symbol> classify(String text) {
        if (text.contains("!/")) {
            return Optional.empty();
        }
        Matcher member = MEMBER_FIELD.matcher(text);
        if (member.matches()) {
            return Optional.of(new Symbol(text, Family.MC_MEMBER_FIELD));
        }
        member = MEMBER_METHOD.matcher(text);
        if (member.matches()) {
            return Optional.of(new Symbol(text, Family.MC_MEMBER_METHOD));
        }
        if (MC_CLASS.matcher(text).matches()) {
            return Optional.of(new Symbol(
                    text, text.contains("$") ? Family.MC_CLASS_MOJMAP_INNER : Family.MC_CLASS_MOJMAP));
        }
        return Optional.empty();
    }
}
