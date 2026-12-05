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
 * 「编译过了」不说明任何事：那个类从来没被编进产物，直到某个原版类被加载才以
 * {@code HOST_CLASS_ABSENT} 的形式出现，而报错点落在原版类的构造器里，读日志的人第一眼看不出是我们的账。
 *
 * <p><b>判据怎么算</b>：表里出现的每个 {@code net.minecraftforge.*IForge*} FQN，都用
 * {@code Class.forName(name, false, 垫片类加载器)} 在<b>不初始化</b>的前提下解析一次——
 * 不初始化是关键，否则解析成功与否会被静态初始化的副作用污染。凡是解析不到的，连同异常类型一起点名。
 *
 * <p><b>为什么不写成「永远红」</b>：这一族是 12 个 PR 分批落的，硬红会把 main 的 CI 一直压在红上，
 * 那会让「红」失去信号量（已知红清单那条规矩的由来）。所以缺失集合落成一张<b>显式基线</b>：
 * <ul>
 *   <li>基线之外少一个（回归）→ 红；</li>
 *   <li>基线之内并没有少（清单过期，说明这一类已经落了却忘了删名字）→ 也红；</li>
 *   <li>基线删空之后，这条闸门就是「一个都不许少」的严格形态，不需要再改判据。</li>
 * </ul>
 * 两个方向都判，是因为只有一面的判据通常是从没触发过的那一面。
 */
class ForgeInjectionInterfacePresentTest {

    private static final String TABLE = "dev/unimute/host/forge-interface-injection.tsv";

    /** 本族（{@code net.minecraftforge.common.extensions}）还没落的接口：每落一个就从这里删一行。 */
    private static final Set<String> KNOWN_ABSENT_FAMILY = new TreeSet<>(List.of(
            "net.minecraftforge.common.extensions.IForgeAbstractMinecart",
            "net.minecraftforge.common.extensions.IForgeAdvancementBuilder",
            "net.minecraftforge.common.extensions.IForgeBaseRailBlock",
            "net.minecraftforge.common.extensions.IForgeBlockEntity",
            "net.minecraftforge.common.extensions.IForgeBlockGetter",
            "net.minecraftforge.common.extensions.IForgeBoat",
            "net.minecraftforge.common.extensions.IForgeBucketPickup",
            "net.minecraftforge.common.extensions.IForgeCommandSourceStack",
            "net.minecraftforge.common.extensions.IForgeDispensibleContainerItem",
            "net.minecraftforge.common.extensions.IForgeEnchantment",
            "net.minecraftforge.common.extensions.IForgeEntity",
            "net.minecraftforge.common.extensions.IForgeFluid",
            "net.minecraftforge.common.extensions.IForgeFluidState",
            "net.minecraftforge.common.extensions.IForgeFriendlyByteBuf",
            "net.minecraftforge.common.extensions.IForgeHolderSet",
            "net.minecraftforge.common.extensions.IForgeIntrinsicHolderTagAppender",
            "net.minecraftforge.common.extensions.IForgeLevel",
            "net.minecraftforge.common.extensions.IForgeLevelSummary",
            "net.minecraftforge.common.extensions.IForgeLivingEntity",
            "net.minecraftforge.common.extensions.IForgeMobEffect",
            "net.minecraftforge.common.extensions.IForgeMobEffectInstance",
            "net.minecraftforge.common.extensions.IForgePackResources",
            "net.minecraftforge.common.extensions.IForgePlayer",
            "net.minecraftforge.common.extensions.IForgePotion",
            "net.minecraftforge.common.extensions.IForgeRawTagBuilder",
            "net.minecraftforge.common.extensions.IForgeRecipeSerializer",
            "net.minecraftforge.common.extensions.IForgeTagAppender"));

    /** 表里同一批点名、但归客户端那一族（{@code net.minecraftforge.client.extensions}）的接口。 */
    private static final Set<String> KNOWN_ABSENT_CLIENT = new TreeSet<>(List.of(
            "net.minecraftforge.client.extensions.IForgeModelBaker"));

    /**
     * 表里至少要点名这么多 {@code IForge*}：少于这个数说明表被截断/读错，判据会「轻松通过」。
     * 依据：{@code forge-interface-injection.tsv} 去重后 41 个 {@code IForge*}（本族 32 + 客户端 9）。
     */
    private static final int MINIMUM_NAMED = 41;

    @Test
    void everyIForgeInterfaceNamedByTheInjectionTableIsInTheShimPackage() throws IOException {
        Set<String> named = namedInterfaces();
        assertTrue(named.size() >= MINIMUM_NAMED,
                "注入表里只读到 " + named.size() + " 个 IForge*，少于下限 " + MINIMUM_NAMED
                        + " —— 先核表本身（是不是被截断/换了路径），这条判据不能靠读空表通过");

        List<String> family = new ArrayList<>();
        List<String> client = new ArrayList<>();
        for (String name : named) {
            if (name.startsWith("net.minecraftforge.common.extensions.")) {
                family.add(name);
            } else {
                client.add(name);
            }
        }

        assertEquals(KNOWN_ABSENT_FAMILY, missing(family), missingMessage(
                "本族 net.minecraftforge.common.extensions", KNOWN_ABSENT_FAMILY, missing(family)));
        assertEquals(KNOWN_ABSENT_CLIENT, missing(client), missingMessage(
                "客户端族 net.minecraftforge.client.extensions", KNOWN_ABSENT_CLIENT, missing(client)));
    }

    /**
     * 基线之外的那些必须真的解析成<b>接口</b>，而且解析到的条数要与基线算得出来的数一致。
     *
     * <p>换一个角度看同一份数据：前一条判「缺的集合对不对」，这条判「有的那些是什么」。
     * 只做前一条时，一个被解析成 class（例如同名工具类）的名字会静默算作「有」——那条判据就只剩一个方向了。
     * 解析成功后不做初始化（{@code initialize=false}），静态块的副作用不参与判定。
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
        Set<String> knownAbsent = new TreeSet<>(KNOWN_ABSENT_FAMILY);
        knownAbsent.addAll(KNOWN_ABSENT_CLIENT);
        assertEquals(named.size() - knownAbsent.size(), resolved,
                "解析到的条数与基线对不上：表里 " + named.size() + " 个，基线声明缺 " + knownAbsent.size() + " 个");
        assertTrue(offenders.isEmpty(), "解析到的不是接口：\n  " + String.join("\n  ", offenders));
    }

    private static String missingMessage(String family, Set<String> baseline, Set<String> actual) {
        Set<String> regressed = new TreeSet<>(actual);
        regressed.removeAll(baseline);
        Set<String> stale = new TreeSet<>(baseline);
        stale.removeAll(actual);
        StringBuilder message = new StringBuilder();
        message.append(family).append("：缺的接口与基线不一致。");
        if (!regressed.isEmpty()) {
            message.append("\n  基线外新缺（回归）：").append(String.join(", ", regressed));
        }
        if (!stale.isEmpty()) {
            message.append("\n  基线里多余（已落地却忘了删名字）：").append(String.join(", ", stale));
        }
        message.append("\n  实际缺(").append(actual.size()).append(")：").append(String.join(", ", actual));
        return message.toString();
    }

    private static Set<String> missing(List<String> names) {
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
