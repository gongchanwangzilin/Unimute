package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 消费方自证：别名表真的被查到路上了吗。
 *
 * <p>判据是「读者看到的变化」，不是产物自己的统计行：同一批查询在四种索引上各跑一次——
 * 只按字面名、加别名表、加投影、两者都加——才知道每一步各换回来多少。只贴
 * {@code type.alias.rows=1421} 不算证据，那是写方的自述。
 *
 * <p>三条对照缺一不可：
 * <ol>
 *   <li><b>真名优先</b>：条目键（intermediary 写法）在四种索引上都命中，且答的是它自己；</li>
 *   <li><b>别名/投影各自能换回名字</b>：同一条 mojmap 写法在哪一步开始命中，必须能指名道姓；</li>
 *   <li><b>表外仍不命中</b>：编一个不存在的类名，四种索引都不命中——防止「什么都能查到」这种假绿。</li>
 * </ol>
 *
 * <p>另外做一次全量对账：索引里每个条目键，投影能给出 mojmap 写法、而别名表没有这一行的，计
 * {@code projection.only}。它回答的是「这张表比索引自己能证明的少了多少」，也就是别名表到底是不是
 * 投影的替代品（不是）。
 *
 * <p>用法：{@code TypeAliasLookupMain <索引 jar> <mojmap 映射> <intermediary tiny> <srg tsrg>}
 */
public final class TypeAliasLookupMain {

    private TypeAliasLookupMain() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 4) {
            System.err.println("REFUSED/USAGE: 需要 4 个参数 —— 用法: TypeAliasLookupMain"
                    + " <索引 jar> <mojmap 映射> <intermediary tiny> <srg tsrg>");
            System.exit(2);
            return;
        }
        Path indexJar = Path.of(args[0]);
        HostClassIndex plain = HostClassIndex.ofJar(indexJar);
        HostMemberProjection projection =
                HostMemberProjection.fromMappings(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
        HostTypeAliases aliases = HostTypeAliases.ofJar(indexJar);
        HostClassIndex.AliasOutcome aliasOnly = plain.answeringWithAudit(aliases);
        HostClassIndex projected = plain.answering(projection);
        HostClassIndex.AliasOutcome both = projected.answeringWithAudit(aliases);

        System.out.println("jar=" + indexJar);
        System.out.println("index.classes=" + plain.classCount());
        System.out.println(aliases.describe());
        System.out.println("tsv.only " + aliasOnly.describe());
        System.out.println("projected+tsv " + both.describe());

        Map<String, String> literalQueries = new LinkedHashMap<>();
        literalQueries.put("net.minecraft.class_7833", "net.minecraft.class_7833");
        literalQueries.put("net.minecraft.class_4590", "net.minecraft.class_4590");
        Map<String, String> aliasQueries = new LinkedHashMap<>();
        aliasQueries.put("com.mojang.math.Transformation", "net.minecraft.class_4590");
        aliasQueries.put("com.mojang.math.Axis", "net.minecraft.class_7833");
        Map<String, String> absentQueries = new LinkedHashMap<>();
        absentQueries.put("com.mojang.math.NotARealClass", "com.mojang.math.NotARealClass");

        int literalOk = report("literal", literalQueries, plain, aliasOnly.index(), projected, both.index());
        int aliasOk = report("alias", aliasQueries, plain, aliasOnly.index(), projected, both.index());
        int absentOk = report("absent", absentQueries, plain, aliasOnly.index(), projected, both.index());

        int poolspellings = 0;
        int projectionOnly = 0;
        int oldTableOnly = 0;
        int identical = 0;
        for (String canonical : plain.classNames()) {
            Map<String, String> spellings = projection.namespaceSpellings(canonical.replace('.', '/'));
            String mojmap = spellings.get(HostMemberProjection.MOJMAP);
            if (mojmap == null || mojmap.equals(canonical)) {
                identical++;
                continue;
            }
            if (!aliases.mojmap().containsKey(mojmap.replace('.', '/'))) {
                oldTableOnly++;
            }
            poolspellings++;
            if (!aliases.nameIndex().containsKey(mojmap.replace('.', '/'))
                    && !aliases.mojmap().containsKey(mojmap.replace('.', '/'))) {
                projectionOnly++;
            }
        }
        System.out.println("projection.mojmap.spellings=" + poolspellings
                + " nameIndex.missing=" + projectionOnly
                + " oldTable.missing=" + oldTableOnly
                + " identity.or.none=" + identical
                + " nameIndex.rows=" + aliases.nameIndex().size()
                + " oldTable.rows=" + aliases.mojmap().size());

        // 第五段：产品入口自己接没接上名字表。判据是「同一个 mojmap 写法经过 fromHostJar 后能不能查到」，
        // 不是「表里有几行」——表有行而入口没接，等于没做。
        JarInjectionTargetRegistry wired = JarInjectionTargetRegistry.fromHostJar(indexJar);
        String wiredAxis = wired.index().canonicalName("com.mojang.math.Axis");
        System.out.println("registry.fromHostJar axis=" + wiredAxis
                + " audit=" + wired.aliasAudit().orElse("none"));

        Path scratch = Files.createTempFile("unimute-alias-control", ".tsv");
        try {
            Files.writeString(scratch,
                    "net/minecraft/class_7833\tcom/mojmap/does-not-exist\n"
                            + "dev/example/NoSuchTarget\tdev/example/AlsoNoSuchTarget\n",
                    StandardCharsets.UTF_8);
            HostClassIndex.AliasOutcome control = plain.answeringWithAudit(HostTypeAliases.ofMojmapTsv(scratch));
            boolean classKeyNotShadowed = control.index().canonicalName("net.minecraft.class_7833")
                    .equals("net.minecraft.class_7833");
            boolean unknownStillMissing = !control.index().declaresClass("dev.example.NoSuchTarget");
            boolean targetAbsentCounted = control.targetAbsent() == 2;
            System.out.println("control literal-key-not-shadowed=" + classKeyNotShadowed
                    + " unknown-target-still-missing=" + unknownStillMissing
                    + " target.absent=" + control.targetAbsent());
            System.out.println("literal=" + literalOk + "/" + literalQueries.size()
                    + " alias=" + aliasOk + "/" + aliasQueries.size()
                    + " absent=" + absentOk + "/" + absentQueries.size()
                    + " control=" + (classKeyNotShadowed && unknownStillMissing && targetAbsentCounted));
        } finally {
            Files.deleteIfExists(scratch);
        }
    }

    /**
     * 一条查询在四种索引上的结果。判定规则按行的类别：{@code alias} 行只要求「有一步开始命中」，
     * 具体是哪一步写在同一行里；把「别名表单独够不够」与「投影够不够」混成一个布尔，就分不清
     * 两种修复各值多少。
     */
    private static int report(
            String kind,
            Map<String, String> queries,
            HostClassIndex plain,
            HostClassIndex aliasOnly,
            HostClassIndex projected,
            HostClassIndex both) {
        int ok = 0;
        for (Map.Entry<String, String> query : queries.entrySet()) {
            String literal = plain.canonicalName(query.getKey());
            String viaTsv = aliasOnly.canonicalName(query.getKey());
            String viaProjection = projected.canonicalName(query.getKey());
            String viaBoth = both.canonicalName(query.getKey());
            boolean good = switch (kind) {
                case "literal" -> plain.declaresClass(query.getKey())
                        && viaTsv.equals(literal)
                        && viaProjection.equals(literal)
                        && viaBoth.equals(literal);
                case "absent" -> !plain.declaresClass(query.getKey())
                        && !aliasOnly.declaresClass(query.getKey())
                        && !projected.declaresClass(query.getKey())
                        && !both.declaresClass(query.getKey())
                        && viaBoth.equals(query.getValue());
                default -> viaBoth.equals(query.getValue())
                        && (!plain.declaresClass(query.getKey())
                                || literal.equals(query.getValue()));
            };
            if (good) {
                ok++;
            }
            System.out.println(kind + " " + (good ? "OK " : "FAIL ") + query.getKey()
                    + " literal=" + literal
                    + " tsv=" + viaTsv
                    + " projection=" + viaProjection
                    + " both=" + viaBoth);
        }
        return ok;
    }
}
