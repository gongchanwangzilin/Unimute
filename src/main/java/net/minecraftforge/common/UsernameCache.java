package net.minecraftforge.common;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.BufferedReader;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraftforge.fml.loading.FMLPaths;

/**
 * 「UUID → 最后一次见到的玩家名」缓存（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类；
 * 三个公开方法与 {@code save}/{@code load} 的落盘格式按 {@code javap -p -c} 对齐）。
 *
 * <p>落盘文件是 {@code <gameDir>/usernamecache.json}，内容是 {@code {uuid: name}} 的漂亮 JSON（上游
 * {@code saveFile = FMLLoader.getGamePath().resolve("usernamecache.json")}、{@code gson.setPrettyPrinting()}）。
 * 读的时候两份失败形态也照抄：**JSON 坏了就删文件并清空表**，IO 读不出来就只清空表——
 * 两者的区别是「文件还有救吗」，删掉一份坏 JSON 比每次启动都失败更符合上游意图。
 *
 * upstream: Forge 1.20.1-47.4.28 {@code net.minecraftforge.common.UsernameCache}（{@code save()} 与
 * {@code load()} 的两处失败形态上游就是「记一行日志后继续」：坏 JSON 删文件并清空表、IO 读不出只清空表。
 * 上游用 log4j 打这两行，我们没有 log4j 所以用 {@code System.out}；除日志载体外行为一致，不向上抛——
 * 抛出去会让一次写盘失败变成整个加载期失败，那不是上游语义）。
 *
 * <p><b>与上游的形态差异</b>：上游 {@code save()} 起一个后台线程写盘（避免卡住服务端 tick），我们同步写。
 * 对调用方可见的差别只有「写盘发生在返回之前」，而这一点在我们的加载期反而是更好的性质
 * （不会在 JVM 退出时丢掉最后一次写）。写在明面上，因为它确实不是逐字节一致。
 *
 * <p><b>未实现</b>：无（上游这个类的成员就这些）。
 */
public final class UsernameCache {

    private static Map<UUID, String> map = new HashMap<>();
    /**
     * 缓存文件路径。**不许在静态初始化里取**：{@code FMLPaths.GAMEDIR} 读的是宿主登记的启动目录，
     * 加载期绑定之前调用会抛 {@code IllegalStateException}，而静态字段初始化抛异常会让整个类不可用
     * （{@code NoClassDefFoundError} 之后连 {@code getLastKnownUsername} 都调不到）。
     * 前置条件是「何时可用」而不是「是否成立」，所以每次用时取一次。
     */
    private static Path saveFile() {
        return FMLPaths.GAMEDIR.get().resolve("usernamecache.json");
    }

    private static final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private static final Type MAP_TYPE = new TypeToken<Map<UUID, String>>() {}.getType();

    private UsernameCache() {}

    protected static void setUsername(UUID uuid, String username) {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(username, "username");
        if (username.equals(map.get(uuid))) {
            return;
        }
        map.put(uuid, username);
        save();
    }

    protected static boolean removeUsername(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        if (map.remove(uuid) != null) {
            save();
            return true;
        }
        return false;
    }

    /** 最后一次见到的名字；没记录过给 {@code null}（上游同）。 */
    public static String getLastKnownUsername(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        return map.get(uuid);
    }

    public static boolean containsUUID(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        return map.containsKey(uuid);
    }

    /** 当前缓存的只读快照。 */
    public static Map<UUID, String> getMap() {
        return Map.copyOf(map);
    }

    protected static void save() {
        Path saveFile = saveFile();
        try {
            Path parent = saveFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(saveFile, gson.toJson(map), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.out.println("username-cache save failed path=" + saveFile + " reason=" + e);
        }
    }

    protected static void load() {
        Path saveFile = saveFile();
        if (!Files.exists(saveFile)) {
            return;
        }
        try (BufferedReader reader = Files.newBufferedReader(saveFile, StandardCharsets.UTF_8)) {
            Map<UUID, String> loaded = gson.fromJson(reader, MAP_TYPE);
            if (loaded != null) {
                map = new HashMap<>(loaded);
            }
        } catch (JsonParseException e) {
            map = new HashMap<>();
            System.out.println("username-cache invalid json path=" + saveFile
                    + " action=delete（上游在同样情况下删掉坏文件并清空表）");
            try {
                Files.delete(saveFile);
            } catch (IOException deletionFailure) {
                System.out.println("username-cache delete failed path=" + saveFile + " reason=" + deletionFailure);
            }
        } catch (IOException e) {
            map = new HashMap<>();
            System.out.println("username-cache read failed path=" + saveFile + " reason=" + e + " action=clear");
        }
    }
}
