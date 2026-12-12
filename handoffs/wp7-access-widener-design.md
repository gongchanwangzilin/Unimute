# AW 应用路径（P0）：应用点、请求方身份、IR 传递维与前后对照

> 状态：设计稿，不含实现。对应 `docs/known-gaps.md` 三节「Access Widener 完全没有应用路径」。
> 一句话结论：**先让 AW 有应用点，再谈 transitive**。今天 `AccessWidenerView#of(...)` 在产品里零调用，
> 所以普通 `accessible` 与 `transitive-*` 一样不生效；这不是「少一个功能」，是后置崩溃。

## 1. 事实基线（设计的前提，可复核）

| 事实 | 证据 |
| --- | --- |
| 解析器只认三个裸词 | `convert/AccessWidenerFile.java:172-179`；`transitive-*` 落 `:94-99` 的 `unsupportedLines` |
| IR 无传递维 | `ir/UmIr.java:62` `enum AccessModifier { ACCESSIBLE, EXTENDABLE, MUTABLE }`；`:132` 声明记录只有三项 |
| 视图从未被构造 | `AccessWidenerView.of(...)` 在 `src/main/java` 零调用；`JarInjectionTargetRegistry` 十个构造点全传 `empty()`（`:282/292/760/853/874/907/980/997/1014`） |
| IR 声明无产品读者 | `UmIr.Identity#accessWideners()` 只有测试读（`UmIrFieldSlotsTest`、`RegistryAccessVerdictTest`） |
| 裁决档恒不产出 | `JarInjectionTargetRegistry:660-664` → `HostMemberAccess:91`，`widenedMember` 恒 false ⇒ `AccessVerdict.WIDENED` 从未出现 |
| **同族能力已有应用引擎** | Forge AT：`inject/at/AccessTransformerEngine.apply(internal, bytes)`，在 **定义期** 被 `HostClassLoader:895` 调用；编译视图里同族调用在 `CompileView:329-330` |

## 2. 应用点：跟 AT 走**定义期**，不走查询期

**为什么必须是定义期。** access widener 放宽的是**目标类自身的 access 位**，而最终裁决者是 JVM 的链接检查：
模组字节里 `getfield`/`invokestatic` 指向的类若仍是 `private`，JVM 在链接时抛 `IllegalAccessError`。
如果我们只在 `HostMemberAccess` 这一层回答「WIDENED」，我们的预检会显示成功，JVM 照样炸——
那就是「我们的报表说放行了，运行期死在模组身上」，比现在更糟（现在至少台账还写着 Unsupported）。

**落点（按现有 AT 的三处结构对齐）：**

1. **定义期**：`host/HostClassLoader` 在 `:895` 调 `AccessTransformerEngine.apply` 的同一位置，先做一次
   `AccessWidenerEngine.apply(internal, bytes, view)`：按视图把类/字段/方法的 access 位改成放宽后的值。
   ——这是唯一能让 JVM 真正放行的地方，也是 AT 已经证明可行的位置。
2. **编译视图**：`host/CompileView:329-330` 对 AT 做过同样的改写；AW 声明同样要在编译视图里生效，
   否则「编译期能过、运行期不能过」或反之。
3. **查询期（只做记账，不做裁决）**：`JarInjectionTargetRegistry#accessOf` / `HostMemberAccess#decide`
   继续给出 `WIDENED` 判定，但它的用途改成**启动摘要里那行 `access-widener applied=N`** 的依据，
   不承担「放不放行」的职责——放行由定义期的字节说了算。

**不做的事**：不给 `AccessWidenerView` 加第二份解析；不在 `convert/**` 里改字节（转换层只产出声明）；
不碰 `schema/`。

## 3. 请求方身份：能拿到什么、拿不到什么

**能拿到**：`DependencyGraph.Verdict#edges()`（`LoaderPipeline#load` 在依赖校验后手上有边表，A5 的
`ordered(...)` 已经在用同一份），加上每件制品的 `Identity#accessWideners()`，所以「谁声明了 AW、谁依赖它」
在装配层是**完整可算**的。

**拿不到（结构性）**：**请求方身份**。三处都不带 mod id——`JarInjectionTargetRegistry` 是全局单例式索引视图、
`HostMemberAccess.decide(index, wideners, owner, member)` 无请求方、注入查询口同样无请求方。
更根本的是：**我们只有一个宿主类空间**（`HostClassLoader` 定义一次、所有模组共享），所以「同一成员对 A 放宽、
对 B 不放宽」在字节层面无法表达——类只被定义一次。

**因此「只对依赖方传递」在共享类空间下不可实现**，只有两条路：

- **(a) 定义期全局放宽**：任何一件制品声明了 `accessible`/`transitive-accessible`，该成员对所有加载者都放宽
  （与上游在共享类空间里的实际效果接近：上游一旦把类放宽，同一个类加载器里的所有引用者都看得见）。
  代价：**比上游更宽松**，必须如实写进 known-gaps，并在启动摘要里逐条打印。
- **(b) 每制品独立类空间**：不做（内存与兼容代价远超收益）。

**建议选 (a)**，并把「不依赖它的制品不许拿到放宽」这条**降级为诊断**而不是执法：
`HostMemberAccess` 在给某制品 WIDENED 判定时，若该制品既不是声明者也不在依赖闭包里，就打一行
`access-widener borrowed from <声明者>`，**但不阻止**（阻止也拦不住 JVM——字节已经放宽了）。
这条诊断正好回答台账里「这件制品的放宽传给了谁」。

## 4. IR 里的传递维：`boolean transitive`（需契约 amendment，暂不动 schema）

- 形状：`AccessWidenerDeclaration` 加 `boolean transitive`（默认 false 的便捷构造器），排序键扩成
  `modifier → transitive → kind → target`，保证确定性。
- 为什么不加三个枚举值：`AccessWidenerView.classKey` 按 `modifier.name()` 存储，`TRANSITIVE_ACCESSIBLE`
  行**不会命中**现有 `ACCESSIBLE` 查询——静默不生效，比今天更糟（这条判断 Captain 已认可，留档备查）。
- 契约约束：`schema/umir-v1.schema.json:219` 是 `additionalProperties:false` + `required:[modifier,kind,target]`，
  `:236-243` 的 `modifier` 是封闭 enum。**加字段与加枚举值都要改 `schema/`，只有 `主` 能改。**
  按 Captain 口径：**没有消费者之前不进契约**——所以先落应用路径与解析，IR 维度随应用路径一起提 amendment。

## 5. 两条前后对照（第二条必须是真实制品级）

### 对照一：夹具（单测级，进 CI）

- 夹具：宿主夹具类 `probe/HostProbe` 里一个 `private` 字段/方法与一个包私有方法；模组声明
  `accessible field probe.HostProbe#secret`（以及一条 `transitive-accessible`）。
- **接上之前**：`JarInjectionTargetRegistry#accessOf("probe/HostProbe", "secret")` →
  `AccessVerdict.NOT_ACCESSIBLE`；启动摘要**没有** `access-widener applied=` 行；`WIDENED` 档 0 条。
- **接上之后**：同一次查询 → `WIDENED`；`HostClassLoader` 定义出的字节里该字段 `ACC_PRIVATE` 已变
  `ACC_PUBLIC`（ASM 读回来断言）；启动摘要 `access-widener applied=1`。
- 反例（防「近似泄漏」）：不声明 AW 的同类夹具，字段仍是 `ACC_PRIVATE`，`NOT_ACCESSIBLE` 不变——
  三类修饰符的**普通**语义不许因为 transitive 的实现而改变。

### 对照二：真实制品级（这条比任何单测都硬，需客户端 jar + 沙箱，不进 CI）

**挑件方法（可复现）**：
1. 扫 45 件语料里带 `*.accesswidener` 条目的制品（`SourceJar#entryNames()` 的 `META-INF/*.accesswidener`）；
2. 对每条声明，用宿主索引（`HostIndexJarBuilder` 产物）取目标的真实 access 位，**只保留目标确实非 public 的条目**——
   这条过滤是关键：目标本来就是 public 的 AW 声明证明不了任何事（放宽与否结果一样）；
3. 按「非 public 目标条数」排序，取最多的那一件作为对照制品，**记下制品名 + sha256**。

**执行办法（前后各一次，同一沙箱目录）**：
- 接上之前（当前 main）：`LoaderMain` 加载该制品 → 期望日志出现 `IllegalAccessError` / `NoSuchMethodError`，
  栈指向该模组；或用探针读到该成员时报错。**先证明「今天坏」，否则这条对照没有意义。**
- 接上之后：同一条命令行、同一制品 → 该错误消失，且启动摘要出现 `access-widener applied=N`（N = 该制品
  非 public 目标条数），`WIDENED` 台账逐条可查。
- 三样一起记：退出码 / 判决行 / 有无 `Exception in thread "main"`（仓库既有口径），缺一样记「没跑起来」。

## 6. 交付物与顺序

1. `preflight/host/AccessWidenerEngine`（新）+ `HostClassLoader:895` 与 `CompileView:329` 两个调用点；
2. 装配层把 `Identity#accessWideners()` 汇成 `AccessWidenerView.of(...)` 传进 `JarInjectionTargetRegistry`
   （替换掉十个 `empty()` 构造点里产品路径的那几个；测试专用构造器保留 `empty()` 并在名字上标明）；
3. `convert/AccessWidenerFile#modifierOf` 认 `transitive-` 前缀（解析层，`convert/**`）；
4. IR `boolean transitive` + `schema/` amendment（`主` 提，与应用路径同一批）；
5. 启动摘要一行 `access-widener applied=N transitive=M skipped=K`（`skipped` = 目标不在索引里/命名空间不符）；
6. 对照一进 CI；对照二写成 `records/` 下的一次真实运行记录（制品名 + sha + 前后两段日志）。

## 7. 已知限制（落地时同步进 `docs/known-gaps.md`）

- **共享类空间 ⇒ 放宽是全局的**：`transitive-*` 与普通声明在字节层面无差别，`compat` 上比上游宽松；
  不依赖声明者的制品也会拿到放宽，我们只能打印「借用了谁的放宽」，不能阻止（阻止也拦不住 JVM）。
- **AW 目标必须是宿主索引里的成员**：命名空间不符或目标查不到时，按既有口径记一条缺口并跳过，
  不许当成「已放宽」——那是把「应用不上」说成「应用了」。
