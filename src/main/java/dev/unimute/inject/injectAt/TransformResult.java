package dev.unimute.inject.injectAt;

import java.util.List;
import java.util.Objects;

/**
 * 一次类级变换的结果：要么整类写入成功并给出写入点清单，要么一条写入点都不产生。
 *
 * <p>{@link Rejected} 不携带字节码，和 {@code InjectionPlanResult} 同一条纪律（AGENTS.md 第 5 条）：
 * 调用方无法"跳过失败的那条、拿部分变换的类继续跑"。只要一条计划落不下去，整类的变换结果就是拒绝。
 */
public sealed interface TransformResult {

    /** 变换成功：字节码与写入点清单一起返回，清单按计划顺序排列。 */
    record Transformed(byte[] bytes, List<TransformSite> sites) implements TransformResult {

        public Transformed {
            Objects.requireNonNull(bytes, "transformed.bytes");
            Objects.requireNonNull(sites, "transformed.sites");
            bytes = bytes.clone();
            sites = List.copyOf(sites);
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    /** 至少一条计划没有被写进字节码；拒绝记录非空。 */
    record Rejected(List<TransformRejection> rejections) implements TransformResult {

        public Rejected {
            Objects.requireNonNull(rejections, "rejected.rejections");
            rejections = List.copyOf(rejections);
            if (rejections.isEmpty()) {
                throw new IllegalArgumentException("Rejected 至少要有一条拒绝记录：否则调用方无从得知失败原因");
            }
        }
    }
}
