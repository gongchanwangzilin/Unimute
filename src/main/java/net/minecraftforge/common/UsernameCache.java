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
 * <p><b>与上游的形态差异</b>：上游 {@code save()} 起一个后台线程写盘（避免卡住服务端 tick），我们同步写。
 * 对调用方可见的差别只有「写盘发生在返回之前」，而这一点在我们的加载期反而是更好的性质
 * （不会在 JVM 退出时丢掉最后一次写）。写在明面上，因为它确实不是逐字节一致。
 *
 * <p><b>未实现</b>：无（上游这个类的成员就这些）。
 */
public final class UsernameCache {

    private static Map<UUID, String> map = new HashMap<>();
    private static final Path saveFile = FMLPaths.GAMEDIR.get().resolve("usernamecache.json");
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
