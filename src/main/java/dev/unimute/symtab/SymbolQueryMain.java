package dev.unimute.symtab;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 命令行入口：{@code SymbolQueryMain} —— 按上面四个问题查一份符号表。
 *
 * <pre>
 * SymbolQueryMain --versions                                 列出已覆盖的版本与它们的命名空间
 * SymbolQueryMain --facts 1.20.1                             这张表的规模与内容指纹
 * SymbolQueryMain --class net/minecraft/class_310 --version 1.20.1
 * SymbolQueryMain --class net/minecraft/class_310 --version 1.20.1 --origin
 * SymbolQueryMain --class net/minecraft/class_310 --member method_1551 '()V' --kind method --version 1.20.1 --origin
 * </pre>
 *
 * <p>判决行是 stdout 上一行；退出码 0 表示「回答了」，2 表示参数错，3 表示表本身读不出来（带码）。
 * 「表里没有」与「这份数据没覆盖这个版本」都是**回答**（退出码 0），但行首与码不同——
 * 脚本按行首聚合时不会把两者并成一栏。
 *
 * <p>默认从随包的 {@code /symtab/} 读（产品路）；{@code --dir} 换成目录，用于离线核查。
 */
public final class SymbolQueryMain {

    /** 表本身读不出来（带码的原文跟在后面）。 */
    private static final String UNREADABLE = "UNREADABLE";

    /** 参数写错了。 */
    private static final String BAD_ARGUMENT = "BADARGUMENT";

    private static final String USAGE = String.join(System.lineSeparator(),
            "用法：",
            "  SymbolQueryMain --versions",
            "  SymbolQueryMain --facts <version>",
            "  SymbolQueryMain --version <version> --class <internalName> [--origin]",
            "  SymbolQueryMain --version <version> --class <internalName> --member <name> <descriptor>",
            "                  [--kind method|field] [--origin]",
            "  可选：--dir <目录>  （从目录读，而不是随包资源）");

    private SymbolQueryMain() {}

    public static void main(String[] args) throws IOException {
        List<String> arguments = List.of(args);
        if (arguments.isEmpty()) {
            System.out.println(USAGE);
            System.exit(failWith(BAD_ARGUMENT, "没有参数：至少给一个查询（--versions / --facts / --class）", 2));
            return;
        }
        if (arguments.contains("--help")) {
            System.out.println(USAGE);
            return;
        }
        try {
            System.exit(run(arguments));
        } catch (SymbolLookup.UncheckedSymtab error) {
            System.exit(failWith(UNREADABLE, error.getMessage(), 3));
        } catch (IllegalArgumentException error) {
            System.exit(failWith(BAD_ARGUMENT, error.getMessage(), 2));
        }
    }

    /**
     * 唯一的失败汇：印一行「码 + 原文」，再给退出码。
     *
     * <p>名字是固定的（{@code failWith}）：静态检查只认这一类汇，别的名字等于「把异常静默处理掉」。
     * 表读不出来与参数写错用两个不同的行首，脚本按行首聚合时不会把两者并成一栏。
     */
    private static int failWith(String code, String detail, int exitCode) {
        System.out.println(code + " " + detail);
        return exitCode;
    }

    private static int run(List<String> arguments) throws IOException {
        String directory = value(arguments, "--dir");
        SymbolLookup lookup;
        try {
            lookup = directory == null
                    ? SymbolLookup.fromClasspath()
                    : SymbolLookup.fromDirectory(Path.of(directory));
        } catch (IOException error) {
            System.exit(failWith(UNREADABLE, error.getMessage(), 3));
            return 3;
        }

        if (arguments.contains("--versions")) {
            for (String version : lookup.versions()) {
                SymbolLookup.TableFacts facts = lookup.facts(version);
                System.out.println("VERSION " + version + " namespace=" + facts.namespace()
                        + " classes=" + facts.classes() + " members=" + facts.members()
                        + " aliases=" + facts.aliases() + " sha256=" + facts.contentSha256());
            }
            return 0;
        }
        if (arguments.contains("--facts")) {
            String version = value(arguments, "--facts");
            if (version == null) {
                System.out.println(BAD_ARGUMENT + " --facts 需要一个版本标识");
                return 2;
            }
            SymbolLookup.TableFacts facts = lookup.facts(version);
            System.out.println("FACTS version=" + facts.version() + " namespace=" + facts.namespace()
                    + " classes=" + facts.classes() + " members=" + facts.members()
                    + " aliases=" + facts.aliases() + " sha256=" + facts.contentSha256());
            return 0;
        }

        String version = value(arguments, "--version");
        String owner = value(arguments, "--class");
        if (version == null || owner == null) {
            System.out.println(BAD_ARGUMENT + " 需要 --version 与 --class（见 --help）");
            return 2;
        }
        boolean wantOrigin = arguments.contains("--origin");
        List<String> member = memberArguments(arguments);
        if (member.isEmpty()) {
            print(lookup.presenceOfClass(version, owner));
            if (wantOrigin) {
                print(lookup.originOfClass(version, owner));
            }
            return 0;
        }
        if (member.size() != 2) {
            System.out.println(BAD_ARGUMENT + " --member 需要「名字 + 描述符」两个参数，读到 " + member.size() + " 个");
            return 2;
        }
        SymbolKind kind = SymbolKind.parse(valueOr(arguments, "--kind", "method"));
        print(lookup.presenceOfMember(version, kind, owner, member.get(0), member.get(1)));
        if (wantOrigin) {
            print(lookup.originOfMember(version, kind, owner, member.get(0), member.get(1)));
        }
        return 0;
    }

    private static void print(SymbolLookup.Presence presence) {
        System.out.println(presence.status() + " version=" + presence.version() + " kind=" + presence.kind().wireName()
                + " symbol=" + render(presence.kind(), presence.owner(), presence.name(), presence.descriptor())
                + (presence.code().isEmpty() ? "" : " code=" + presence.code())
                + " detail=" + presence.detail());
    }

    private static void print(SymbolLookup.Origin origin) {
        System.out.println("ORIGIN " + origin.status() + " version=" + origin.version()
                + " symbol=" + render(origin.kind(), origin.owner(), origin.name(), origin.descriptor())
                + (origin.baselineVersion().isEmpty() ? "" : " baseline=" + origin.baselineVersion())
                + (origin.code().isEmpty() ? "" : " code=" + origin.code())
                + " detail=" + origin.detail());
    }

    private static String render(SymbolKind kind, String owner, String name, String descriptor) {
        return kind == SymbolKind.CLASS ? owner : owner + "." + name + descriptor;
    }

    /** {@code --member <name> <descriptor>}：按位置取紧跟其后的两个参数，缺一个就少一个。 */
    private static List<String> memberArguments(List<String> arguments) {
        int index = arguments.indexOf("--member");
        if (index < 0) {
            return List.of();
        }
        List<String> values = new ArrayList<>(2);
        for (int offset = index + 1; offset < arguments.size() && values.size() < 2; offset++) {
            String candidate = arguments.get(offset);
            if (candidate.startsWith("--")) {
                break;
            }
            values.add(candidate);
        }
        return List.copyOf(values);
    }

    private static String value(List<String> arguments, String name) {
        int index = arguments.indexOf(name);
        if (index < 0 || index + 1 >= arguments.size()) {
            return null;
        }
        return arguments.get(index + 1);
    }

    private static String valueOr(List<String> arguments, String name, String fallback) {
        String value = value(arguments, name);
        return value == null ? fallback : value;
    }
}
