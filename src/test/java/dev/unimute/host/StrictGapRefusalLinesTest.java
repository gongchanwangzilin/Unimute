package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * `--strict` 中止时的逐条拒绝行：一个缺口一行，码取自缺口记录本身。
 *
 * <p>为什么这条值得单独一条用例：`--strict` 唯一要被验收的形式就是「拒绝 + 逐条点名缺什么」。
 * 只给一个总数（`N 条能力缺口`）时，玩家开 strict 的目的落空；而把码在拼接处改写成另一个名字，
 * 会让按码聚合的报表两侧对不上——同一个缺口在转换这一侧叫 `STRICT/X`、在宿主那一侧叫 `X`。
 *
 * <p>所以判据是双向的：行数与缺口数相等，且**码原样出现**（既不丢前缀也不换成别的码）。
 */
class StrictGapRefusalLinesTest {

    @Test
    void oneLinePerGapAndTheCodeIsTheGapsOwnCode() {
        List<LoaderPipeline.ConversionGap> gaps = List.of(
                new LoaderPipeline.ConversionGap(
                        "probe.jar", "probe", "REGISTRY_UNMAPPED",
                        "register(ResourceKey, Consumer)", "我们还没有这条注册调用的执行路径"),
                new LoaderPipeline.ConversionGap(
                        "probe.jar", "probe", "EVENT_UNMAPPED",
                        "subscribe(Object)", "这一类事件没有对应的上游事件类"));

        List<String> lines = LoaderMain.strictRefusalLines(gaps);

        assertEquals(gaps.size(), lines.size(), "一个缺口一行，不许合并也不许多出占位行: " + lines);
        assertTrue(lines.get(0).startsWith("refusal STRICT/REGISTRY_UNMAPPED"), "码必须原样出现: " + lines.get(0));
        assertTrue(lines.get(0).contains("subject=probe"), "要点名是哪个模组: " + lines.get(0));
        assertTrue(lines.get(0).contains("detail=register(ResourceKey, Consumer)"),
                "要点名是哪条声明，否则开发者无从复核: " + lines.get(0));
        assertTrue(lines.get(0).contains("artifact=probe.jar"), "要点名是哪件制品: " + lines.get(0));
        assertTrue(lines.get(1).startsWith("refusal STRICT/EVENT_UNMAPPED"), "第二个缺口同样原样: " + lines.get(1));
    }

    @Test
    void noGapsMeansNoLinesInsteadOfAHeaderOnly() {
        assertEquals(List.of(), LoaderMain.strictRefusalLines(List.of()),
                "没有缺口时不许产出任何一条占位拒绝行");
    }
}
