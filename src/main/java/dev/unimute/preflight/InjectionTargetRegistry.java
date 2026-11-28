package dev.unimute.preflight;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.Objects;

/**
 * 宿主侧注入目标注册表：由我们定义哪些类/成员是可注入的插槽。
 * 解析不到即插槽代数不完备，属于加载器缺陷（CLS-005）。
 *
 * <p>判定结果是结构化的，不存在"只回答布尔值"的入口：可解析时带出真实声明者，
 * 不可解析时带出一条具体失败码与证据齐全的拒绝记录。这样调用方无法用一个笼统的
 * "不可解析"把真实原因（类缺失 / 成员缺失 / 描述符不一致 / 能力边界）压平。
 */
public interface InjectionTargetRegistry {

    /** 一次目标解析的结构化结果：要么可解析，要么带一条拒绝记录说明为什么不可解析。 */
    sealed interface Resolution {

        /**
         * 目标可解析。
         *
         * @param targetClass 请求解析的目标类
         * @param member      请求解析的成员（name+descriptor）
         * @param declaredBy  真实声明该成员的宿主类：目标类自身，或（一层继承命中时）其直接父类
         */
        record Resolved(String targetClass, String member, String declaredBy) implements Resolution {
            public Resolved {
                requireText(targetClass, "targetClass");
                requireText(member, "member");
                requireText(declaredBy, "declaredBy");
            }
        }

        /** 目标不可解析；拒绝记录里的 code 必须是具体码，detail 必须携带判定证据。 */
        record Unresolved(LoadRefusal refusal) implements Resolution {
            public Unresolved {
                Objects.requireNonNull(refusal, "不可解析必须携带拒绝记录，不得静默返回 false");
            }
        }

        private static void requireText(String value, String field) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("解析结果字段不得为空: " + field);
            }
        }
    }

    /**
     * @param targetClass 目标类全限定名，例如 net.minecraft.client.MinecraftClient
     * @param member      目标成员描述，例如 tick()V
     * @return 结构化解析结果；不可解析时拒绝记录已带具体失败码与证据
     */
    Resolution resolve(String targetClass, String member);

    /**
     * 宿主自身的侧别：预检只按它与模组声明是否兼容来判侧别，不做别的推断。
     *
     * <p>v1 的宿主是客户端与服务端同进程的整合宿主，因此缺省为 {@link UmIr.Side#BOTH}——客户端模组在该宿主上
     * 真实可加载。单侧宿主由实现覆盖这个默认值（例如只装了服务端类索引的宿主）。
     */
    default UmIr.Side hostSide() {
        return UmIr.Side.BOTH;
    }
}
