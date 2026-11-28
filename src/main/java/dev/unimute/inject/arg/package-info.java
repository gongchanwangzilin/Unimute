/**
 * 实参族注入注解的静态承载：{@code @Slice}、{@code @ModifyArg}、{@code @ModifyArgs}、
 * {@code @ModifyVariable}。
 *
 * <p>入口有两个，都是纯静态、不改写字节码：
 *
 * <ol>
 *   <li>{@link dev.unimute.inject.arg.ArgInjectionParser#parse(byte[])}：读 Mixin 类字节码，
 *       产出 {@link dev.unimute.inject.arg.ArgPlan} 或带码的拒绝；</li>
 *   <li>{@link dev.unimute.inject.arg.ArgPointResolver#resolve(dev.unimute.inject.arg.ArgPlan, byte[])}：
 *       把计划落到宿主字节码上，产出具体指令序号 {@link dev.unimute.inject.arg.ArgPoint} 或带码的拒绝。</li>
 * </ol>
 *
 * <h2>为什么 {@code @Slice} 不能"读到但忽略"</h2>
 *
 * <p>slice 限定的是"在方法的那一段里找注入点"。忽略 slice 不会报错，只会让查询范围放大到整个方法：
 * {@code ordinal=0} 从"getBuffer 之后的第一个 push"变成"方法里第一个 push"，渲染组那几条就会改到
 * 另一个缓冲区上——静默错。<b>不支持 Slice 的后果不是拒绝，是选错注入点。</b>
 * 因此本包的纪律是二选一：承载，或者拒绝并给码。
 *
 * <p>承载方式是：{@code from}/{@code to} 原样进 {@link dev.unimute.inject.arg.Slice}（端点保留
 * {@code ordinal}、说明符、{@code shift}），定位阶段按 Mixin {@code MethodSlice} 的闭区间语义求出
 * 指令区间，{@code at.ordinal} 在区间内计数。缺省端点与 Mixin 一致：{@code from=HEAD}、
 * {@code to=TAIL}；{@code slice.id} 对单查询注入器无意义，原样带在计划里便于溯源。
 *
 * <h2>每类注解支持到哪一步</h2>
 *
 * <table border="1">
 *   <caption>支持矩阵</caption>
 *   <tr><th>注解</th><th>承载的维度</th><th>拒绝的形态与码</th></tr>
 *   <tr>
 *     <td>{@code @ModifyArg}</td>
 *     <td>{@code at=INVOKE}（必须带描述符）；{@code index} 显式或 Mixin 的 {@code -1} 自动；
 *         {@code slice}</td>
 *     <td>{@code at=HEAD} → {@code AT_KIND_UNSUPPORTED}；index 越界/类型不符/自动不唯一 →
 *         {@code ARG_INDEX_*}；{@code target}/{@code require}/{@code expect}/{@code allow} →
 *         {@code SELECTOR_TARGET_ARRAY_UNSUPPORTED}/{@code ELEMENT_UNSUPPORTED}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code @ModifyArgs}</td>
 *     <td>{@code at=INVOKE}；{@code slice}；处理器形状 {@code void(Args)}</td>
 *     <td>非 {@code void(Args)} 的处理器 → {@code HANDLER_SHAPE_UNSUPPORTED}（不把别的形状猜成 Args 回调）</td>
 *   </tr>
 *   <tr>
 *     <td>{@code @ModifyVariable}</td>
 *     <td>{@code at=HEAD/RETURN/TAIL/INVOKE/FIELD/NEW/STORE/LOAD}；{@code ordinal > index > name > 隐式}
 *         的判别器优先级；{@code argsOnly}；{@code slice}</td>
 *     <td>{@code print=true} → {@code VARIABLE_PRINT_UNSUPPORTED}；没有 LocalVariableTable 时
 *         {@code ordinal}/{@code name}/隐式 → {@code VARIABLE_*_WITHOUT_LVT}；非形参槽位的 {@code index}
 *         在没有局部变量表时 → {@code VARIABLE_INDEX_WITHOUT_LVT}（无法核对类型）</td>
 *   </tr>
 * </table>
 *
 * <h2>明确的能力边界</h2>
 *
 * <ul>
 *   <li><b>不改写字节码</b>。本包只回答"改第几条指令、改第几个实参/哪个槽位"，处理器怎么被调用、
 *       栈怎么铺，是运行期的事；{@code @ModifyArg} 的处理器是否属于静/实例方法也不在这里判定。</li>
 *   <li><b>只认带描述符的 {@code at.target}</b>。缺描述符的名字匹配会把同名重载挑错，一律拒绝。</li>
 *   <li><b>不承载 {@code At.shift=BY}</b>：按 N 条指令平移会越过不确定数量的指令，只接受
 *       {@code NONE/BEFORE/AFTER}；{@code @ModifyArg}/{@code @ModifyArgs} 上的任何 shift 都拒绝，
 *       因为移离 INVOKE 之后就没有"被调用方法的实参"可改了。</li>
 *   <li><b>不推断 {@code @At.value} 的缺省值</b>。{@code @ModifyArg} 的 {@code at} 缺失直接拒绝，
 *       不按 Mixin 的某个版本推断成 HEAD。</li>
 *   <li><b>局部变量判别器需要证据</b>。{@code ordinal}/{@code name}/隐式都依赖 LocalVariableTable；
 *       映射过的宿主 jar 通常被剥掉调试信息，这时只有"槽位是方法形参"的 {@code index} 能落地，
 *       其余给出专用码而不是挑一个默认槽位。</li>
 * </ul>
 *
 * <p>本包不消费 {@code @Inject}/{@code @Redirect}/{@code @Overwrite}/{@code @Accessor}：
 * 那些注解归同级的其他模块，不在这里记成"未映射"，避免同一条注入被两条线各报一次。
 */
package dev.unimute.inject.arg;
