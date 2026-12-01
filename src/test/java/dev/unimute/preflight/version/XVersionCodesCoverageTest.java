package dev.unimute.preflight.version;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「登记一个码就要有产出点」的可执行版本：把 {@link XVersionCodes} 里的每一个码都在一条真实路径上跑出来。
 *
 * <p>为什么需要这条用例：这个仓库反复出现「码表里有、产品从没抛过」与「抛了但没登记」两种形态，两者按码聚合时
 * 都变成同一个后果——报表对不上。人工核对会漏，因为它只在有人翻码表时发生。这里把对账变成一次断言：
 * 产出点少一个，这条用例就红，并且失败消息会点名是哪个码。
 *
 * <p>另一条同时被钉住的性质：**中止不等于判定失败**。表/版本/制品读不出来时，产出的是 {@code XV_ABORT}
 * 一族码，且没有任何「不存在」的结论被写下——没有表就没有否定。
 */
class XVersionCodesCoverageTest {

    private static final Pattern CODE =
            Pattern.compile("\\bXV_[A-Z][A-Z0-9_]*\\b");
    private static final String HOST = "net/minecraft/class_310";
    private static final Path STUB = Path.of("src/test/resources/version-tables/stub");

    @TempDir
    Path temp;

    @Test
    void everyRegisteredCodeHasAnEmitter() throws IOException {
        Set<String> emitted = new TreeSet<>();

        Path calls = FixtureJars.jar(temp.resolve("jars"), "calls.jar", Map.of("com/example/Calls",
                FixtureJars.spec("com/example/Calls")
                        .call("run", new FixtureJars.Call(HOST, "method_1550", "()V")).bytes()));
        Path missingMember = FixtureJars.jar(temp.resolve("jars"), "missing-member.jar", Map.of("com/example/Calls",
                FixtureJars.spec("com/example/Calls")
                        .call("run", new FixtureJars.Call(HOST, "method_7777", "()V")).bytes()));
        Path missingClass = FixtureJars.jar(temp.resolve("jars"), "missing-class.jar", Map.of("com/example/Calls",
                FixtureJars.spec("com/example/Calls").superName("net/minecraft/class_DEAD").bytes()));
        Path overrider = FixtureJars.jar(temp.resolve("jars"), "overrider.jar", Map.of("com/example/Plain",
                FixtureJars.spec("com/example/Plain").superName(HOST).override("method_1550", "()V").bytes()));
        Path mixin = FixtureJars.jar(temp.resolve("jars"), "mixin.jar", Map.of("com/example/Mixin",
                FixtureJars.spec("com/example/Mixin").mixins(HOST).inject("hook", "method_1550()V").bytes()));
        Path ghost = FixtureJars.jar(temp.resolve("jars"), "ghost.jar", Map.of("com/example/Ghost",
                FixtureJars.spec("com/example/Ghost").mixins("net/minecraft/class_DEAD").inject("hook", "method_1550()V")
                        .bytes()));
        Path shadow = FixtureJars.jar(temp.resolve("jars"), "shadow.jar", Map.of("com/example/Shadowed",
                FixtureJars.spec("com/example/Shadowed").mixins(HOST).shadowField("field_9999", "I").bytes()));
        Path other = FixtureJars.jar(temp.resolve("jars"), "other.jar", Map.of("com/example/Calls",
                FixtureJars.spec("com/example/Calls")
                        .call("run", new FixtureJars.Call("com/other/Thing", "doIt", "()V")).bytes()));
        Path halfChecked = FixtureJars.jar(temp.resolve("jars"), "half-checked.jar", Map.of("com/example/Half",
                FixtureJars.spec("com/example/Half")
                        .call("run", new FixtureJars.Call(HOST, "method_1550", "()V"))
                        .call("alsoRun", new FixtureJars.Call("com/example/lib/Named", "doIt", "()V")).bytes()));
        Path halfModifies = FixtureJars.jar(temp.resolve("jars"), "half-modifies.jar", Map.of(
                "com/example/Plain", FixtureJars.spec("com/example/Plain").superName(HOST).override("custom", "()V").bytes(),
                "com/example/OnNamed", FixtureJars.spec("com/example/OnNamed")
                        .superName("com/example/lib/Named").override("doIt", "()V").bytes()));
        Path halfTargets = FixtureJars.jar(temp.resolve("jars"), "half-targets.jar", Map.of("com/example/NamedMixin",
                FixtureJars.spec("com/example/NamedMixin")
                        .mixins(HOST)
                        .inject("hook", "method_1550()V")
                        .inject("alsoHook", "Lcom/example/lib/Named;doIt()V").bytes()));
        Path broken = temp.resolve("broken.jar");
        Files.writeString(broken, "not a zip");

        Path uncovered = temp.resolve("tables-uncovered");
        TestTables.single(uncovered, "1.20.1", List.of(TestTables.Row.type(HOST)), "net/minecraft/");
        Path noCoverage = temp.resolve("tables-no-coverage");
        TestTables.single(noCoverage, "1.20.1", List.of(TestTables.Row.type(HOST)));
        Path corrupt = temp.resolve("tables-corrupt");
        TestTables.single(corrupt, "1.20.1", List.of(TestTables.Row.type(HOST)), "net/minecraft/");
        TestTables.corruptFirstSha(corrupt);

        emitted.addAll(runWithTables(STUB, "--artifact", calls.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", missingMember.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", missingClass.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", overrider.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", mixin.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", ghost.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", shadow.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", calls.toString(), "--target", "1.21.1"));
        emitted.addAll(runWithTables(uncovered, "--artifact", other.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", calls.toString(), "--target", "1.21.9"));
        emitted.addAll(runWithTables(noCoverage, "--artifact", calls.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(corrupt, "--artifact", calls.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", broken.toString(), "--target", "1.20.1"));
        emitted.addAll(runRaw("--artifact", calls.toString(), "--target", "1.20.1",
                "--namespace", "mojmap", "--tables", STUB.toString()));
        emitted.addAll(runWithTables(STUB, "--artifact", halfChecked.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", halfModifies.toString(), "--target", "1.20.1"));
        emitted.addAll(runWithTables(STUB, "--artifact", halfTargets.toString(), "--target", "1.20.1"));

        assertEquals(new TreeSet<>(XVersionCodes.all()), emitted,
                "码表与产出点对不上：缺的是 " + difference(new TreeSet<>(XVersionCodes.all()), emitted)
                        + "，多出来的是 " + difference(emitted, new TreeSet<>(XVersionCodes.all())));
    }

    private Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> copy = new TreeSet<>(left);
        copy.removeAll(right);
        return copy;
    }

    /** 原样跑一次（命名空间由调用方给）：用来产出「制品的写法与表不是同一套」这一族的码。 */
    private Set<String> runRaw(String... args) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Set<String> codes = new LinkedHashSet<>();
        try {
            System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
            XVersionMain.run(args);
        } finally {
            System.setOut(original);
        }
        Matcher matcher = CODE.matcher(buffer.toString(StandardCharsets.UTF_8));
        while (matcher.find()) {
            codes.add(matcher.group());
        }
        return codes;
    }

    private Set<String> runWithTables(Path tables, String... arguments) {
        String[] args = new String[arguments.length + 4];
        System.arraycopy(arguments, 0, args, 0, arguments.length);
        args[arguments.length] = "--namespace";
        args[arguments.length + 1] = "intermediary";
        args[arguments.length + 2] = "--tables";
        args[arguments.length + 3] = tables.toString();
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Set<String> codes = new LinkedHashSet<>();
        try {
            System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
            XVersionMain.run(args);
        } finally {
            System.setOut(original);
        }
        Matcher matcher = CODE.matcher(buffer.toString(StandardCharsets.UTF_8));
        while (matcher.find()) {
            codes.add(matcher.group());
        }
        return codes;
    }
}
