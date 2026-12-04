package dev.unimute.host.patch;

import dev.unimute.host.StaticMemberPatch;
import dev.unimute.inject.patch.ClassPatchAppender;
import dev.unimute.inject.patch.ForgeVanillaPatchTable;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 把「Forge 往原版类上补了哪些成员」这张表接到宿主的定义前机制上。
 *
 * <p><b>为什么需要这层胶水。</b>表（{@code inject/patch/ForgeVanillaPatchTable}）与追加器
 * （{@code ClassPatchAppender}）都已就位，机制 {@link StaticMemberPatch} 也已就位，但两者之间此前**没有任何调用**：
 * {@code StaticMemberPatch.install(...)} 零调用点、零实现，于是 {@code Installed.byClass} 永远是空表，
 * {@code Item#getEntityLifespan}、{@code BlockStateBase#getExpDrop} 这些「模组按 Forge 接口编译、调用落在原版类上」
 * 的成员一个都不会长出来——模组在链接期撞 {@code NoSuchMethodError}，而报错指向模组自己。
 *
 * <p><b>四态怎么处置</b>（{@link ClassPatchAppender.Result}）：
 * <ul>
 *   <li>{@code applied()} → 交新字节；</li>
 *   <li>{@code refused(...)}（{@code CLIENT_RENDER_TYPE_PATCH_ABSENT}：来源类没装配进来）→ **抛**，带同一个码。
 *       「跳过但算成功」是这一族里最坏的处置：类照常定义、调用在运行期炸、账算到模组头上；</li>
 *   <li>{@code skipped}（成员表为空 / 已是补丁后形态）→ 同样抛：首次定义一个类时出现这一档说明表或装配有错，
 *       而 {@link StaticMemberPatch#apply} 会把它判成「声明了却没补上」；两处判据要给出同一个结论，不许一处静默。</li>
 * </ul>
 *
 * <p><b>donor 从哪来</b>：查找函数由调用方给（测试里给合成字节；产品里读随入口 jar 发布的资源）。
 * 键就是表里 {@code Entry.donorClass()} 的形态（{@code dev/unimute/patch/donor/…}，带前缀、不是平铺），
 * 资源名在它后面补 {@code .class}——键的形态由表定，这里不另立一套。
 */
public final class ForgePatchMembers implements StaticMemberPatch {

    /** donor 产物的 provenance 清单：它在，说明本次分发**带了** donor；不在说明没生成。 */
    static final String DONOR_PROVENANCE = "META-INF/unimute-patch-donors.properties";


    private final Function<String, byte[]> donors;

    /**
     * @param donors 内部名（{@code Entry.donorClass()} 的形态，带 {@code dev/unimute/patch/donor/} 前缀）→ 字节；
     *               取不到**必须返回 {@code null}**，不许抛、不许给空数组（空数组会让追加器报「成员找不到」，
     *               而真正的原因是「来源没装配进来」——两件事的处置不同）
     */
    public ForgePatchMembers(Function<String, byte[]> donors) {
        this.donors = Objects.requireNonNull(donors, "donors");
    }

    @Override
    public Set<String> targetClasses() {
        return new LinkedHashSet<>(ForgeVanillaPatchTable.targetClasses());
    }

    @Override
    public byte[] patch(String internalName, byte[] original) {
        ClassPatchAppender.Result result = ForgeVanillaPatchTable.applyTo(internalName, original, donors);
        // 先判 skipped：表里「没有这一行」时 applyTo 会把原始字节原样回传，只看 applied() 会把
        // 「没轮到它补」误读成「补成功了」。
        if (result.skipped()) {
            throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": " + internalName
                    + " 被声明成静态成员补丁的目标类，追加器却跳过了（" + result.detail() + "）——"
                    + "两种来源都不许当成功：表里其实没有这一行（目标集与表不一致），或字节已是补丁后形态"
                    + "（首次定义不该出现）。跳过会让成员的缺失变成运行期的 NoSuchMethodError");
        }
        if (result.applied()) {
            return result.bytes();
        }
        throw new IllegalStateException(result.code() + ": " + internalName + " 补成员失败：" + result.detail());
    }

    /** 本次分发有没有带 donor 产物：判据是 provenance 清单在不在，不是「表里有几行」。 */
    public static boolean donorsBundled() {
        // 用类自己的 getResource：它由定义本类的加载器解析，不需要先拿到 loader 再判 null——
        // 那条 null 守卫只是在描述「bootstrap 加载器没有 loader」这件与判据无关的事。
        return ForgePatchMembers.class.getResource(DONOR_PROVENANCE) != null;
    }

    /**
     * 从入口 jar 的资源里取 donor。
     *
     * <p><b>取不到一律抛，不返回 null。</b>能走到这里的前提是 {@link #donorsBundled()} 为真：
     * provenance 说这次带了 donor，而表里那一行的条目却没有——那是**分发缺了条目**（我们自己的缺陷），
     * 不是「这一行不用补」。返回 null 会让 {@code ForgeVanillaPatchTable#applyTo} 把它记成
     * 「来源类没装配进来」的拒绝，两者听起来一样、修法完全不同。
     */
    public static Function<String, byte[]> bundledDonors() {
        return internalName -> {
            String resource = internalName.endsWith(".class") ? internalName : internalName + ".class";
            try (InputStream in = ForgePatchMembers.class.getResourceAsStream(resource)) {
                if (in == null) {
                    throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": 入口 jar 里有 donor 的 provenance 清单"
                            + "（" + DONOR_PROVENANCE + "），却没有表里那一行要的条目 " + resource
                            + "——分发漏了条目，不是「这一行不用补」");
                }
                return in.readAllBytes();
            } catch (IOException unreadable) {
                throw new IllegalStateException(CLIENT_RENDER_TYPE_PATCH_ABSENT + ": 读不动 donor 条目 " + resource
                        + "（provenance 说它有，字节却取不出来）", unreadable);
            }
        };
    }
}
