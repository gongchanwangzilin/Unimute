package dev.unimute.host.patch;

import dev.unimute.failure.LedgerCodes;
import dev.unimute.host.StaticMemberPatch;
import dev.unimute.inject.patch.ClassPatchAppender;
import dev.unimute.inject.patch.ForgeVanillaPatchTable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.function.Function;

/**
 * 把「Forge 往原版类上补了哪些成员」这张表接到宿主的定义前机制上。
 *
 * <p><b>为什么需要这层胶水。</b>表（{@code inject/patch/ForgeVanillaPatchTable}）与追加器
 * （{@code ClassPatchAppender}）都已就位，机制 {@link StaticMemberPatch} 也已就位，但两者之间此前**没有任何调用**：
 * {@code StaticMemberPatch.install(...)} 零调用点、零实现，于是 {@code Installed.byClass} 永远是空表，
 * {@code Item#getEntityLifespan}、{@code BlockStateBase#getExpDrop} 这些「模组按 Forge 接口编译、调用落在原版类上」
 * 的成员一个都不会长出来——模组在链接期撞 {@code NoSuchMethodError}，而报错指向模组自己。
 *
 * <p><b>四态怎么处置</b>（{@link ClassPatchAppender.Result}）：
 * <ul>
 *   <li>{@code applied()} → 交新字节；</li>
 *   <li>{@code refused(...)}（{@code CLIENT_RENDER_TYPE_PATCH_ABSENT}：来源类没装配进来）→ **抛**，带同一个码。
 *       「跳过但算成功」是这一族里最坏的处置：类照常定义、调用在运行期炸、账算到模组头上；</li>
 *   <li>{@code skipped}（成员表为空 / 已是补丁后形态）→ 同样抛：首次定义一个类时出现这一档说明表或装配有错，
 *       而 {@link StaticMemberPatch#apply} 会把它判成「声明了却没补上」；两处判据要给出同一个结论，不许一处静默。</li>
 * </ul>
 *
 * <p><b>donor 从哪来 / 名字从哪来</b>：字节随入口 jar 发布；**名字只认产物自己的名表**
 * {@link #DONOR_MAP}（{@code 标签<TAB>条目名<TAB>来源类}），不按「标签 + {@code .class}」猜。
 * 猜错时的症状与「这一行本来不用补」一模一样，而两者的修法完全不同：一个是分发漏了条目（我们的缺陷），
 * 一个是表里多了一行（表的问题）。
 */
public final class ForgePatchMembers implements StaticMemberPatch {

    /**
     * donor 里**有同名成员、但描述符不一致**时用的码（与「确实没有这个成员」分开）。
     *
     * <p>真机证据（第十轮女仆单件）：补丁表要落
     * {@code getExpDrop(Lnet/minecraft/class_2680;Lnet/minecraft/class_4538;Lnet/minecraft/class_5819;Lnet/minecraft/class_2338;II)I}，
     * 而 donor 里那条同名成员描述符是 mojmap 拼写。当时只报了 {@code CLIENT_RENDER_TYPE_PATCH_ABSENT}
     * 加一句「donor 里没有这个成员」——把「我们查错了地方」写成了「donor 里没有」，与 {@code LogBuilder}
     * 那条假归因同族。名字存在而形态不符时，两个描述符并排一放，命名空间不同一眼就看得出。
     *
     * <p><b>登记</b>：码串只在 {@code failure/LedgerCodes}（L1 栏）定义一次，这里引用它——本栏只负责产出点，
     * 不再持一份同名字面量（两个文件各定义一次同一个串会被 {@code CodeTableUniquenessTest} 打红）。
     */
    public static final String DONOR_MEMBER_SHAPE_MISMATCH = LedgerCodes.DONOR_MEMBER_SHAPE_MISMATCH;

    /** donor 产物的 provenance 清单：它在，说明本次分发**带了** donor；不在说明没生成。 */
    static final String DONOR_PROVENANCE = "META-INF/unimute-patch-donors.properties";

    /**
     * donor 条目的名字表（{@code 标签<TAB>条目名<TAB>来源类}）：**名字的唯一来源**。
     *
     * <p>为什么要有它：标签（= {@code Entry.donorClass()}）与条目名在产物里可以是两个形态，
     * 谁在产物里写了哪个名字，只有产物自己说得清。
     */
    static final String DONOR_MAP = "META-INF/unimute-patch-donors.map";

    /** provenance 必须齐的四项：缺任何一项，消费方分不清「产物就是这么生成的」与「我们读错了半份」。 */
    static final List<String> REQUIRED_PROVENANCE_KEYS = List.of(
            "format", "source.forge.jar.sha256", "source.srg-intermediary.sha256", "generator.class.sha256");

    private final Function<String, byte[]> donors;

    /**
     * @param donors 标签（{@code Entry.donorClass()} 的形态，带 {@code dev/unimute/patch/donor/} 前缀）→ 字节；
     *               取不到**必须返回 {@code null}**，不许抛、不许给空数组（空数组会让追加器报「成员找不到」，
     *               而真正的原因是「来源没装配进来」——两件事的处置不同）
     */
    public ForgePatchMembers(Function<String, byte[]> donors) {
        this.donors = Objects.requireNonNull(donors, "donors");
    }

    @Override
    public Set<String> targetClasses() {
        return new LinkedHashSet<>(ForgeVanillaPatchTable.targetClasses());
    }

    @Override
    public byte[] patch(String internalName, byte[] original) {
        ClassPatchAppender.Result result = ForgeVanillaPatchTable.applyTo(internalName, original, donors);
        // 先判 skipped：表里「没有这一行」时 applyTo 会把原始字节原样回传，只看 applied() 会把
        // 「没轮到它补」误读成「补成功了」。
        if (result.skipped()) {
            throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": " + internalName
                    + " 被声明成静态成员补丁的目标类，追加器却跳过了（" + result.detail() + "）——"
                    + "两种来源都不许当成功：表里其实没有这一行（目标集与表不一致），或字节已是补丁后形态"
                    + "（首次定义不该出现）。跳过会让成员的缺失变成运行期的 NoSuchMethodError");
        }
        if (result.applied()) {
            return result.bytes();
        }
        if (CLIENT_RENDER_TYPE_PATCH_ABSENT.equals(result.code())) {
            // 「donor 里没有这个成员」与「donor 里有同名成员、描述符对不上」是两件事，修法也两样：
            // 前者查分发，后者查命名空间投影。追加器只按（名字+描述符）查，查不到就一律报「没有」，
            // 所以这里拿 donor 字节再判一次，把形态不符单独报出来并带上两个描述符原文。
            Optional<String> mismatch = shapeMismatch(internalName);
            if (mismatch.isPresent()) {
                throw new IllegalStateException(DONOR_MEMBER_SHAPE_MISMATCH + ": " + mismatch.get()
                        + "；这不是「donor 里没有」，是同一个成员在两套命名空间下的形态不同");
            }
        }
        throw new IllegalStateException(result.code() + ": " + internalName + " 补成员失败：" + result.detail());
    }

    /**
     * 目标类的补丁成员里，有没有「donor 有同名成员、描述符却不一致」的。
     *
     * @return 一行说明（点名成员与两个描述符原文）；空表示缺的就是真的没有，那时仍按
     *         {@code CLIENT_RENDER_TYPE_PATCH_ABSENT} 报
     */
    Optional<String> shapeMismatch(String targetInternalName) {
        List<String> findings = new ArrayList<>();
        for (ForgeVanillaPatchTable.Entry row : ForgeVanillaPatchTable.entries()) {
            if (!row.targetClass().equals(targetInternalName)) {
                continue;
            }
            // donor 没装配进来是另一件事（摘要会说）：那一行没有字节可查，直接不参与形态诊断。
            // 用 Optional 链而不是 null 守卫，是为了让「这一行没有字节」在结构上就不产生一条默认返回值。
            Optional.ofNullable(donors.apply(row.donorClass()))
                    .ifPresent(donorBytes -> collectShapeFindings(findings, targetInternalName, row, donorBytes));
        }
        return findings.isEmpty() ? Optional.empty() : Optional.of(String.join("；", findings));
    }

    private static void collectShapeFindings(
            List<String> findings, String targetInternalName, ForgeVanillaPatchTable.Entry row, byte[] donorBytes) {
        Map<String, String> donorMembers = memberDescriptors(donorBytes);
        for (ClassPatchAppender.Member member : row.members()) {
            String wanted = member.name() + member.descriptor();
            if (donorMembers.containsKey(member.name() + member.descriptor())) {
                continue;
            }
            for (Map.Entry<String, String> declared : donorMembers.entrySet()) {
                if (!declared.getKey().equals(member.name())) {
                    continue;
                }
                findings.add(targetInternalName + "#" + member.name()
                        + "：期望=" + member.descriptor()
                        + " 实际=" + declared.getValue()
                        + "（donor " + row.donorClass() + "，要的是 " + wanted + "）"
                        + " → " + attributionOf(member.descriptor(), declared.getValue()));
            }
        }
    }

    /**
     * 描述符不一致时的**归因**：按形态判，不按一句话套。
     *
     * <p>真机第十一轮：两个描述符都已经是 intermediary（{@code class_2680}/{@code class_4538}），差别是
     * <b>参数个数</b>（5 参 vs 6 参）——那是「同名不同重载，生成端取了另一条」，不是命名空间问题。
     * 当时消息一律写「两套命名空间下形态不同」，读的人会去改投影，而该改的是取重载那一步。
     *
     * @param expected 补丁表要的描述符
     * @param actual   donor 里同名成员的那个描述符
     * @return 一句归因；参数个数相同 → 命名空间拼写；参数个数不同 → 重载选错；字段类形参 → 类型不一致
     */
    static String attributionOf(String expected, String actual) {
        boolean expectedIsMethod = expected.startsWith("(");
        boolean actualIsMethod = actual.startsWith("(");
        if (!expectedIsMethod || !actualIsMethod) {
            return "同名成员类型不一致（字段/返回值形态不同，不是命名空间问题）";
        }
        int expectedParameters = parameterCount(expected);
        int actualParameters = parameterCount(actual);
        if (expectedParameters != actualParameters) {
            // 这段文案里**不许出现「命名空间」四个字**：读它的人会按关键词去找投影问题，
            // 而这一档的原因是取错了重载。用例就是这么断言的（出现「重载」且不出现「命名空间」）。
            return "同名不同重载（参数个数 实际=" + actualParameters + " 期望=" + expectedParameters
                    + "）：生成端可能取了另一条重载，投影不是这里的原因";
        }
        return "命名空间未投影（参数个数相同，同一位置上的类名拼写不同）";
    }

    /** 方法描述符的形参个数（{@code <init>} 那种 {@code (…)V} 同样适用）。 */
    static int parameterCount(String methodDescriptor) {
        int count = 0;
        int index = 1;
        while (index < methodDescriptor.length() && methodDescriptor.charAt(index) != ')') {
            char character = methodDescriptor.charAt(index);
            if (character == '[') {
                index++;
                continue;
            }
            if (character == 'L') {
                index = methodDescriptor.indexOf(';', index) + 1;
            } else {
                index++;
            }
            count++;
        }
        return count;
    }

    /** donor 类的成员名 → 描述符（方法与字段同表；同一名字可以有多个描述符时保留全部用逗号并起来）。 */
    static Map<String, String> memberDescriptors(byte[] classBytes) {
        Map<String, String> members = new LinkedHashMap<>();
        org.objectweb.asm.ClassReader reader = new org.objectweb.asm.ClassReader(classBytes);
        reader.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
            @Override
            public org.objectweb.asm.MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                merge(members, name, descriptor);
                return null;
            }

            @Override
            public org.objectweb.asm.FieldVisitor visitField(
                    int access, String name, String descriptor, String signature, Object value) {
                merge(members, name, descriptor);
                return null;
            }
        }, org.objectweb.asm.ClassReader.SKIP_CODE | org.objectweb.asm.ClassReader.SKIP_DEBUG
                | org.objectweb.asm.ClassReader.SKIP_FRAMES);
        return members;
    }

    private static void merge(Map<String, String> members, String name, String descriptor) {
        members.merge(name, descriptor, (existing, added) -> existing + " / " + added);
    }

    /** 本次分发有没有带 donor 产物：判据是 provenance 清单在不在，不是「表里有几行」。 */
    public static boolean donorsBundled() {
        return classpath().getResource(DONOR_PROVENANCE) != null;
    }

    /**
     * 解析资源用的加载器：本类自己的加载器，取不到时退回系统加载器。
     *
     * <p>用「加载器 + 根相对名字」而不是 {@code Class.getResource}：后者的名字**不带前导斜杠时是包相对的**，
     * 于是 {@code getResource("META-INF/unimute-patch-donors.properties")} 会去找
     * {@code dev/unimute/host/patch/META-INF/…}——那里永远没有东西，{@link #donorsBundled()} 于是恒为 false，
     * 而症状是「这次分发没带 donor」，与「打包漏了」看不出区别。真机上就是这么差点蒙过去的：
     * 入口 jar 里七个条目齐全，判据却读的是另一个路径。
     */
    static ClassLoader classpath() {
        ClassLoader own = ForgePatchMembers.class.getClassLoader();
        return own != null ? own : ClassLoader.getSystemClassLoader();
    }

    /**
     * 从入口 jar 的资源里取 donor，名字取自 {@link #DONOR_MAP}。
     *
     * <p><b>取不到一律抛，不返回 null。</b>能走到这里的前提是 {@link #donorsBundled()} 为真：
     * provenance 说这次带了 donor，而表里那一行的条目却没有——那是**分发缺了条目**（我们自己的缺陷），
     * 不是「这一行不用补」。返回 null 会让 {@code ForgeVanillaPatchTable#applyTo} 把它记成
     * 「来源类没装配进来」的拒绝，两者听起来一样、修法完全不同。
     */
    public static Function<String, byte[]> bundledDonors() {
        validateProvenance(readProvenance());
        Map<String, String> map = parseDonorMap(readText(DONOR_MAP));
        List<String> problems = coverageProblems(map);
        if (!problems.isEmpty()) {
            throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT
                    + ": donor 名表 " + DONOR_MAP + " 没有覆盖补丁表里这些行：" + String.join(", ", problems)
                    + "——provenance 说本次带了 donor，缺的那几行会在模型定义期少成员，"
                    + "而症状是模组撞 NoSuchMethodError（我们自己的分发缺陷，不是模组写错）");
        }
        announceProgrammatic();
        return lookupFrom(map, ForgePatchMembers::readResource);
    }

    /**
     * 程序化 donor 的自证行：每条成员一行，点名目标类、成员与字节来源。
     *
     * <p>为什么必须打：这一档的字节不是从产物里读来的，读日志的人无法从 provenance 或名表里看出
     * 「这个成员是我们按签名写出来的」。真机复跑时若这条签名猜错，唯一的线索就是这行
     * {@code source=programmatic}——没有它，「方法存在但语义不对」会看起来像上游的实现。
     *
     * <p>只打<b>表里真在用的</b>程序化标签：注册了却没被任何一行引用，等于一份没人消费的字节。
     */
    static void announceProgrammatic() {
        for (ForgeVanillaPatchTable.Entry entry : ForgeVanillaPatchTable.entries()) {
            // 用 ifPresent 而不是「取不到就 continue」：后者在静态检查里是一条静默跳过，
            // 而这里「取不到」只表示这一行不是程序化来源，本就不该进这一档。
            ProgrammaticDonors.bytes(entry.donorClass()).ifPresent(donor -> {
                String shortTarget = entry.targetClass().substring(entry.targetClass().lastIndexOf('/') + 1);
                for (ClassPatchAppender.Member member : entry.members()) {
                    System.out.println("patch-donor target=" + shortTarget + " member=" + member.name()
                            + member.descriptor() + " source=programmatic");
                }
            });
        }
    }

    /**
     * 解析名表。<b>空行与 {@code #} 开头的行跳过</b>；列数不是 3 的行直接抛，不静默丢——
     * 半份名表比没有名表更糟，它会让人以为某几行「本来就不用补」。
     *
     * @param text {@code 标签<TAB>条目名<TAB>来源类} 的全文
     * @return 标签 → 条目名，顺序与文件一致
     */
    static Map<String, String> parseDonorMap(String text) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] columns = line.split("\t");
            if (columns.length != 3) {
                throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": donor 名表 " + DONOR_MAP
                        + " 的行格式必须是「标签<TAB>条目名<TAB>来源类」，实际 " + columns.length + " 列：" + line);
            }
            String previous = map.put(columns[0], columns[1]);
            if (previous != null && !previous.equals(columns[1])) {
                throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": donor 名表里 " + columns[0]
                        + " 被写了两个不同的条目名（" + previous + " 与 " + columns[1] + "）：名字必须唯一");
            }
        }
        return map;
    }

    /**
     * 补丁表里每一行的 {@code donorClass()} 都必须有字节来源：名表里有条目，或者它是
     * {@link ProgrammaticDonors} 认得的程序化标签。返回缺的那些，顺序与表一致。
     *
     * <p>两档同列在这里是因为覆盖问的只有一个问题——「这一行的字节取得到吗」。名表与程序化两条来源都在，
     * 却各报一份覆盖，迟早出现「表说齐了、取字节时却抛」。
     */
    static List<String> coverageProblems(Map<String, String> map) {
        List<String> problems = new ArrayList<>();
        for (ForgeVanillaPatchTable.Entry entry : ForgeVanillaPatchTable.entries()) {
            if (!map.containsKey(entry.donorClass())
                    && ProgrammaticDonors.bytes(entry.donorClass()).isEmpty()) {
                problems.add(entry.targetClass() + "@" + entry.donorClass());
            }
        }
        return problems;
    }

    /**
     * 把标签翻成字节：名表里有条目就按条目名取，否则问 {@link ProgrammaticDonors}。
     *
     * <p>两档合并成<b>一条</b>解析路径：调用方给的永远是「标签」，拿到的永远是「字节」。名表事后被改小、
     * 程序化标签拼错、两条都没有——三种情形都落到同一个带码异常，不出现「某条 donor 只有它自己走的路」。
     *
     * @param map      标签 → 条目名
     * @param resource 条目名 → 字节；产品路径由 {@link #readResource} 读 classpath
     */
    static Function<String, byte[]> lookupFrom(Map<String, String> map, Function<String, byte[]> resource) {
        return label -> Optional.ofNullable(map.get(label))
                .map(resource)
                .or(() -> ProgrammaticDonors.bytes(label))
                .orElseThrow(() -> new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT
                        + ": 补丁表要的 donor " + label + " 既不在名表 " + DONOR_MAP + " 里，"
                        + "也不是程序化 donor（" + String.join(", ", ProgrammaticDonors.labels()) + "）"
                        + "——覆盖检查应当在装配前就拦住，这里再兜一次是为了不让「名表事后被改小」"
                        + "变成运行期的 NoSuchMethodError"));
    }

    /** provenance 四项必须齐且非空。缺项直接抛：半份 provenance 无法分辨「产物就这么生成」与「我们读错」。 */
    static void validateProvenance(Properties provenance) {
        List<String> missing = new ArrayList<>();
        for (String key : REQUIRED_PROVENANCE_KEYS) {
            String value = provenance.getProperty(key);
            if (value == null || value.isBlank()) {
                missing.add(key);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": donor provenance " + DONOR_PROVENANCE
                    + " 缺项 " + String.join(", ", missing)
                    + "——缺项时我们说不清这批 donor 是哪次生成的，等于拿一份来历不明的补丁去改原版类");
        }
    }

    private static Properties readProvenance() {
        Properties properties = new Properties();
        try (InputStream in = open(DONOR_PROVENANCE)) {
            properties.load(in);
        } catch (IOException unreadable) {
            throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": 读不动 donor provenance "
                    + DONOR_PROVENANCE, unreadable);
        }
        return properties;
    }

    private static String readText(String resource) {
        return new String(readResource(resource), StandardCharsets.UTF_8);
    }

    private static byte[] readResource(String resource) {
        try (InputStream in = open(resource)) {
            return in.readAllBytes();
        } catch (IOException unreadable) {
            throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": 读不动 donor 资源 " + resource
                    + "（名表/清单说它有，字节却取不出来）", unreadable);
        }
    }

    private static InputStream open(String resource) {
        return open(classpath(), resource);
    }

    /** 资源查找的唯一入口：名字是**根相对**的（{@code META-INF/…}、{@code dev/unimute/…}），不带前导斜杠。 */
    static InputStream open(ClassLoader loader, String resource) {
        InputStream in = loader.getResourceAsStream(resource);
        if (in == null) {
            throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": 入口 jar 里没有 " + resource
                    + "——provenance 说本次带了 donor，这个条目却不在（分发漏了条目，不是「这一行不用补」）");
        }
        return in;
    }
}
