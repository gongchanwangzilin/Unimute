package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 模组那一格读的是 {@code unimute-report.json}，<b>报告写什么就显示什么</b>。
 *
 * <p>三条判据各对着一个玩家会误解的后果：被拒的模组必须占一行（否则玩家以为它没装）、
 * 状态缺失必须写未知（否则「算不出来」被读成「生效了」）、读不到必须写「报告不可用」
 * （空列表会被读成「没有模组」）。
 */
class SplashModsTest {

    private static void write(Path directory, String json) throws IOException {
        Files.writeString(directory.resolve(SplashMods.REPORT_FILE), json, StandardCharsets.UTF_8);
    }

    private static String report(String artifacts) {
        return "{\"reportVersion\":1,\"verdictCounts\":{},\"codeCounts\":{},\"artifacts\":[" + artifacts + "]}";
    }

    @Test
    void everyModTakesOneRowIncludingTheRefusedOne(@TempDir Path directory) throws IOException {
        write(directory, report("""
                {"name":"sodium","loader":"FABRIC","verdict":"FULLY_EFFECTIVE","details":[]},
                {"name":"create","loader":"FORGE","verdict":"REFUSED","details":[
                   {"kind":"ARTIFACT","subject":"create","status":"REFUSED","code":"MOD_CONFLICT","detail":"与 another 冲突"}]}
                """));

        SplashMods.Snapshot snapshot = SplashMods.read(directory);

        assertTrue(snapshot.available());
        assertEquals(2, snapshot.mods().size(), "被拒的模组也占一行");
        assertEquals(SplashMods.State.LOADED, SplashMods.find(snapshot, "sodium").orElseThrow().state());
        SplashMods.Mod refused = SplashMods.find(snapshot, "create").orElseThrow();
        assertEquals(SplashMods.State.REFUSED, refused.state());
        assertEquals("MOD_CONFLICT", refused.code());
        assertEquals("FORGE", refused.loader(), "原始加载器按报告里写的显示");
        assertEquals(1, snapshot.count(SplashMods.State.REFUSED));
    }

    @Test
    void partialEffectivenessIsNotShownAsFullyLoaded(@TempDir Path directory) throws IOException {
        write(directory, report("""
                {"name":"appleskin","loader":"FABRIC","verdict":"PARTIALLY_EFFECTIVE","details":[
                   {"kind":"GAP","subject":"@Local 捕获","status":"GAP","code":"LOCAL_CAPTURE_UNSUPPORTED","detail":null}]}
                """));

        SplashMods.Mod mod = SplashMods.read(directory).mods().get(0);

        assertEquals(SplashMods.State.PARTIAL, mod.state(), "缺功能但继续加载，与整件被拒不是一回事");
        assertEquals(1, mod.gaps().size(), "「缺什么」要能列出来");
        assertTrue(mod.line(SplashMods.State::zhLabel).contains("缺 "), "界面上要写出缺什么");
    }

    @Test
    void missingVerdictIsUnknownNotLoaded(@TempDir Path directory) throws IOException {
        write(directory, report("""
                {"name":"mystery","loader":"UNKNOWN","details":[]}
                """));

        SplashMods.Snapshot snapshot = SplashMods.read(directory);

        assertEquals(SplashMods.State.UNKNOWN, snapshot.mods().get(0).state(),
                "算不出来就是未知，绝不当成已加载");
        assertEquals(0, snapshot.count(SplashMods.State.LOADED));
    }

    @Test
    void unknownVerdictNameIsUnknownToo(@TempDir Path directory) throws IOException {
        write(directory, report("""
                {"name":"future","loader":"NEOFORGE","verdict":"SOME_NEW_VERDICT","details":[]}
                """));

        assertEquals(SplashMods.State.UNKNOWN, SplashMods.read(directory).mods().get(0).state());
    }

    @Test
    void missingReportIsUnavailableNotEmptyList(@TempDir Path directory) {
        SplashMods.Snapshot snapshot = SplashMods.read(directory);

        assertFalse(snapshot.available(), "读不到要明说不可用");
        assertTrue(snapshot.unavailableReason().contains(SplashMods.REPORT_FILE), snapshot.unavailableReason());
        assertTrue(snapshot.mods().isEmpty());
    }

    @Test
    void brokenJsonIsUnavailableNotEmptyList(@TempDir Path directory) throws IOException {
        write(directory, "{\"artifacts\": [ 这不是 json");

        SplashMods.Snapshot snapshot = SplashMods.read(directory);

        assertFalse(snapshot.available());
        assertTrue(snapshot.unavailableReason().startsWith("报告读不出来"), snapshot.unavailableReason());
    }

    @Test
    void emptyArtifactArrayIsUnavailableBecauseNoModBeingLoadedIsAnotherLie(@TempDir Path directory)
            throws IOException {
        write(directory, report(""));

        SplashMods.Snapshot snapshot = SplashMods.read(directory);

        assertFalse(snapshot.available(), "零条目不许渲染成「没有模组」");
        assertTrue(snapshot.unavailableReason().contains("没有模组条目"), snapshot.unavailableReason());
    }

    @Test
    void stateLabelsAreChineseAndDistinct() {
        for (SplashMods.State state : SplashMods.State.values()) {
            assertFalse(state.zhLabel().isEmpty());
            assertFalse(state.enLabel().isEmpty());
            assertTrue(state.zhLabel().length() > 0);
        }
        assertTrue(SplashMods.State.LOADED.zhLabel().contains("加载"));
        assertTrue(SplashMods.State.UNKNOWN.zhLabel().contains("未知"));
    }
}
