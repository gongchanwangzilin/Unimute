package dev.unimute.boot;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * 子 JVM 该带哪条 classpath：<b>照抄父进程的 {@code java.class.path}</b>。
 *
 * <p>为什么是「照抄」而不是「读我们自己的 {@code classpath.txt}」：那份清单是 dist 的版式，
 * 不是运行期的事实。父进程怎么被启动的，子进程就该怎么被启动——父进程能加载 {@code LoaderMain}，
 * 就说明它脚下这套库可用；子进程拿到同一套库，才有资格在同一套字节上执行。解析我们自己的清单
 * 会让引导链依赖一个「我们自己排的文件格式」，版式一变就断，而且断在运行期。
 *
 * <p>两次实测的代价（{@code 2026-12-04} 的 M1 取证）：dist 把依赖放进 {@code lib/*}，
 * 子 JVM 只拿到 MC 库与入口 jar，于是 {@code boot:host-loader} 第一步就死在
 * {@code NoClassDefFoundError: org/objectweb/asm/ClassReader}——dist 里明明有那只 jar，
 * 子进程一个字都看不见。
 *
 * <p>三条规则，缺一条就会静默少算：
 * <ol>
 *   <li>普通条目逐个落成绝对路径；<b>不存在就拒绝</b>（{@link BootCode#LIBRARY_JAR_MISSING}），
 *       不跳过——跳过等于让子 JVM 缺一件东西而日志里什么都不说。</li>
 *   <li>{@code *} 通配条目按 JVM 的语义展开成该目录下的 {@code *.jar}（排序固定）；目录不存在是拒绝，
 *       目录在但一个 jar 都没有则留一条 {@code skipped} 记录由调用方打出来，不静默吞掉。</li>
 *   <li>父 classpath 只有<b>一个 jar</b> 时，说明它是靠清单里的 {@code Class-Path} 起的：这时回退读那只 jar
 *       的 {@code META-INF/MANIFEST.MF}，把 {@code Class-Path} 里的相对 URL 按 jar 所在目录解析出来。
 *       <b>不许</b>去扫同目录猜 {@code lib/*}——猜出来的集合与 JVM 实际看到的不是同一份。</li>
 * </ol>
 *
 * <p>{@code Optional.empty()} 在这里只有一个含义：**读到过清单、里面没有可继承的条目**。
 * 「读不到清单」是拒绝（{@code LIBRARY_JAR_MISSING}），不是空值——两者混成一个值，
 * 「这只 jar 不靠清单起」与「我们根本没取到那份信息」就再也分不开了。
 */
final class ParentClasspath {

    /** 解析结果：条目 + 这串条目是从哪儿来的 + 明确跳过的东西（0 条也要说出来）。 */
    record Inherited(List<Path> entries, String source, List<String> skipped) {}

    /** 从哪儿读到这份继承的 classpath：父进程自己的属性，还是入口 jar 清单里的 {@code Class-Path}。 */
    static final String SOURCE_PROPERTY = "java.class.path";
    static final String SOURCE_MANIFEST = "manifest-class-path";

    private ParentClasspath() {}

    /** 父进程的 classpath（{@code java.class.path}），按当前工作目录解析相对条目。 */
    static Inherited inherited() {
        return inherited(System.getProperty(SOURCE_PROPERTY, ""), Path.of("").toAbsolutePath());
    }

    /** 可测形态：给定 classpath 字符串与「相对条目以谁为基准」。 */
    static Inherited inherited(String classpath, Path baseDirectory) {
        List<String> skipped = new ArrayList<>();
        List<Path> entries = new ArrayList<>();
        for (String raw : classpath.split(File.pathSeparator, -1)) {
            if (raw.isBlank()) {
                continue;
            }
            if (raw.equals("*") || raw.endsWith("*")) {
                Path directory = resolve(baseDirectory, raw.substring(0, raw.length() - 1));
                List<Path> jars = wildcardJars(directory);
                if (jars.isEmpty()) {
                    skipped.add("wildcard-empty:" + directory);
                }
                entries.addAll(jars);
                continue;
            }
            Path entry = resolve(baseDirectory, raw);
            if (!Files.exists(entry)) {
                throw BootRefusal.refuse(BootCode.LIBRARY_JAR_MISSING,
                        "父进程 classpath 上的 " + raw + " 不存在（" + entry + "）");
            }
            entries.add(entry);
        }
        List<Path> listed = entries;
        return singleJar(entries)
                .flatMap(ParentClasspath::manifestClassPath)
                .map(fromManifest -> new Inherited(fromManifest, SOURCE_MANIFEST, List.copyOf(skipped)))
                .orElseGet(() -> new Inherited(List.copyOf(listed), SOURCE_PROPERTY, List.copyOf(skipped)));
    }

    private static Optional<Path> singleJar(List<Path> entries) {
        if (entries.size() != 1) {
            return Optional.empty();
        }
        Path only = entries.get(0);
        return Files.isRegularFile(only) ? Optional.of(only) : Optional.empty();
    }

    private static Path resolve(Path base, String raw) {
        Path path = Path.of(raw);
        return (path.isAbsolute() ? path : base.resolve(path)).normalize().toAbsolutePath();
    }

    private static List<Path> wildcardJars(Path directory) {
        if (!Files.isDirectory(directory)) {
            throw BootRefusal.refuse(BootCode.LIBRARY_JAR_MISSING,
                    "父 classpath 的通配条目指向 " + directory + "，那里不是目录（通配只在目录上成立）");
        }
        try (Stream<Path> listed = Files.list(directory)) {
            return listed
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .map(path -> path.toAbsolutePath().normalize())
                    .sorted()
                    .toList();
        } catch (IOException unreadable) {
            throw BootRefusal.refuse(BootCode.LIBRARY_JAR_MISSING,
                    "列不出父 classpath 通配目录 " + directory + " 里的 jar: " + unreadable.getMessage());
        }
    }

    /**
     * 入口 jar 清单里的 {@code Class-Path}：{@code Optional.empty()} 是**读到过清单、里面没有这条属性**
     * （读不到清单按 {@link BootCode#LIBRARY_JAR_MISSING} 拒绝），于是调用方分得清
     * 「这只 jar 不靠清单起」与「我们根本取不到那份信息」。
     *
     * <p>清单条目是相对 URL（按 jar 所在目录解析），不是文件系统路径；空格分隔。
     * 解析不到的一律拒绝：清单说有、磁盘上没有，那是产物坏了，不是可选件。
     */
    private static Optional<List<Path>> manifestClassPath(Path jar) {
        Optional<String> attribute;
        try (JarFile archive = new JarFile(jar.toFile())) {
            attribute = Optional.ofNullable(archive.getManifest())
                    .map(manifest -> manifest.getMainAttributes().getValue("Class-Path"));
        } catch (IOException unreadable) {
            throw BootRefusal.refuse(BootCode.LIBRARY_JAR_MISSING,
                    "读不了 " + jar + " 的清单: " + unreadable.getMessage());
        }
        return attribute.filter(declared -> !declared.isBlank())
                .map(declared -> declaredEntries(jar, declared));
    }

    private static List<Path> declaredEntries(Path jar, String declared) {
        Path directory = jar.getParent();
        URI base = directory.toUri();
        LinkedHashSet<Path> entries = new LinkedHashSet<>();
        for (String token : declared.trim().split("\\s+")) {
            if (token.isBlank()) {
                continue;
            }
            Path resolved = resolveDeclared(jar, base, token);
            if (!Files.exists(resolved)) {
                throw BootRefusal.refuse(BootCode.LIBRARY_JAR_MISSING,
                        jar + " 的清单 Class-Path 指向 " + token + "，磁盘上没有（" + resolved + "）");
            }
            entries.add(resolved);
        }
        return List.copyOf(entries);
    }

    private static Path resolveDeclared(Path jar, URI base, String token) {
        URI reference;
        try {
            reference = URI.create(token);
        } catch (IllegalArgumentException malformed) {
            throw BootRefusal.refuse(BootCode.LIBRARY_JAR_MISSING,
                    jar + " 的清单 Class-Path 条目不是合法 URL: " + token);
        }
        try {
            return Path.of(base.resolve(reference)).toAbsolutePath().normalize();
        } catch (IllegalArgumentException unusable) {
            throw BootRefusal.refuse(BootCode.LIBRARY_JAR_MISSING,
                    jar + " 的清单 Class-Path 条目解析不到文件路径: " + token + "（" + unusable.getMessage() + "）");
        }
    }
}
