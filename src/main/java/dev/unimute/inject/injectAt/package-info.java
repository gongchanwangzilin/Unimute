/**
 * {@code @注入点} 的字节码落地：把 {@link dev.unimute.inject.InjectionPlan} 变成真实的指令插入。
 *
 * <p>入口是 {@link dev.unimute.inject.injectAt.InjectTransform#apply(byte[], java.util.List,
 * dev.unimute.inject.injectAt.HandlerLookup)}：输入宿主类字节码、注入计划与处理器表，输出
 * {@link dev.unimute.inject.injectAt.TransformResult}——要么 {@code Transformed} 携带新字节码与写入点清单，
 * 要么 {@code Rejected} 携带全部拒绝记录。只要一条计划落不下去，整类不产出字节码（与 {@code CLS-006}
 * "转换要么完整要么拒绝"同一条纪律）。
 *
 * <h2>支持到哪里</h2>
 *
 * <table border="1">
 *   <caption>注入点能力</caption>
 *   <tr><th>注入点</th><th>写入位置</th><th>拒绝的情形</th></tr>
 *   <tr>
 *     <td>{@code HEAD}</td>
 *     <td>方法第一条真实指令之前</td>
 *     <td>{@code ordinal > 0}（HEAD 只有一处落点）</td>
 *   </tr>
 *   <tr>
 *     <td>{@code RETURN}</td>
 *     <td>每一条 {@code IRETURN/LRETURN/FRETURN/DRETURN/ARETURN/RETURN} 之前</td>
 *     <td>{@code ordinal} 越界；方法里没有 return</td>
 *   </tr>
 *   <tr>
 *     <td>{@code INVOKE}</td>
 *     <td>匹配 {@code at.target} 的调用指令之前</td>
 *     <td>target 缺失 / 畸形；目标方法里没有这个调用</td>
 *   </tr>
 *   <tr>
 *     <td>{@code TAIL} 及其它</td>
 *     <td>不写</td>
 *     <td>{@code AT_KIND_UNSUPPORTED}——不猜一个近似位置顶上</td>
 *   </tr>
 * </table>
 *
 * <h2>处理器约定与核对</h2>
 *
 * <p>v1 只以 {@code INVOKESTATIC} 调用处理器，因此处理器必须是 {@code static}、对宿主类可见，且描述符是
 * {@code ()V}。三条都对着 Mixin 类字节码核对（{@link HandlerTable}），不是照着计划文本相信：
 * 处理器不存在、非 static、不可见、形状不符，各自有独立拒绝码，不会等到运行期才变成
 * {@code NoSuchMethodError} / {@code IllegalAccessError} / {@code VerifyError}。
 *
 * <h2>为什么插入不破坏栈帧</h2>
 *
 * <p>写入的指令都是无参 {@code INVOKESTATIC}：不消耗也不产出栈上值，方法入口与 {@code return} 处的栈都是
 * 空的，所以原有 {@code max_stack} 与栈帧表继续成立，输出用 {@code ClassWriter(0)} 原样搬运。
 *
 * <h2>往返验证</h2>
 *
 * <p>{@code Transformed.sites} 记录每一处写入，测试的往返口径是"变换 → {@code ClassReader} 重新读回 →
 * 逐项断言指令存在且位置正确、数量与 sites 一致"；写入点清单因此不是注释，而是可对账的事实。
 */
package dev.unimute.inject.injectAt;
