package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 注入表点名要补的每个 {@code IForge*} 接口，垫片包里必须真的有这个类。
 *
 * <p><b>为什么这条是本族的真判据</b>：第十三轮真实启动死在
 * {@code java.lang.NoClassDefFoundError: net/minecraftforge/common/extensions/IForgeBlockState at
 * net.minecraft.class_2248.<init>}——注入表把 32 个 {@code IForge*} 挂到原版类上，我们只提供了 3 个。
 * 「编译过了」不说明任何事：那个类从来没被编进产物，直到某个原版类被加载才以 {@code HOST_CLASS_ABSENT}
 * 的形式出现，而报错点落在原版类的构造器里，读日志的人第一眼看不出是我们的账。
 *
 * <p><b>判据怎么算</b>：表里出现的每个 {@code net.minecraftforge.*IForge*} FQN，都用
 * {@code Class.forName(name, false, 垫片类加载器)} 在<b>不初始化</b>的前提下解析一次——不初始化是关键，
 * 否则解析成功与否会被静态初始化的副作用污染。缺口 = <b>注入表 − 已有类</b>，由这里现算，不写死名字清单：
 * 写死名字的清单会靠人肉维护，「落了类忘了删名字」与「漏了类删了名字」两种都会静默通过。
 *
 * <p><b>为什么是棘轮而不是常红</b>：这一族分十几笔落，硬红会让 main 的 CI 一直压在红上，而红一旦常驻就失去
 * 信号量（这棵树上已有 20 余条别的红，见整合分支的已知红清单）。所以判据是<b>只许增的计数</b>＋
 * <b>缺口逐条点名</b>：任何一个已落的接口退回去，计数掉到棘轮以下，用例立刻红并列出全部缺口。
 */
class ForgeInjectionInterfacePresentTest {

    private static final String TABLE = "dev/unimute/host/forge-interface-injection.tsv";

    /** 垫片面所在的两个包：注入表点名的接口都在这里，类名与文件名同名。 */
    private static final List<String> SHIM_PACKAGES =
            List.of("net.minecraftforge.common.extensions", "net.minecraftforge.client.extensions");

    /**
     * 表里至少要点名这么多 {@code IForge*}：少于这个数说明表被截断/读错，判据会「轻松通过」。
     * 依据：{@code forge-interface-injection.tsv} 去重后 41 个（{@code common.extensions} 32 +
     * {@code client.extensions} 9）。
     */
    private static final int MINIMUM_NAMED = 41;

    /**
     * 棘轮：今天注入表点名的 {@code IForge*} 里，能解析到多少个。
     *
     * <p><b>只许增，不许减。</b>减一个就是回归（某个已落的接口从垫片包里消失），用例会红并列出整个缺口。
     * <b>抬升与落类同批</b>：每落一批接口就在同一个 PR 里把它抬到新的 {@code present}，不许留到下一笔——
     * 留到下一笔的那段时间里，这一段就没有判据。<b>追平 {@link #MINIMUM_NAMED} 之后必须把这个常量删掉</b>，
     * 用例就变成「一个都不许少」的严格形态：那时缺口由 {@code named − present} 现算，恒为空，
     * 不需要也不允许再留一份清单。
     *
     * <p><b>这个数必须等于当刻真实的 {@code present}，不是「不小于」。</b>下面的断言是 {@code present >= 常量}，
     * 所以常量只要比真实值小，掉下去的类就不触发这条用例——那等于这一格从设下的那天起就没生效过
     * （本项目已经栽过一次同形的「判据从上线起永远查到空」）。抬升前先数树里实际有几个文件，
     * 本批是 28（两条合并后） + 2 = 30。
     */
    private static final int PRESENT_RATCHET = 31;

    @Test
    void everyIForgeInterfaceNamedByTheInjectionTableIsInTheShimPackage() throws IOException {
        Set<String> named = namedInterfaces();
        assertTrue(named.size() >= MINIMUM_NAMED,
                "注入表里只读到 " + named.size() + " 个 IForge*，少于下限 " + MINIMUM_NAMED
                        + " —— 先核表本身（是不是被截断/换了路径），这条判据不能靠读空表通过");

        Set<String> absent = missing(named);
        int present = named.size() - absent.size();
        assertTrue(present >= PRESENT_RATCHET,
                "注入表点名 " + named.size() + " 个 IForge*，今天只解析到 " + present + " 个"
                        + "（棘轮 " + PRESENT_RATCHET + "，掉下去就是回归）。"
                        + "\n  缺口（注入表 − 已有类，现算）：" + String.join(", ", absent));
    }

    /**
     * 树里存在的垫片类文件 ⇒ 必须能被解析到。**无基线、无棘轮、无豁免。**
     *
     * <p>这与计数棘轮合起来才闭合：文件被删掉时两边同时消失（棘轮管那一段）；文件在却解析不到时这里硬红
     * （这条管这一段）。棘轮只看数量，**集合被换掉而数量不变它看不出来**——这条看得出来。
     *
     * <p>它还挡一类将来才会痛的形态：类<b>编译过了、加载期却炸</b>（缺依赖、{@code VerifyError}、
     * {@code IncompatibleClassChangeError}）。那种红不会在 javac 出现，只会在真实制品第一次调到它时出现，
     * 而那时症状落在模组或原版类的构造器里。扫描面是 {@code net/minecraftforge/{common,client}/extensions}
     * 下的每个 {@code *.java}，同名 FQN 逐个 {@code Class.forName}。
     */
    @Test
    void everyShimSourceInTheExtensionPackagesResolves() throws IOException {
        Path root = sourceRoot();
        List<String> offenders = new ArrayList<>();
        int scanned = 0;
        for (String pkg : SHIM_PACKAGES) {
            Path dir = root.resolve(pkg.replace('.', '/'));
            assertTrue(Files.isDirectory(dir),
                    "垫片包目录不存在：" + dir + " —— 判据不能靠「扫不到」当作通过");
            List<Path> sources;
            try (Stream<Path> files = Files.list(dir)) {
                sources = files.filter(file -> file.toString().endsWith(".java")).sorted().toList();
            }
            for (Path file : sources) {
                String simple = file.getFileName().toString().substring(0, file.getFileName().toString().length() - 5);
                String fqn = pkg + "." + simple;
                scanned++;
                try {
                    Class.forName(fqn, false, shimLoader());
                } catch (ClassNotFoundException | LinkageError absent) {
                    offenders.add(fqn + " → " + absent);
                }
            }
        }
        assertTrue(scanned > 0, "一个垫片源文件都没扫到：这条用例没验到东西");
        assertTrue(offenders.isEmpty(), "垫片源文件存在却解析不到：\n  " + String.join("\n  ", offenders));
    }

    /** 源树根 {@code src/main/java}：从工作目录往上找，找不到就明确失败（不许当成「没有垫片」而通过）。 */
    private static Path sourceRoot() {
        for (Path candidate = Path.of("").toAbsolutePath(); candidate != null; candidate = candidate.getParent()) {
            Path root = candidate.resolve("src").resolve("main").resolve("java");
            if (Files.isDirectory(root)) {
                return root;
            }
        }
        throw new IllegalStateException(
                "找不到 src/main/java（工作目录 " + Path.of("").toAbsolutePath()
                        + "）：判据的基准不明，不能把「扫不到」当成通过");
    }

    /**
     * 换一个角度看同一份数据：能解析到的那些必须真的是<b>接口</b>，而且条数要和缺口算得出来的一致。
     *
     * <p>只做前一条时，一个被解析成 class（例如测试路径上的同名工具类）的名字会静默算作「有」——
     * 那条判据就只剩一个方向了。
     */
    @Test
    void resolvedInterfacesAreInterfaces() throws IOException {
        Set<String> named = namedInterfaces();
        List<String> offenders = new ArrayList<>();
        int resolved = 0;
        for (String name : named) {
            Class<?> type;
            try {
                type = Class.forName(name, false, shimLoader());
            } catch (ClassNotFoundException | LinkageError absent) {
                continue;
            }
            resolved++;
            if (!type.isInterface()) {
                offenders.add(name + " 不是接口（" + type + "）");
            }
        }
        assertEquals(named.size() - missing(named).size(), resolved,
                "两次解析的条数对不上：解析成功的数与「总数 − 缺口」必须相等");
        assertTrue(offenders.isEmpty(), "解析到的不是接口：\n  " + String.join("\n  ", offenders));
    }

    private static Set<String> missing(Set<String> names) {
        Set<String> absent = new TreeSet<>();
        for (String name : names) {
            try {
                Class.forName(name, false, shimLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                absent.add(name);
            }
        }
        return absent;
    }

    private static ClassLoader shimLoader() {
        ClassLoader loader = ForgeInjectionInterfacePresentTest.class.getClassLoader();
        return loader == null ? ClassLoader.getSystemClassLoader() : loader;
    }

    private static Set<String> namedInterfaces() throws IOException {
        InputStream stream = ForgeInjectionInterfacePresentTest.class.getClassLoader().getResourceAsStream(TABLE);
        if (stream == null) {
            throw new IOException("注入表不在类路径上：" + TABLE);
        }
        Set<String> names = new LinkedHashSet<>();
        Pattern forge = Pattern.compile("net\\.minecraftforge\\.[A-Za-z0-9_.$]*IForge[A-Za-z0-9_$]*");
        try (BufferedReader reader =
                new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("#")) {
                    continue;
                }
                Matcher matcher = forge.matcher(line);
                while (matcher.find()) {
                    names.add(matcher.group());
                }
            }
        }
        return names;
    }
}
