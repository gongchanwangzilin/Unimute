package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 多重拒绝理由的排版自检：聚合计数、逐条点名、超预算时交代剩余条数。
 *
 * <p>这条订的是「一条拒绝只点名 1/71」那类归责不足——复核者要能一行看懂拒了什么、逐条指到每一项。
 */
class RefusalDetailsTest {

    private static final String HEADLINE = "存在 3 条既没有已登记的缺口码、也无法承载的声明，按 CLS-006 拒绝加载";

    @Test
    void aggregatesByCodeAndNamesEveryItem() {
        String text = RefusalDetails.summarise(HEADLINE, List.of(
                new RefusalDetails.Item("UNMAPPED_DECLARATIONS", "accessWidener", "fabric.json#/accessWidener", "v1 不消费访问扩宽声明"),
                new RefusalDetails.Item("UNMAPPED_DECLARATIONS", "mixins", "fabric.json#/mixins", "混入了对象形式与字符串形式"),
                new RefusalDetails.Item("MIXIN_PLUGIN_UNSUPPORTED", "plugin", "a.mixins.json#/plugin", "第三方插件会在我们流程之外改写注入目标")));

        assertTrue(text.contains("UNMAPPED_DECLARATIONS×2"), text);
        assertTrue(text.contains("MIXIN_PLUGIN_UNSUPPORTED×1"), text);
        assertTrue(text.contains("fabric.json#/accessWidener"), text);
        assertTrue(text.contains("fabric.json#/mixins"), text);
        assertTrue(text.contains("a.mixins.json#/plugin"), text);
        assertTrue(text.contains("1)"), "明细要带序号，便于引用: " + text);
    }

    @Test
    void oversizedListsSayHowManyWereLeftOutInsteadOfHidingThem() {
        List<RefusalDetails.Item> items = new ArrayList<>();
        for (int index = 0; index < 200; index++) {
            items.add(new RefusalDetails.Item(
                    "UNMAPPED_DECLARATIONS",
                    "declaration-" + index,
                    "some/really/long/path/segment-" + index + "/config.json#/pointer-" + index,
                    "第 " + index + " 条的理由文本，用来把预算吃满"));
        }

        String text = RefusalDetails.summarise(HEADLINE, items);

        assertTrue(text.length() <= LoadRefusal.MAX_DETAIL_CHARS, "排版不得突破理由长度不变量: " + text.length());
        assertTrue(text.contains("另有"), "装不下的部分必须说出剩余条数: " + text);
        assertTrue(text.contains("--dump-unmapped"), "并且要给出能复跑的入口，不是一句「详见」: " + text);
        assertEquals(200, items.size(), "排版不得改动输入");

        int visible = text.split("\\d+\\) ").length - 1;
        java.util.regex.Matcher omitted = java.util.regex.Pattern.compile("另有 (\\d+) 条").matcher(text);
        assertTrue(omitted.find(), "必须有剩余条数: " + text);
        assertEquals(
                200,
                visible + Integer.parseInt(omitted.group(1)),
                "可见条数 + 剩余条数必须等于总数，否则分母又被搞错: " + text);
    }

    @Test
    void emptyItemsIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> RefusalDetails.summarise(HEADLINE, List.of()));
    }
}
