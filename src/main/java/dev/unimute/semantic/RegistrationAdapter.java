package dev.unimute.semantic;

import dev.unimute.adapt.registry.RegistryKind;
import dev.unimute.host.HostRegistry;
import dev.unimute.ir.semantic.RegistrationIntent;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 语义层的对外入口：一个「(版本, 族) → 形状档案」的适配器，两个方向都从它走。
 *
 * <ul>
 *   <li><b>识别</b>：{@link #recognize(byte[])} 把一个类的字节码变成意图或缺口；</li>
 *   <li><b>重建</b>：{@link #register(HostRegistry, String, RegistrationIntent)} 把一条意图交给宿主注册表。
 *       它调的正是 {@code HostRegistry#register(modId, kind, identifier, valueClass)}——**不为这一层新开入口**：
 *       同一能力两个入口的代价是测试走一条、产品走另一条，两边各自绿着、互不证明。</li>
 * </ul>
 *
 * <p>{@link #forVersion} 返回空表示这一族这一版**我们还没有形状描述**，调用方据此记
 * {@link GapKind#NO_ADAPTER}。它刻意不用异常表达：缺一份档案是常态（债），不是错误；
 * 而档案存在却读不懂（未知键、idFrom 与槽位对不上）会直接抛——那是我们的数据坏了。
 */
public final class RegistrationAdapter {

    private final ShapeProfile profile;
    private final RegistrationRecognizer recognizer;

    private RegistrationAdapter(ShapeProfile profile) {
        this.profile = profile;
        this.recognizer = new RegistrationRecognizer(profile);
    }

    /** 某一族某一版的适配器；没有形状档案时为空（＝{@link GapKind#NO_ADAPTER}）。 */
    public static Optional<RegistrationAdapter> forVersion(String minecraftVersion, String family) {
        return ShapeCatalog.load(minecraftVersion, family).map(RegistrationAdapter::new);
    }

    public ShapeProfile profile() {
        return profile;
    }

    /** 认一个类里的注册点；结论顺序固定，与输入顺序无关。 */
    public List<Recognition> recognize(byte[] classBytes) {
        return recognizer.recognize(classBytes);
    }

    /**
     * 把一条意图落进宿主注册表。
     *
     * <p>两种结局都在类型上：{@link Landing.Landed} 带着宿主注册表的判决，
     * {@link Landing.NoSuchRegistry} 表示宿主根本没有这张表——那是宿主的能力缺口
     * （{@code REGISTRY_SLOT_UNSUPPORTED}），不是模组写错了，调用方必须按缺口记而不是按缺陷记。
     * 刻意不用「返回空 = 没这张表」：空值在这里既可能表示缺口，也会在报表上被读成"什么都没发生"。
     */
    public Landing register(HostRegistry registry, String modId, RegistrationIntent intent) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(intent, "intent");
        return Optional.ofNullable(RegistryKind.byKey().get(intent.registryKey()))
                .<Landing>map(kind -> new Landing.Landed(
                        registry.register(modId, kind, intent.identifier(), intent.valueClass())))
                .orElseGet(() -> new Landing.NoSuchRegistry(intent.registryKey()));
    }

    /** 一次重建的结局：落进了哪张表，或者宿主没有这张表。 */
    public sealed interface Landing {

        /** 宿主注册表给出的判决（落表 / 撞名 / 拒绝）。 */
        record Landed(HostRegistry.Result result) implements Landing {}

        /** 宿主没有这个注册表键：我们的能力缺口，记缺口不记缺陷。 */
        record NoSuchRegistry(String registryKey) implements Landing {
            public NoSuchRegistry {
                Objects.requireNonNull(registryKey, "landing.registryKey");
            }
        }
    }
}
