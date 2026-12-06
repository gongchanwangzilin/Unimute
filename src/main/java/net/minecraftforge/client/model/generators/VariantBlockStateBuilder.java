package net.minecraftforge.client.model.generators;

import java.util.Objects;
import java.util.function.Function;

/**
 * 方块状态生成器骨架（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.VariantBlockStateBuilder}）。
 *
 * <p>模组写 {@code getVariantBuilder(block).forAllStates(state -> ConfiguredModel.builder()...)},
 * 两个重载都返回自己，便于继续链式调用。
 *
 * <p><b>我们必须说清的一件事</b>：这两个方法收下的函数**不会被调用**——我们没有数据生成的输出端，
 * 也没有把状态写进 jar 的那一步。这不是「跑过了但没效果」的模糊状态：第一次收到函数时打一行
 * {@code GAP BLOCKSTATE_GENERATION_UNSUPPORTED}，把「我们没做这件事」写进日志与台账的同一条线上。
 * 返回自己（而不是抛）是为了让模组的数据生成代码能继续执行完——那部分错误该由它自己的日志去说。
 */
public class VariantBlockStateBuilder {

    /** 能力缺口码：方块状态生成这一族我们还没承载。 */
    static final String GENERATION_GAP = "BLOCKSTATE_GENERATION_UNSUPPORTED";

    private static boolean generationReported;

    private int declaredStates;

    /** 所有状态用同一个函数生成。 */
    public VariantBlockStateBuilder forAllStates(Function<Object, ConfiguredModel[]> stateFunction) {
        Objects.requireNonNull(stateFunction, "stateFunction");
        declaredStates++;
        reportGenerationGap();
        return this;
    }

    /**
     * 除某几个属性外，其余状态用同一个函数生成。
     *
     * <p>可变参数的类型必须是 {@code Property<?>...}（上游描述符 {@code [Lnet/minecraft/class_2769;}）。
     * 之前写成 {@code Object...} 擦除成 {@code Object[]}，模组按 {@code (Function;[Lclass_2769;)V}
     * 调用就是 {@code NoSuchMethodError}——看起来像「我们没实现」，实际是我们签名写错了。
     */
    @SafeVarargs
    public final VariantBlockStateBuilder forAllStatesExcept(
            Function<Object, ConfiguredModel[]> stateFunction, net.minecraft.class_2769<?>... ignoredProperties) {
        Objects.requireNonNull(stateFunction, "stateFunction");
        Objects.requireNonNull(ignoredProperties, "ignoredProperties");
        declaredStates++;
        reportGenerationGap();
        return this;
    }

    /**
     * 上游的逐状态构建入口：{@code partialState()} 交出一份「只描述了一部分属性」的状态描述。
     *
     * <p>上游返回值上还有 {@code with(...)}/{@code modelForAllStates(...)} 那一族，它们在本仓**零引用**
     * （这一批只做 refs>0 的成员），所以 {@link PartialBlockstate} 目前只有类型身份：拿到它再往下链
     * 得到的是 {@code NoSuchMethodError}，不是假值。方块状态生成本身仍未承载（{@link #GENERATION_GAP}）。
     */
    public PartialBlockstate partialState() {
        reportGenerationGap();
        return new PartialBlockstate(this);
    }

    /** 上游 {@code VariantBlockStateBuilder$PartialBlockstate} 的类型身份（成员见 {@link #partialState()}）。 */
    public static final class PartialBlockstate {

        private final VariantBlockStateBuilder owner;

        PartialBlockstate(VariantBlockStateBuilder owner) {
            this.owner = Objects.requireNonNull(owner, "owner");
        }

        /** 这份状态描述属于哪个构建器（诊断用）。 */
        public VariantBlockStateBuilder owner() {
            return owner;
        }
    }

    /** 本构建器收到过的状态生成声明数（诊断用；真正生成是另一件事）。 */
    public int declaredStates() {
        return declaredStates;
    }

    private static void reportGenerationGap() {
        if (!generationReported) {
            generationReported = true;
            System.out.println("GAP " + GENERATION_GAP
                    + " decl=VariantBlockStateBuilder.forAllStates(...)"
                    + " —— 我们没有数据生成的输出端，方块状态不会真的写进 jar；"
                    + "模组的数据生成代码继续执行，缺口记在这里");
        }
    }
}
