package dev.unimute.inject;

import dev.unimute.convert.RefMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 用制品自己的 refmap 回答「制品写的成员名在我们索引里叫什么」。
 *
 * <p>为什么需要这一层：制品字节码里的<b>类</b>名在构建期就被重映射成 intermediary，而注解里的
 * <b>字符串</b>（{@code @Accessor("babyHeadScale")}、{@code @Invoker("renderBlockEntity")}、
 * {@code @At(target=…)}）不会——它们由 refmap 在加载期翻译。没有这一层时，我们拿 mojmap 名去
 * intermediary 索引里找，存在的字段被报成不存在：语料实测 {@code @Accessor} 有 380 条这种假缺口
 * （create 的 {@code babyHeadScale} 就是 {@code field_20918:F}）。
 *
 * <h2>键的形态：三种写法都要试，但只在描述符对得上时接受</h2>
 *
 * <p>真实 refmap 的成员键有三种写法：裸名（{@code babyHeadScale}）、名字+描述符
 * （{@code method_1(I)V}）、名字:描述符（{@code seed:J}）。值里通常带描述符（{@code field_20918:F}），
 * 也可能只有名字。所以这里按序试几把键，命中后凡是值里带描述符的<b>必须与调用方给的描述符逐字相等</b>
 * 才接受——refmap 里同名不同描述符是两个成员，拿名字去凑会把引用指向另一格。
 *
 * <p>refmap 的键是<b>混合类</b>（不是目标类），所以按混合类内部名查表；同一个混合类对多个目标类
 * 生效时共用一份表，这正是上游 {@code AccessorInfo}/{@code Target} 的行为。
 */
public final class RefMapTranslation implements TargetNameTranslation {

    private final Map<String, RefMap> byMixinClassInternal;
    private final TargetNameTranslation classTranslation;

    private RefMapTranslation(Map<String, RefMap> byMixinClassInternal, TargetNameTranslation classTranslation) {
        this.byMixinClassInternal = Map.copyOf(byMixinClassInternal);
        this.classTranslation = Objects.requireNonNull(classTranslation, "refMapTranslation.classTranslation");
    }

    /**
     * @param byMixinClassInternal 混合类内部名 → 该制品声明的 refmap
     * @param classTranslation     类名翻译；没有就传 {@link TargetNameTranslation#IDENTITY}
     */
    public static RefMapTranslation of(
            Map<String, RefMap> byMixinClassInternal, TargetNameTranslation classTranslation) {
        Objects.requireNonNull(byMixinClassInternal, "refMapTranslation.byMixinClassInternal");
        return new RefMapTranslation(byMixinClassInternal, classTranslation);
    }

    @Override
    public Outcome translate(String requestedInternalName) {
        return classTranslation.translate(requestedInternalName);
    }

    @Override
    public Optional<String> translateMemberName(
            String mixinClassInternal, String translatedClassInternal, String name, String descriptor) {
        // 「这个混合类没有 refmap」是正常缺席（不是每件制品都带），用 Optional 链表达；内层逐键尝试同理，
        // 一律 flatMap 而不写 continue——空分支在这一层必须能一眼看出是「跳过」，不是「吞掉」。
        return Optional.ofNullable(byMixinClassInternal.get(mixinClassInternal))
                .flatMap(refMap -> keysOf(name, descriptor).stream()
                        .map(key -> refMap.renameMemberExact(mixinClassInternal, key))
                        .flatMap(Optional::stream)
                        .map(mapped -> nameOfMapped(mapped, descriptor))
                        .flatMap(Optional::stream)
                        .findFirst());
    }

    /** 同一件事的三种键写法，按「最具体」到「最宽松」排；重复的不重复试。 */
    private static Set<String> keysOf(String name, String descriptor) {
        Set<String> keys = new LinkedHashSet<>();
        keys.add(name + descriptor);
        keys.add(name + ":" + descriptor);
        keys.add(name);
        return keys;
    }

    /**
     * 从映射结果里取名字：带描述符就核对它，只带名字就直接用（refmap 的「裸值」形态）。
     *
     * <p>描述符不符时返回空并继续试下一把键——这不是「成员不存在」，是「这条映射不是我们要的那一格」。
     */
    private static Optional<String> nameOfMapped(String mapped, String descriptor) {
        Optional<String> strict = MemberSelectorText.nameOf(mapped, descriptor);
        if (strict.isPresent()) {
            return strict;
        }
        if (MemberSelectorText.parse(mapped).isPresent()) {
            return Optional.empty();
        }
        return mapped.isBlank() ? Optional.empty() : Optional.of(mapped);
    }
}
