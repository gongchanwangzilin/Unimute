package dev.unimute.preflight.host;

import dev.unimute.failure.CrashDiagnostic;
import java.util.Objects;

/**
 * 「视图说这个类在，运行期加载器里却加载不到」——这是一个<b>内部不一致</b>，按加载器缺陷上报，
 * 并且必须把三个名字一起带出去。
 *
 * <p>为什么不能裸抛 {@code IllegalStateException}：这是我们能处的最迷惑的状态——我们相信它在，
 * 却拿不到它。裸抛会让 {@link CrashDiagnostic} 折成 {@code INTERNAL_DEFECT} 而<b>不带任何名字</b>，
 * 于是最需要证据的一次失败留下最没信息的一行。所以证据在异常身上：问的是什么名字、我们答成哪个内部名、
 * 用的哪套写法、在哪个加载器上失败，加上原始 {@code ClassNotFoundException} 作 cause。
 *
 * <p>码用 {@link CrashDiagnostic#CODE}（{@code INTERNAL_DEFECT}）：它是已登记的「我们自己的缺陷」出口，
 * 不进拒绝码表、不进 gaps 台账、不进通过率分母。更细的码（本文建议 {@code HOST_VIEW_LOADER_MISMATCH}）
 * 要由契约侧登记后才有产出点，登记之前不在这里编一个未登记的名字。
 */
public final class HostClassUnloadable extends IllegalStateException {

    /** 上报用的码：已登记的加载器自身缺陷出口。 */
    public static final String CODE = CrashDiagnostic.CODE;

    private static final long serialVersionUID = 1L;

    private final String requested;
    private final String internalName;
    private final String spelling;
    private final String loader;

    HostClassUnloadable(String requested, String internalName, String spelling, String loader, Throwable cause) {
        super("[" + CODE + "] 视图答 " + requested + " 在运行期是 " + internalName + "（提问写法 " + spelling
                + "），但加载器 " + loader + " 里加载不到它：视图与加载器不是同一份快照，这是加载器缺陷，"
                + "不是模组的问题；证据 " + evidenceOf(requested, internalName, spelling, loader), cause);
        this.requested = requested;
        this.internalName = internalName;
        this.spelling = spelling;
        this.loader = loader;
    }

    /** 调用方原本问的名字（可能是官方名、intermediary、混淆名，或 {@code L…;} 写法）。 */
    public String requested() {
        return requested;
    }

    /** 视图给出的索引条目键（内部名）。 */
    public String internalName() {
        return internalName;
    }

    /** 提问时用的那套写法。 */
    public String spelling() {
        return spelling;
    }

    /** 被问的那个加载器的描述（类名 + 名字，见 {@link HostClassBridge#describe(ClassLoader)}）。 */
    public String loader() {
        return loader;
    }

    /** 一行证据，原样进诊断行或日志：{@code code=… requested=… resolved=… spelling=… loader=…}。 */
    public String evidence() {
        return evidenceOf(requested, internalName, spelling, loader);
    }

    private static String evidenceOf(String requested, String internalName, String spelling, String loader) {
        return "code=" + CODE
                + " requested=" + requested
                + " resolved=" + internalName
                + " spelling=" + spelling
                + " loader=" + Objects.requireNonNullElse(loader, "?");
    }
}
