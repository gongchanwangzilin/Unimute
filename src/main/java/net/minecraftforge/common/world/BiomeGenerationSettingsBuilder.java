package net.minecraftforge.common.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_2893;
import net.minecraft.class_2922;
import net.minecraft.class_5485;
import net.minecraft.class_6796;
import net.minecraft.class_6880;
import net.minecraft.class_6885;

/**
 * 生物群系生成设置的构建器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.world.BiomeGenerationSettingsBuilder}，成员面逐条取自
 * {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s}：一个构造器 + 两个按分量读回来的访问器）。
 *
 * <p><b>上游形态</b>：它<b>继承</b>原版 {@code BiomeGenerationSettings.PlainBuilder}，构造时把一份已有设置逐段
 * 抄进父类那两个容器里，此后 {@code addFeature}/{@code addCarver} 照旧走父类。这里照抄这个继承关系，
 * 不自己另存一份 features/carvers——两份真相会让 {@code build()} 产出的对象与 {@code getFeatures} 读到的值分叉。
 *
 * <p><b>受保护字段</b>：原版 {@code PlainBuilder} 的两个容器在 vanilla 里是 {@code private}，Forge 的 AT
 * （{@code dev/unimute/host/at/forge-47.4.28.cfg} 里 {@code f_254648_} / {@code f_254678_} / {@code m_255276_(I)V}
 * 三行）把它们放宽成 {@code protected}。本类是它的子类，因此可以在 {@code this} 上直接读写，不需要反射、
 * 也不再存一份副本。SRG → intermediary 的反查（{@code libs/maps/srg-intermediary-*.tiny}）：
 * {@code f_254648_} = {@code field_40897}（features）、{@code f_254678_} = {@code field_40896}（carvers）、
 * {@code m_255276_} = {@code method_46672}（addFeatureStepsUpTo）。
 *
 * <p><b>命名空间</b>：intermediary。{@code BiomeGenerationSettings} = {@code class_5485}、
 * {@code PlainBuilder} = {@code class_5485$class_7868}、{@code GenerationStep$Decoration} = {@code class_2893$class_2895}、
 * {@code GenerationStep$Carving} = {@code class_2893$class_2894}、{@code PlacedFeature} = {@code class_6796}、
 * {@code ConfiguredWorldCarver} = {@code class_2922}；成员名同样经两级反查，**不是**从上游 javap 抄的。
 *
 * <p><b>与上游的一处差别（有意）</b>：上游构造器遍历 {@code orig.getCarvingStages()}——那是 Forge 给
 * {@code BiomeGenerationSettings} 打的补丁方法，在我们这份原版视图里不存在（AT 只能放宽访问，不能加成员）。
 * 这里改为遍历 {@code GenerationStep.Carving} 的全部枚举值、对每个阶段取一次 {@code class_5485#method_30976}，
 * 只把<b>非空</b>的阶段写进容器：原版 {@code build()} 的容器里本来就不存在空条目
 * （{@code addCarver} 一次加一个元素），所以这与上游「按原设置的阶段表抄」得到的是同一张表。
 */
public class BiomeGenerationSettingsBuilder extends class_5485.class_7868 {

    /**
     * 从一份已有的生成设置复制一个构建器（上游同签名构造器）。
     *
     * <p>抄法照上游字节码：先按雕刻阶段（{@code GenerationStep$Carving}）把 {@code Holder<ConfiguredWorldCarver<?>>}
     * 逐个搬进 {@code carvers}，再按 {@code method_30983()}（即上游 {@code m_47818_}）给出的每级 holder set
     * 逐个建列表搬进 {@code features}——顺序即阶段序号，{@code getFeatures} 直接按 {@code ordinal} 取。
     */
    public BiomeGenerationSettingsBuilder(class_5485 orig) {
        Objects.requireNonNull(orig, "orig");
        for (class_2893.class_2894 carving : class_2893.class_2894.values()) {
            List<class_6880<class_2922<?>>> copied = new ArrayList<>();
            orig.method_30976(carving).forEach(copied::add);
            if (!copied.isEmpty()) {
                field_40896.put(carving, copied);
            }
        }
        for (class_6885<class_6796> featureSet : orig.method_30983()) {
            List<class_6880<class_6796>> copied = new ArrayList<>();
            featureSet.forEach(copied::add);
            field_40897.add(copied);
        }
    }

    /**
     * 某一装饰阶段上的地物列表（上游 {@code getFeatures}）。
     *
     * <p>上游先调 {@code m_255276_(ordinal)} 把 {@code features} 补到该序号（原版那段私有方法按需增长），
     * 再取该位置；直接 {@code get} 会在「原设置里没有这么靠后的阶段」时抛 {@code IndexOutOfBoundsException}，
     * 而上游的语义是「这一阶段没有地物」。这里照上游先补后取。
     */
    public List<class_6880<class_6796>> getFeatures(class_2893.class_2895 decoration) {
        Objects.requireNonNull(decoration, "decoration");
        method_46672(decoration.ordinal());
        return field_40897.get(decoration.ordinal());
    }

    /**
     * 某一雕刻阶段上的雕刻器列表（上游 {@code getCarvers}）。
     *
     * <p>返回的是容器里那一份列表本身（可写）：上游用 {@code computeIfAbsent}，模组拿到后 {@code add}
     * 会直接进 {@code build()} 的结果。这里照抄，缺席阶段现场建一个空列表挂上，不是返回 {@code List.of()}。
     */
    public List<class_6880<class_2922<?>>> getCarvers(class_2893.class_2894 carving) {
        Objects.requireNonNull(carving, "carving");
        return field_40896.computeIfAbsent(carving, stage -> new ArrayList<>());
    }
}
