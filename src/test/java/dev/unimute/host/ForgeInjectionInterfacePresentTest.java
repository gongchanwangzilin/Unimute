package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
     * <b>追平 {@link #MINIMUM_NAMED} 之后必须把这个常量删掉</b>，用例就变成「一个都不许少」的严格形态：
     * 那时缺口由 {@code named − present} 现算，恒为空，不需要也不允许再留一份清单。
     */
    private static final int PRESENT_RATCHET = 13;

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
