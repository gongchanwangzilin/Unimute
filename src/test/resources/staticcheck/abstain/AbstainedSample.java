package fixtures;

import dev.unimute.check.ExplicitAbstain;

/** 显式弃权样本：唯一允许静默退出的形态，且必须带条款与具体理由。 */
public class AbstainedSample {

    @ExplicitAbstain(clause = "CLS-003", reason = "缺失信息以 absent 标记保留在返回结构中，调用方可判定，不构成静默降级")
    public String decorate(String prefix) {
        if (prefix == null) {
            return null;
        }
        return prefix.trim();
    }
}
