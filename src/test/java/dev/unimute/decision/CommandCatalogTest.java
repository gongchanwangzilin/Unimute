package dev.unimute.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.contract.ClauseRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * verification-commands.json 自述说「每个 id 的 run 必须指向本仓库真实存在的 Gradle 任务，测试会做交叉校验」——
 * 这条自述以前没有执行器（代码只检查 commandId 是否在目录里）。这里把交叉校验做出来：目录里的每个
 * {@code task} 必须真的在 {@code build.gradle} 里注册。
 */
class CommandCatalogTest {

    private static final Pattern REGISTERED_TASK =
            Pattern.compile("tasks\\.(?:register|named)\\(\\s*'([A-Za-z0-9_.:-]+)'");

    @Test
    void everyCatalogTaskIsRegisteredInTheBuild() throws IOException {
        Path root = ClauseRegistry.resolveRepositoryRoot();
        Set<String> registered = registeredTasks(root.resolve("build.gradle"));
        CommandCatalog catalog = CommandCatalog.forRepository(root);

        List<String> missing = catalog.commands().stream()
                .map(CommandCatalog.Command::task)
                .filter(task -> !registered.contains(task))
                .toList();

        assertEquals(List.of(), missing, () -> "目录里的命令指向了 build.gradle 中并不存在的任务: " + missing
                + "（已注册: " + registered + "）");
    }

    @Test
    void everyCatalogCommandRunsAGradleInvocableTask() throws IOException {
        Path root = ClauseRegistry.resolveRepositoryRoot();
        Set<String> registered = registeredTasks(root.resolve("build.gradle"));
        assertTrue(registered.contains("test") && registered.contains("check"),
                "test / check 必须是已注册任务，否则目录里的默认命令不可执行: " + registered);
        for (CommandCatalog.Command command : CommandCatalog.forRepository(root).commands()) {
            assertTrue(command.run().startsWith("./gradlew "),
                    "命令的 run 必须以 ./gradlew 开头，否则不是本仓库可执行命令: " + command.run());
        }
    }

    private static Set<String> registeredTasks(Path buildFile) throws IOException {
        String text = Files.readString(buildFile, StandardCharsets.UTF_8);
        Set<String> tasks = new LinkedHashSet<>();
        Matcher matcher = REGISTERED_TASK.matcher(text);
        while (matcher.find()) {
            tasks.add(matcher.group(1));
        }
        return tasks;
    }
}
