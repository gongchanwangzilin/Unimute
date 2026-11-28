package dev.unimute.failure;

import java.util.List;
import java.util.Map;

/**
 * 归因证据。每一种证据形态唯一对应一个 {@link FailureKind}，这是三分法可判定的前提：
 * 定责不是“看症状猜”，而是“看手上有没有某种形态的证明”。
 *
 * <pre>
 *   LoaderInternal        -> LOADER_DEFECT   不变量在无任何模组参与时也可被破坏
 *   SingleModArtifact     -> MOD_DEFECT      缺陷位于单个模组制品内部，违反平台规范
 *   ConflictWitness       -> MOD_CONFLICT    最小冲突集：每个单元素子集单独通过，全集失败
 * </pre>
 */
public sealed interface Attribution {

    /** 唯一对应的归因标签。 */
    FailureKind kind();

    /**
     * 加载器不变量被破坏：与任何具体模组的语义无关，同一个不变量对任意输入都可复现失败。
     *
     * @param loaderComponent 加载器组件，例如 "mixin-preflight"、"fabric-converter"
     * @param invariant       被破坏的不变量，必须是可复述的命题
     * @param reproducibleWithoutAnyMod 是否能在不涉及任何模组语义的情况下复现
     */
    record LoaderInternal(String loaderComponent, String invariant, boolean reproducibleWithoutAnyMod)
            implements Attribution {
        @Override
        public FailureKind kind() {
            return FailureKind.LOADER_DEFECT;
        }
    }

    /**
     * 单个模组制品违反平台规范，且缺陷位置能定位到该制品内部。
     *
     * @param modId                 该模组的标识（元数据缺失时用制品标识）
     * @param platformSpec          被违反的平台规范标识（例如 fabric.mod.json schema）
     * @param locationsInModArtifact 制品内部定位，例如 "fabric.mod.json#/version"
     */
    record SingleModArtifact(String modId, String platformSpec, List<String> locationsInModArtifact)
            implements Attribution {
        @Override
        public FailureKind kind() {
            return FailureKind.MOD_DEFECT;
        }
    }

    /**
     * 模组间冲突的最小见证：冲突集至少两个模组，且其中每个模组单独存在时判定为通过。
     *
     * @param minimalConflictSet 最小冲突集（元素唯一、长度 ≥ 2）
     * @param singletonVerdicts  单元素子集的独立判定结果，必须全为 true 才成立
     */
    record ConflictWitness(List<String> minimalConflictSet, Map<String, Boolean> singletonVerdicts)
            implements Attribution {
        @Override
        public FailureKind kind() {
            return FailureKind.MOD_CONFLICT;
        }
    }
}
