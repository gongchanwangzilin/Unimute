package dev.unimute.host.arbitration;

import java.util.List;

/**
 * 玩家在启动前界面上做出的一个决定。
 *
 * <p>放在 {@code host/arbitration} 而不是界面包里：界面（{@code boot/launchchoice}）依赖它，
 * 而不是反过来——{@code host} 依赖 {@code boot} 的那一天，就是把「判据」和「怎么画」焊死的那一天。
 *
 * @param fingerprint 结论指纹（见 {@link ArbitrationChoices#fingerprintOf}），选择按它存
 * @param kind        结论种类
 * @param subject     结论主体（家族名 / 制品名 / 模组 id）
 * @param chose       {@code a}/{@code b}/…/{@code it}/{@code gameplay}/{@code none}
 * @param label       玩家看到的那一行文案
 */
public record ArbitrationDecision(
        String fingerprint,
        ArbitrationFinding.Kind kind,
        String subject,
        String chose,
        String label,
        List<String> disabledArtifacts) {

    public ArbitrationDecision {
        if (fingerprint == null || fingerprint.isBlank()) {
            throw new IllegalArgumentException("decision.fingerprint 不得为空：选择要按它存下来");
        }
        if (kind == null) {
            throw new IllegalArgumentException("decision.kind 不得为空");
        }
        if (chose == null || chose.isBlank()) {
            throw new IllegalArgumentException("decision.chose 不得为空");
        }
        disabledArtifacts = List.copyOf(disabledArtifacts);
    }
}
