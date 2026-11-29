/**
 * 注入注解到字节码变换的骨架：只把 Mixin 注解读成结构化计划，不做任何字节码改写。
 *
 * <p>入口是 {@link dev.unimute.inject.InjectionPlanParser#parse(byte[],
 * dev.unimute.inject.TargetMethodInventory)}：输入一个 Mixin 类的 class 字节码与宿主方法清单，
 * 输出 {@link dev.unimute.inject.InjectionPlanResult}——要么 {@code Accepted} 携带全部计划，
 * 要么 {@code Rejected} 携带全部拒绝记录。失败是结果的一部分，不是异常，也不是"跳过这一条继续跑"。
 *
 * <p>计划字段：{@code targetClass / targetMethod / targetDescriptor / kind / handler / at / sourceRef}。
 * 相对既有 UMIR 的 {@code InjectionTarget}，本骨架多出 {@code at}（{@code @At} 的注入点位置）与
 * 拆开的成员字段：UMIR v1 把注入点静默丢掉（{@code docs/neo-forge-capabilities.md} G5），
 * 这一步先把"丢掉了什么"变成可核对的字段，再谈写回 IR。
 *
 * <h2>每类注解支持到哪一步</h2>
 *
 * <table border="1">
 *   <caption>支持矩阵</caption>
 *   <tr><th>注解</th><th>选择器</th><th>支持的 {@code at}</th><th>本骨架拒绝的部分</th></tr>
 *   <tr>
 *     <td>{@code @Inject}</td>
 *     <td>{@code method}（必须带描述符）</td>
 *     <td>{@code HEAD / RETURN / TAIL / INVOKE}（{@code INVOKE} 必须带 {@code target}）</td>
 *     <td>{@code cancellable/require/locals/slice/constraints/id}；缺 {@code at}（不推断默认 HEAD）</td>
 *   </tr>
 *   <tr>
 *     <td>{@code @Redirect}</td>
 *     <td>{@code method}（必须带描述符）</td>
 *     <td>{@code INVOKE / FIELD / NEW}，三者都必须带 {@code target}</td>
 *     <td>{@code slice/require/expect/allow/constraints/id}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code @Overwrite}</td>
 *     <td>无（处理器方法自己就是目标）</td>
 *     <td>无注入点，{@code at} 为空</td>
 *     <td>任何注解元素</td>
 *   </tr>
 *   <tr>
 *     <td>{@code @ModifyArg}</td>
 *     <td>{@code method}（必须带描述符）</td>
 *     <td>仅 {@code INVOKE}，必须带 {@code target}</td>
 *     <td>{@code index}（计划无实参序号字段）、{@code slice} 等</td>
 *   </tr>
 *   <tr>
 *     <td>{@code @ModifyVariable}</td>
 *     <td>{@code method}（必须带描述符）</td>
 *     <td>{@code HEAD / STORE / LOAD / RETURN}</td>
 *     <td><b>部分支持</b>：{@code index/name/ordinal/print/argsOnly} 全部拒绝（计划无局部变量槽位字段）</td>
 *   </tr>
 *   <tr>
 *     <td>{@code @Accessor}</td>
 *     <td>{@code value}，省略时按 {@code get/is/set} 前缀从方法名推定</td>
 *     <td>无注入点，{@code at} 为空；生成桥方法写进目标类</td>
 *     <td>除 {@code value} 外的元素</td>
 *   </tr>
 *   <tr>
 *     <td>{@code @Invoker}</td>
 *     <td>{@code value}，省略时按 {@code call/invoke} 等前缀从方法名推定；目标是构造器时生成对象工厂</td>
 *     <td>无注入点，{@code at} 为空；生成转发桥方法写进目标类</td>
 *     <td>除 {@code value} 外的元素</td>
 *   </tr>
 * </table>
 *
 * <p>生成式成员（{@code @Accessor}/{@code @Invoker}）的落地在
 * {@link dev.unimute.inject.gen.GeneratedMemberTransform}：目标字段/方法按「名字 + 描述符」在<b>目标类自身的
 * 成员表</b>里找（与上游 {@code AccessorInfo.locate} 一致），找不到、描述符不符、静态形状不符、
 * 写 final 字段却没有 {@code @Mutable} 都是带码拒绝，不静默挑一个方向。
 *
 * <h2>目标核对</h2>
 *
 * <p>方法目标对着 {@link dev.unimute.inject.TargetMethodInventory} 逐条核对：类不在清单是
 * {@code TARGET_CLASS_ABSENT}，类在但成员不在是 {@code TARGET_METHOD_ABSENT}。清单只记录字节码里
 * 真实声明的方法，不推断继承、桥接或合成成员。生成式成员的存在性核对放在改写期——那一刻才拿得到
 * 目标类字节（解析期只有方法清单，没有字段表），核对与写字节在同一步里做，失败落成带码的台账行。
 *
 * <h2>本骨架不做的事</h2>
 *
 * <ul>
 *   <li>不改写字节码，不生成 Mixin 等价物，也不消费 {@code slice} 这类运行期上下文。</li>
 *   <li>不改 UMIR schema、不改预检注册表、不读 Mixin 配置：计划目前是 package 内的产物，
 *       接上 IR 与预检是后续步骤。</li>
 *   <li>不猜默认值：{@code @Inject} 缺 {@code at} 不按 HEAD 处理；{@code @Accessor}/{@code @Invoker}
 *       缺 {@code value} 时只按上游的前缀规则推导，推不出来就按"拒绝并写清理由"处理。</li>
 * </ul>
 */
package dev.unimute.inject;
