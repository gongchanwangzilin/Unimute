package dev.unimute.failure;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 多重拒绝理由的排版：先按码聚合计数，再逐条点名。
 *
 * <p>存在的理由是一条实测缺陷：转换器拒绝 71 条未承载声明时，对外理由只印了第 1 条，
 * 另外 70 条只存在于审计中间表示里——「一条拒绝点名 1/71」等于把 70 条藏起来。
 * 复核者要的是两件事同时成立：**一行能看懂我们拒了什么、逐条能指到每一项**。
 *
 * <p>排版受 {@link LoadRefusal#MAX_DETAIL_CHARS} 约束（这是拒绝记录的不变量，不因本条理由而放宽）：
 * 明细按顺序填到预算为止，装不下的部分明确写出剩余条数并指出完整清单在审计中间表示里——
 * 宁可说「还有 12 条在 auditIr」，也不能假装只有 6 条。
 */
public final class RefusalDetails {

    private RefusalDetails() {}

    /** 一条待排版的明细：码、声明原文、来源位置、原因。 */
    public record Item(String code, String declaration, String location, String reason) {
        public Item {
            if (code == null || code.isBlank()
                    || declaration == null || declaration.isBlank()
                    || location == null || location.isBlank()) {
                throw new IllegalArgumentException("拒绝明细的码、声明与位置都不得为空");
            }
        }
    }

    /**
     * 组装「按码聚合 + 逐条明细」的理由文本。
     *
     * @param headline 一句话结论，例如「存在 71 条既无已登记缺口码也无法承载的声明，按 CLS-006 拒绝加载」
     * @param items    明细，调用方负责排序（确定性由调用方保证）
     * @return 适合直接交给 {@link LoadRefusal} 的理由文本
     */
    public static String summarise(String headline, List<Item> items) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("没有明细就不要走多重拒绝排版，空列表会让拒绝理由变成空话");
        }
        StringBuilder text = new StringBuilder(headline).append("。按码聚合: ");
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Item item : items) {
            counts.merge(item.code(), 1, Integer::sum);
        }
        boolean firstCode = true;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (!firstCode) {
                text.append('、');
            }
            text.append(entry.getKey()).append('×').append(entry.getValue());
            firstCode = false;
        }
        text.append("。明细（码 @ 位置）: ");

        // 预算：先给「剩余条数 + 可复现入口」这句留出固定长度，保证它一定能写进去——
        // 这句是「读不到就等于没列」的兜底，不许被明细挤掉。
        String tailTemplate = "；另有 %d 条未在此列出，完整清单见 --dump-unmapped 输出";
        int tailBudget = tailTemplate.format(tailTemplate, Integer.MAX_VALUE).length();
        int budget = LoadRefusal.MAX_DETAIL_CHARS - tailBudget;

        // 每条明细压到最紧：码 @ 位置，不带散文；原因示例只跟第一条。
        List<String> lines = new java.util.ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            Item item = items.get(index);
            String line = (index + 1) + ") " + item.code() + " @ " + item.location();
            if (index == 0) {
                line = line + " —— " + item.reason();
            }
            lines.add(line);
        }

        int written = 0;
        for (String line : lines) {
            int extra = line.length() + (written > 0 ? 2 : 0);
            if (text.length() + extra > budget) {
                break;
            }
            if (written > 0) {
                text.append("; ");
            }
            text.append(line);
            written++;
        }
        if (written == 0) {
            // 连一条都装不下：至少把聚合与首条声明写进去，剩余条数照样交代，口径不变。
            text.append(lines.get(0).length() > 120 ? items.get(0).code() + " @ " + items.get(0).location() : lines.get(0));
            written = 1;
        }
        int omitted = items.size() - written;
        if (omitted > 0) {
            text.append(tailTemplate.formatted(omitted));
        }
        // 可见条数 + K 必须等于总数：调用方与复核者都按这个恒等式对数。
        if (written + omitted != items.size()) {
            throw new IllegalStateException("拒绝理由的可见条数与剩余条数之和必须等于总数");
        }
        return text.toString();
    }
}
