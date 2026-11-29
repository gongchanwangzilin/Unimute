package cpw.mods.modlauncher.api;

/**
 * 上游 {@code modlauncher} 的 {@code INameMappingService}，按语料引用面声明。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里只引用了它的嵌套枚举 {@link Domain} 的一个常量 {@code FIELD}
 * （{@code architectury-9.2.14-forge}）。外层接口的成员没有被引用，因此不声明。
 *
 * <p>{@link Domain} 三个常量按上游顺序与拼写照抄：{@code CLASS}、{@code FIELD}、{@code METHOD}。
 * 少一个会让模组读 {@code Domain.METHOD} 时抛 {@code NoSuchFieldError}——那是最难查的一类运行期失败。
 */
public interface INameMappingService {

    /** 名字映射的作用域。 */
    enum Domain {
        CLASS,
        FIELD,
        METHOD
    }
}
