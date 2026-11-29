package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Optional;

/**
 * Mixin 配置的两个排序权重：{@code priority}（配置级）与 {@code mixinPriority}（本配置内各 mixin 的缺省）。
 *
 * <p><b>取值语义只有一份，写在这里</b>：缺省与上游的 {@code -1} 都折成
 * {@link UmIr.MixinConfig#DEFAULT_PRIORITY}（1000，{@code MixinEnvironment.DEFAULT_PRIORITY}）；
 * 其它负数上游没有定义，不猜、按取值错误拒绝；非整数同理——读不出来就没法按上游顺序应用，
 * 而顺序错了不会立刻炸，只会让两份打到同一处的注入以相反次序应用，那种错在运行期极难定位。
 *
 * <p>为什么单独一个类：三个转换器（Fabric / NeoForge / Forge）读同一份 Mixin 配置格式，
 * 默认值一旦各写一份就会出现「Fabric 折 1000、Forge 折 0」这种谁都想不到的错配，
 * 而它只表现为注入顺序不同，测试与日志都看不见。
 */
public final class MixinOrdering {

    /** 有语义的排序键；它们既不是「忽略键」（那一栏的语义是「我们没认、丢了」），也不在缺省白名单之外。 */
    public static final List<String> KEYS = List.of("priority", "mixinPriority");

    private MixinOrdering() {}

    /**
     * 该键的取值校验：{@code null} 表示可以承载，否则是拒绝理由的正文（调用方补配置路径与条目）。
     */
    public static String problem(JsonNode config, String key) {
        return Optional.ofNullable(config.get(key)).map(MixinOrdering::valueProblem).orElse(null);
    }

    /** 一个已声明取值的体检：能承载就是 {@code null}。 */
    private static String valueProblem(JsonNode declared) {
        if (!declared.isIntegralNumber()) {
            return "取值必须是整数（上游缺省 " + UmIr.MixinConfig.DEFAULT_PRIORITY + "），实际 \""
                    + declared.asText() + "\"：读不出来就没法按上游顺序应用";
        }
        return declared.asInt() < -1
                ? "取值 " + declared.asInt() + " 上游没有定义（-1 才是「未声明、用默认值」），按取值错误拒绝，不猜成 "
                        + UmIr.MixinConfig.DEFAULT_PRIORITY
                : null;
    }

    /** 承载用的值：没写与 {@code -1} 都折成上游缺省；非整数与其它负数由 {@link #problem} 先拦下。 */
    public static int weight(JsonNode config, String key) {
        return Optional.ofNullable(config.get(key))
                .filter(JsonNode::isIntegralNumber)
                .map(JsonNode::asInt)
                .filter(value -> value >= 0)
                .orElse(UmIr.MixinConfig.DEFAULT_PRIORITY);
    }
}
