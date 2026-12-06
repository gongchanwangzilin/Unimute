package cpw.mods.modlauncher.api;

import java.util.Map;
import java.util.function.BiFunction;

/**
 * 上游 {@code modlauncher} 的 {@code INameMappingService}（{@code javap -p -s} 原文，4 个成员 + 嵌套枚举）。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里只引用了嵌套枚举 {@link Domain} 的一个常量（{@code architectury-9.2.14-forge}），外层接口的
 * 四个成员没有制品直接调用。但它们仍按上游声明：这是一个**由命名空间提供者实现**的服务接口，
 * 少一个成员，实现方的类在我们眼里就不是这个接口的实现（{@code AbstractMethodError} 会在宿主调它时出现）。
 *
 * <h2>枚举顺序是判据，不是风格</h2>
 *
 * <p>上游 {@code Domain} 的顺序是 {@code CLASS, METHOD, FIELD}（{@code javap} 里 {@code values()} 的顺序）。
 * 之前这里写成了 {@code CLASS, FIELD, METHOD}——模组若用 {@code ordinal()} 或 {@code values()[1]}，
 * 读到的就是 {@code FIELD} 而不是 {@code METHOD}。顺序已按上游更正。
 */
public interface INameMappingService {

    /** 映射服务名（上游：例如 {@code "srg"}、{@code "mojang"}）。 */
    String mappingName();

    /** 映射版本。 */
    String mappingVersion();

    /** 「从哪种命名空间映射到哪种」——键是源、值是目标。 */
    Map.Entry<String, String> understanding();

    /** 给定作用域与名字，返回映射后的名字。 */
    BiFunction<Domain, String, String> namingFunction();

    /** 名字映射的作用域。顺序照抄上游（{@code CLASS, METHOD, FIELD}）。 */
    enum Domain {
        CLASS,
        METHOD,
        FIELD
    }
}
