package dev.unimute.semantic;

import dev.unimute.ir.semantic.RegistrationIntent;
import java.util.Objects;

/**
 * 一个类里的一条注册点被识别之后的两种结局：成了一条意图，或者记一条缺口。
 *
 * <p>只有这两种——没有「大概对」的第三态。识别不出槽位时不许拿默认值凑一条意图：
 * 那会让报表把「我们没读到」记成「模组注册成功了」，而这类假绿是这一轮最贵的一种。
 */
public sealed interface Recognition {

    /** 槽位全部绑定成功，得到一条可以被重建的意图。 */
    record Recognized(RegistrationIntent intent) implements Recognition {
        public Recognized {
            Objects.requireNonNull(intent, "recognized.intent");
        }
    }

    /**
     * 认出来但绑不全，或这一族这一版根本没有形状描述。
     *
     * @param kind   哪一种缺口（{@link GapKind}），决定这是「没说明书」还是「这一格没值」
     * @param detail 人话 + 证据：我们看到了什么、缺哪一格、查过哪张表
     * @param site   字节码位置（{@code 内部名:偏移}），让复核的人能直接跳过去看
     */
    record Unrecognized(GapKind kind, String detail, String site) implements Recognition {
        public Unrecognized {
            Objects.requireNonNull(kind, "unrecognized.kind");
            Objects.requireNonNull(detail, "unrecognized.detail");
            Objects.requireNonNull(site, "unrecognized.site");
            if (detail.isBlank()) {
                throw new IllegalArgumentException("缺口必须写清看到了什么、缺哪一格: " + kind);
            }
        }
    }
}
