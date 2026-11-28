package dev.unimute.decision;

import dev.unimute.contract.ClauseRegistry;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 拒绝记录的修正指令只能引用本目录中的命令 id，因此“可执行的修正指令”不是形容词，
 * 而是一次真实存在的命令查找。
 */
public final class CommandCatalog {

    private static final String CATALOG_PATH = "contracts/verification-commands.json";

    private final Map<String, Command> byId;

    private CommandCatalog(List<Command> commands) {
        Map<String, Command> map = new LinkedHashMap<>();
        for (Command command : commands) {
            if (map.put(command.id(), command) != null) {
                throw new IllegalStateException("验证命令 id 重复: " + command.id());
            }
        }
        if (map.isEmpty()) {
            throw new IllegalStateException("验证命令目录为空");
        }
        this.byId = Map.copyOf(map);
    }

    public record Command(String id, String task, String run, String expects) {}

    public static CommandCatalog forRepository(Path repositoryRoot) {
        Path file = repositoryRoot.resolve(CATALOG_PATH);
        try {
            CatalogFile parsed = new com.fasterxml.jackson.databind.ObjectMapper()
                    .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                    .readValue(Files.readString(file), CatalogFile.class);
            return new CommandCatalog(parsed.commands());
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取验证命令目录: " + file, e);
        }
    }

    public static CommandCatalog getInstance() {
        return forRepository(ClauseRegistry.resolveRepositoryRoot());
    }

    public boolean contains(String id) {
        return byId.containsKey(id);
    }

    public Command require(String id) {
        Command command = byId.get(id);
        if (command == null) {
            throw new IllegalArgumentException("引用了不存在的验证命令 id: " + id + "（已知: " + byId.keySet() + "）");
        }
        return command;
    }

    public List<Command> commands() {
        return List.copyOf(byId.values());
    }

    private record CatalogFile(String catalogVersion, List<Command> commands) {}
}
