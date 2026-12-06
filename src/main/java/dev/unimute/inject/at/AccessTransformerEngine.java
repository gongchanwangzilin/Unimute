package dev.unimute.inject.at;

import dev.unimute.preflight.host.AccessTransformerResolver;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Access Transformer 的运行期入口：读所有来源的 {@code META-INF/accesstransformer.cfg}、解析、投影、装配，
 * 并把「原版类定义前按规则改 access 位」这一件事暴露成 {@link #apply}，由宿主类加载器在
 * <b>已有的那条类变换链</b>里调用（与 {@code ClassTransforms} 的 {@code ACC_FINAL} 白名单同一条链，
 * 不是第二套 classloader）。
 *
 * <h2>为什么解析不能放在「装载入口刚拿到制品清单」那一刻</h2>
 *
 * <p>真机事故（r23）：装配行是 {@code files=2 bundled=1(rules=0) mod=1(rules=0) classes=0 rules=0}，
 * 紧跟着一条 {@code AT 目标类定位不到 …（本次启动没有映射表）}。原因是解析发生在映射表装好之前，
 * 于是每一条规则都断在「官方类名 → intermediary」这一跳，457 条 Forge widening + 49 条模组规则
 * 一条都没生效——日志看起来只是「数字是 0」，而模组撞的是 {@code IllegalAccessError}。
 *
 * <p>所以本类<b>自己接映射表路径</b>（{@link AccessTransformerResolver#of}），不依赖宿主侧那张静态投影表
 * 的装配顺序：谁先谁后都不影响这里的解析结果。
 *
 * <h2>三个来源，缺一个就是另一类模组崩</h2>
 *
 * <ol>
 *   <li>每件模组制品自己的 {@code META-INF/accesstransformer.cfg}（含 JiJ 嵌套 jar 各自一份）；</li>
 *   <li>随加载器发布的 Forge widening 集（{@code dev/unimute/host/at/index.txt}）——模组不仅假设自己的 AT
 *       生效，还假设 Forge 那批 widening 已生效（真机 {@code CriteriaTriggers#register} 就在那批里）；</li>
 *   <li>—（没有第三处：玩家磁盘上的上游 jar 不读）</li>
 * </ol>
 */
public final class AccessTransformerEngine {

    /** 配置文件在制品里的位置（JiJ 嵌套 jar 各自同名的一份也算）。 */
    private static final String CONFIG = "META-INF/accesstransformer.cfg";

    /** 随加载器发布的 Forge widening 清单（classpath 资源）：一行一个文件名。 */
    private static final String BUNDLED_INDEX = "dev/unimute/host/at/index.txt";

    private static final String BUNDLED_DIR = "dev/unimute/host/at/";

    private static final String NESTED_PREFIX = "META-INF/jarjar/";

    private static final String JAR_SUFFIX = ".jar";

    private static volatile AccessTransformerProgram program;

    private static final java.util.concurrent.atomic.AtomicBoolean notInstalledReported =
            new java.util.concurrent.atomic.AtomicBoolean();

    private AccessTransformerEngine() {}

    /**
     * 装配：读全部来源、解析语法、投影名字、建规则表。必须在任何原版类被定义之前调用。
     *
     * @param mappings 启动行的 {@code --mappings}（可能是 {@code null}：那一次启动没有映射表）
     * @param jars 全部模组制品（含被拒的也无妨：AT 是声明面，与制品判决无关）
     * @param hostClasses 宿主类表（intermediary 内部名）：用来判「目标类真的不存在」还是「我们没投影过去」
     */
    public static void install(Path mappings, List<Path> jars, Set<String> hostClasses) {
        List<AccessTransformerRule> rules = new ArrayList<>();
        List<AccessTransformerParser.Defect> defects = new ArrayList<>();
        int modFiles = 0;
        int bundledFiles = 0;
        for (Path jar : jars) {
            modFiles += readJar(jar, rules, defects);
        }
        bundledFiles += readBundled(rules, defects);
        AccessTransformerResolver resolver;
        try {
            resolver = AccessTransformerResolver.of(mappings, hostClasses);
        } catch (IOException unreadable) {
            throw new IllegalStateException("映射表读不出来（AT 名字投影要用它）：" + mappings + " → " + unreadable,
                    unreadable);
        }
        Resolution resolution = resolve(rules, resolver);
        List<AccessTransformerProgram.ResolvedRule> resolved = resolution.rules();
        List<AccessTransformerProgram.Gap> gaps = resolution.gaps();
        int absent = gaps.size();
        AccessTransformerProgram built = new AccessTransformerProgram(resolved);
        program = built;
        for (AccessTransformerParser.Defect defect : defects) {
            System.out.println(defect.report());
        }
        for (AccessTransformerProgram.Gap gap : gaps) {
            System.out.println(gap.line());
        }
        System.out.println("access-transformers files=" + (modFiles + bundledFiles) + " bundled=" + bundledFiles
                + " mod=" + modFiles + " rules=" + rules.size() + " resolved=" + resolved.size()
                + " classes=" + built.classCount() + " defects=" + defects.size() + " absent=" + absent
                + (resolver.hasTables() ? "" : " mappings=none")
                + "（来源：制品 AT + 随加载器发布的 Forge widening 集；名字已投影到 intermediary）");
    }

    /** 一次解析的结果：能落地的规则 + 具名缺口（目标类/成员不存在）。 */
    record Resolution(List<AccessTransformerProgram.ResolvedRule> rules,
            List<AccessTransformerProgram.Gap> gaps) {}

    /**
     * 把解析出来的原文规则逐条投影到宿主命名空间。
     *
     * <p>目标不存在时记<b>具名缺口</b>并继续下一条（剩下的规则照样生效）——「一条坏规则让整件模组的
     * AT 一起不生效」会让玩家以为整份文件都没被读，而真相只是一条目标缺了。
     */
    static Resolution resolve(List<AccessTransformerRule> rules, AccessTransformerResolver resolver) {
        List<AccessTransformerProgram.ResolvedRule> resolved = new ArrayList<>();
        List<AccessTransformerProgram.Gap> gaps = new ArrayList<>();
        for (AccessTransformerRule rule : rules) {
            AccessTransformerResolver.ClassTarget target = resolver.resolveClass(rule.targetClass());
            if (!target.present()) {
                gaps.add(new AccessTransformerProgram.Gap(AccessTransformerCodes.TARGET_ABSENT, rule.targetClass(),
                        "AT 目标类不存在：" + rule.raw() + "（" + rule.origin() + "）——" + target.reason()));
                continue;
            }
            if (rule.kind() == AccessTransformerRule.Target.CLASS) {
                resolved.add(new AccessTransformerProgram.ResolvedRule(target.intermediary(),
                        AccessTransformerRule.Target.CLASS, Set.of(), "", rule.access(), rule.finalMode(),
                        rule.source(), rule.line(), rule.raw()));
                continue;
            }
            AccessTransformerResolver.MemberKind kind = rule.kind() == AccessTransformerRule.Target.METHOD
                    ? AccessTransformerResolver.MemberKind.METHOD
                    : AccessTransformerResolver.MemberKind.FIELD;
            AccessTransformerResolver.MemberTarget member =
                    resolver.resolveMember(rule.targetClass(), rule.member(), kind);
            if (!member.present()) {
                gaps.add(new AccessTransformerProgram.Gap(AccessTransformerCodes.TARGET_ABSENT,
                        target.intermediary() + "#" + rule.member() + rule.descriptor(),
                        "AT 目标成员不存在：" + rule.raw() + "（" + rule.origin() + "）——" + member.reason()));
                continue;
            }
            resolved.add(new AccessTransformerProgram.ResolvedRule(target.intermediary(), rule.kind(),
                    member.names(), resolver.projectDescriptor(rule.descriptor()), rule.access(),
                    rule.finalMode(), rule.source(), rule.line(), rule.raw()));
        }
        return new Resolution(List.copyOf(resolved), List.copyOf(gaps));
    }

    /**
     * 类变换链里的一步：按装好的规则改 access 位。没有规则或一个字节都没变时返回<b>同一个数组对象</b>。
     */
    public static byte[] apply(String internalName, byte[] bytes) {
        AccessTransformerProgram current = program;
        if (current == null) {
            // 产品路径上 install 一定在打开宿主加载器之前跑过；走到这里说明装配点漏了（或用例直接建了加载器）。
            // 不抛：用例会因此整批红，而真正的判据是那一行——「所有 AT 声明都不会生效」必须看得见。
            if (notInstalledReported.compareAndSet(false, true)) {
                System.out.println("access-transformers not-installed：原版类定义前没有装配 AT，"
                        + "本次所有 AT 声明都不会生效（模组撞 IllegalAccessError 时先查这一行）");
            }
            return bytes;
        }
        if (!current.needsTransform(internalName, bytes)) {
            return bytes;
        }
        return current.apply(internalName, bytes);
    }

    /** 装配自证：一句话说清装了什么；没装时也要能说出来。 */
    public static String summary() {
        AccessTransformerProgram current = program;
        if (current == null) {
            return "access-transformers not-installed";
        }
        return current.summary();
    }

    // ---- 读来源 ----

    private static int readJar(Path jar, List<AccessTransformerRule> rules,
            List<AccessTransformerParser.Defect> defects) {
        int files = 0;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(CONFIG);
            if (entry != null) {
                parseText(readAll(zip, entry), jar.getFileName() + "!" + CONFIG, rules, defects);
                files++;
            }
            for (String name : zipNames(zip)) {
                if (name.startsWith(NESTED_PREFIX) && name.endsWith(JAR_SUFFIX)) {
                    files += readNested(jar, zip, name, rules, defects);
                }
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("制品读不出来（AT 解析）：" + jar + " → " + unreadable, unreadable);
        }
        return files;
    }

    /** JiJ 嵌套 jar 里自己的 AT：嵌套要按 ZipFile 打开，先落临时文件（ZipInputStream 不支持整包枚举）。 */
    private static int readNested(Path jar, ZipFile zip, String entry, List<AccessTransformerRule> rules,
            List<AccessTransformerParser.Defect> defects) {
        Path temp;
        try {
            temp = Files.createTempFile("unimute-at-", ".jar");
            temp.toFile().deleteOnExit();
            Files.write(temp, readAll(zip, zip.getEntry(entry)));
        } catch (IOException failed) {
            throw new IllegalStateException("嵌套制品落盘失败（AT）：" + jar + "!" + entry, failed);
        }
        try (ZipFile inner = new ZipFile(temp.toFile())) {
            ZipEntry config = inner.getEntry(CONFIG);
            if (config != null) {
                parseText(readAll(inner, config), jar.getFileName() + "!" + entry + "!" + CONFIG, rules, defects);
                return 1;
            }
            return 0;
        } catch (IOException unreadable) {
            throw new IllegalStateException("嵌套制品解析失败（AT）：" + jar + "!" + entry, unreadable);
        }
    }

    private static int readBundled(List<AccessTransformerRule> rules, List<AccessTransformerParser.Defect> defects) {
        ClassLoader loader = AccessTransformerEngine.class.getClassLoader();
        InputStream index = loader.getResourceAsStream(BUNDLED_INDEX);
        if (index == null) {
            System.out.println(new AccessTransformerProgram.Gap(AccessTransformerCodes.SOURCE_MISSING, BUNDLED_INDEX,
                    "随加载器发布的 Forge widening 集没读到：本次只剩模组自带的 AT，Forge 面（CriteriaTriggers、"
                            + "Ingredient 等）的放宽一条不生效，撞上去的模组会 IllegalAccessError 而报错指向它自己")
                    .line());
            return 0;
        }
        byte[] text;
        try (InputStream input = index) {
            text = input.readAllBytes();
        } catch (IOException unreadable) {
            throw new IllegalStateException("AT 清单读不出来（classpath 资源）：" + BUNDLED_INDEX + " → " + unreadable,
                    unreadable);
        }
        int files = 0;
        for (String line : new String(text, StandardCharsets.UTF_8).split("\\R")) {
            String name = line;
            int hash = name.indexOf('#');
            if (hash >= 0) {
                name = name.substring(0, hash);
            }
            name = name.trim();
            if (name.isEmpty()) {
                continue;
            }
            String resource = BUNDLED_DIR + name;
            InputStream content = loader.getResourceAsStream(resource);
            if (content == null) {
                System.out.println(new AccessTransformerProgram.Gap(AccessTransformerCodes.SOURCE_MISSING, resource,
                        "AT 清单点名的文件不在 classpath 上：" + resource
                                + "（清单在、文件缺——入口 jar 只打了 classes、漏了 resources 就是这个形状）").line());
                continue;
            }
            try (InputStream input = content) {
                parseText(input.readAllBytes(), "classpath!" + resource, rules, defects);
                files++;
            } catch (IOException unreadable) {
                throw new IllegalStateException("AT 文件读不出来（classpath 资源）：" + resource + " → " + unreadable,
                        unreadable);
            }
        }
        return files;
    }

    private static void parseText(byte[] content, String source, List<AccessTransformerRule> rules,
            List<AccessTransformerParser.Defect> defects) {
        AccessTransformerParser.Parsed parsed =
                AccessTransformerParser.parse(new String(content, StandardCharsets.UTF_8), source);
        rules.addAll(parsed.rules());
        defects.addAll(parsed.defects());
    }

    private static byte[] readAll(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream input = zip.getInputStream(entry)) {
            return input.readAllBytes();
        }
    }

    private static List<String> zipNames(ZipFile zip) {
        List<String> names = new ArrayList<>();
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            names.add(entries.nextElement().getName());
        }
        return names;
    }
}
