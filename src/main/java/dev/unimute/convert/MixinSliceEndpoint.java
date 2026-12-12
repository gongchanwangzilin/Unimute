package dev.unimute.convert;

import dev.unimute.ir.UmIr;

/**
 * 不解释的 {@code @Slice} 端点：转换期只判「这个端点该怎么处置」，不判「谁产出它」。
 *
 * <p>契约把这件事拆成两档，判据是<b>能不能从注解本身判断它写成了什么</b>：
 *
 * <ul>
 *   <li><b>形态我们不实现</b>（{@code @At("STORE")}、{@code @At("TAIL")} 这类注入点种类词）：
 *       上游合法、我们没把它做成区间边界——<b>我方债</b>。记一条缺口，这条注入整条不落地
 *       （<b>绝不</b>按全方法注入：那会把注入范围从一段放大到整个方法），制品其余部分照常转换。</li>
 *   <li><b>写法不成立</b>（种类词根本不是一个标识符，例如 {@code @At("HEAD TAIL")}、空串）：
 *       模组把声明写坏了，谁都读不懂——{@code MOD_DEFECT}，整件拒绝，码 {@code MIXIN_SLICE_MALFORMED}。</li>
 * </ul>
 *
 * <p><b>为什么「不认识的标识符」记缺口而不是拒绝</b>：{@code @At.value} 只能填注入点 id，而
 * {@code STORE} / {@code LOAD} 是上游 {@code @ModifyVariable} 的合法简写、{@code INVOKE_STRING} /
 * {@code INVOKE_ASSIGN} 是别的注入器的内置点——它们都是**合法的、只是我们没实现**。按「不认识就拒」
 * 判会把正常模组判死（误杀，本项目最贵的一类错），按缺口记只是那一条注入不生效，且台账里点得出名。
 *
 * <p><b>「端点指不到一条指令」「from 落在 to 之后」不在这里判</b>：那要读到目标方法的字节码才知道，
 * 由注入期按具体码判（{@code AT_*} 系列）。转换期只看得到注解里的字符串，判的就是「注解写成了什么」。
 *
 * <p><b>没写 {@code value} 的那种落在缺口一档</b>：{@link MixinClassReader} 把它记成 {@code UNSPECIFIED}，
 * 而它是个标识符，于是按「我们不认识的种类词」记债继续。<b>这是有意的保守</b>——
 * {@code @At} 还有一个 {@code id} 元素（指向前一个注入点），我们在转换期没有足够的事实分清
 * 「模组漏写了 value」与「一种我们还没实现的引用式写法」；判错这一侧会整件杀掉正常模组（误杀），
 * 判成缺口只是这一条注入不生效，台账里点得出名。
 */
public final class MixinSliceEndpoint {

    private MixinSliceEndpoint() {}

    /** 未解释的那一端：与 {@link UmIr.Slice#hasUnrecognized()} 同一判法，from 优先。 */
    public static UmIr.SliceAt unrecognized(UmIr.Slice slice) {
        if (slice.from() != null && slice.from().kind() == UmIr.SliceAtKind.UNRECOGNIZED) {
            return slice.from();
        }
        return slice.to();
    }

    /** {@code slice.from} / {@code slice.to}：证据里要点明是哪一端。 */
    public static String side(UmIr.Slice slice) {
        return unrecognized(slice) == slice.from() ? "slice.from" : "slice.to";
    }

    /**
     * 端点原文里的 {@code @At} 种类词。
     *
     * <p>{@link MixinClassReader} 把种类词与 {@code @At.target} 折在同一个槽里
     * （{@code "STORE target=…"}）；这里按它给出的分隔符取回种类词本身。
     */
    public static String kind(UmIr.SliceAt at) {
        String raw = at.target();
        int cut = raw.indexOf(MixinClassReader.UNRECOGNIZED_TARGET_SEPARATOR);
        return (cut < 0 ? raw : raw.substring(0, cut)).trim();
    }

    /**
     * 种类词是不是一个标识符——{@code @At.value} 的合法取值只能是注入点 id，而 id 是 ASCII 标识符。
     *
     * <p>只认 ASCII 是有意的：上游的注入点 id 全是 ASCII；非 ASCII 的取值不可能是其中之一。
     * 判成「不是标识符」的一侧走拒绝，所以这条判据要宽进（宁可少拒）：{@code _} 开头、含数字都算标识符。
     */
    public static boolean isKindToken(String kind) {
        if (kind.isEmpty()) {
            return false;
        }
        for (int i = 0; i < kind.length(); i++) {
            char c = kind.charAt(i);
            boolean ok = i == 0 ? isStart(c) : isStart(c) || (c >= '0' && c <= '9');
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean isStart(char c) {
        return c == '_' || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }
}
