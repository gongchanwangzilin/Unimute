# P5 一页设计：成员命名空间（延迟前缀）+ 渲染单独一档

> 状态：**设计稿，未实现**。等 A4（落点冲突三态）合入后开工。
> 基线：`origin/main @ c0009e7ed`（A3 第一笔已合，`plan/**` 已存在）。
> 本文只写判据与落点，不改代码、不立契约；新增码一律标「需 L1 登记」，本文件不是码表。

---

## 0. 一句话

**默认一个名字都不改；只有在计划期判出「两个单元往同一个 owner 的同一个新成员上撞」时，才按确定性规则挑**一方**，
把它**自己**声明的那个成员与**它自己字节里对该成员的引用**一起改成 `前缀$原名`，另一侧与其余所有人一个字不动。
改名集合与改写集合的差集非空 → 加载期带码拒绝，绝不留到运行期 `NoSuchFieldError`。

渲染目标不进五档，**另开一列标记 + 摘要单独一节**，三查（线程亲和 / 初始化时序 / hook 顺序）任一不成立就出一行带码的风险。

---

## 1. 冲突检测点：计划期哪一步判

### 1.1 判据（成员身份键）

`MemberKey = (ownerInternalName, name, descriptor, kind)`，`kind ∈ {METHOD, FIELD}`。

- **名字 + 描述符两者都比**：只比名字会把重载（`foo()V` 与 `foo(I)V`）当成冲突——本项目已有实测教训
  （`HostMemberNames#mappedMember(owner, name, descriptor)` 的签名就是这条判据的唯一入口，见 `preflight/host/HostMemberNames.java`）。
- `owner` 用**投影后的内部名**（intermediary / 宿主名），不用模组编译时的名字：两侧来自不同加载器的制品
  在计划期已经过 `ModByteProjection`，用原始名比会把同一格算成两格。
- **只判「新增成员」**：已存在于 owner 及其父类型链上的成员不是「撞名字」，它归注入落点那一套（A4）。
  归属判据：`kind` 同键在 owner 的宿主索引（`preflight/host/HostClassIndex`）或任一单元自己的声明里**都不存在**，
  才进入本表。存在的那一半走 A4 的三态，不在这里重复判。

### 1.2 落点（文件/方法）

| 位置 | 现在做什么 | P5 加什么 |
| --- | --- | --- |
| `host/LoaderPipeline.java:1361` `preflight(List<UmIr.Mod>, InjectionTargetRegistry)` | 入口点参数预检 → `preflight.check(mods, host)`（`:1366`） | 在这两步**之间**插 `plan/MemberNamespacePlan.decide(...)`：批量作用域、在任何字节被改写之前产出改名表 |
| `preflight/MixinPreflight.java:319` `check(...)` | 落点解析（`InjectionTargetRegistry.Resolution.Member`，`:110`） | 不改；它继续管「注入点落在哪」，P5 管「新成员叫什么」 |
| `host/LoaderPipeline.java:1376` `load(...)` | 转换 → 依赖 → 预检 → 计划 | 改名表随 `Verdict.Planned` 一起交出去（`plan` 字段），供三个改写点消费 |

**为什么必须批量作用域**：冲突跨制品（模组 A 与模组 B 各往 `class_310` 加 `foo`），单个制品的 `planUniqueness`
（`host/LoaderPipeline.java:1158`）看不见另一半。这也是 P5 不能塞进 A3 那套 per-artifact 归一的理由。

### 1.3 「由我们裁决」= 谁被改

排序键直接复用 `host/LoadOrder.java` 的确定性全序（档位 → 依赖层深 → 制品文件名 → mod id，见 `LoadOrder.java:43-47`）：
**排序靠后的那一方被改**，靠前的一方保留原名。理由：靠前的一方是「被依赖 / 更基础」的那个，改动它影响面更大；
且这个键已经是项目里唯一被承认的确定性顺序，不再造第二个。

台账（进启动摘要「本次加载我们做了什么」）一行一条：

```
MEMBER_RENAMED owner=net/minecraft/class_310 member=foo()V from=mod_b to=mod_b$foo tier=ORDINARY reason=MEMBER_NAMESPACE_CONFLICT
```

---

## 2. 改名的落点与转义规则

### 2.1 改的是哪一层

**改的是「准备交给 `defineClass` 的那份字节」这一层，不是 IR、不是注册表。**

| 被改的字节 | 产出点 | 说明 |
| --- | --- | --- |
| 模组自己的类 | `host/ModByteProjection#project`（`official → intermediary` 之后） | 引用方通常在这里；改名表作为**第二个** `Remapper` 串在同一次 `ClassRemapper` 上 |
| 被加成员的「共享 owner」——原版类 | `host/RemappedGameClasses#rewrite` 的产物 + `inject/InjectionEngine.apply(...)`（`InjectionEngine.java:371/477`）之后的字节 | 声明在这里改；注入落点的 owner 名不变 |
| 被加成员的「共享 owner」——另一个模组的类 | 该 owner 所属单元的 `project` 产物 | 同第一行 |

不选 IR 的理由：IR 里没有「成员引用图」（`UmIr.Mod` 只有入口点/混入/依赖/未映射声明），要现造一遍；
不选注册表：注册表只装注册项 id，与成员名无关。

### 2.2 转义规则

```
renamed = <prefix> + "$" + <原名>
prefix  = 首选 modid（ASCII 化）；冲突/非法/已被占用 → unimute$<ASCII 化 modid>；再冲突 → unimute$<ASCII 化 modid>$<序号>
```

- **ASCII 化**：modid 允许 `[a-z0-9_.-]`，而 JVM 的 `UnqualifiedName` 只禁 `. ; [ /`（`-` 合法但不该出现在成员名里）。
  规则：`.` 与 `-` → `_`，其余原样；`a-z0-9_.-` 之外出现任何字符（理论上不该有）→ 整条改名降级为 `unimute$` 前缀并在台账里记 `escaped=1`。
- **与既有 `unimute$` 前缀隔离**：`unimute$` 是我们自己的保留前缀（垫片/生成成员已占用）。modid 恰好叫 `unimute` 时
  首选前缀会造成「模组伪装成我们」，因此 **`unimute` 这个 modid 一律直接落第二档**（`unimute$unimute$…`）。
- **不合法长度**：JVM 成员名上限 65535 字节（`CONSTANT_Utf8`），`原名 + 前缀` 超限 → 该条降级为 `unimute$<序号>` 并记 `truncated=1`。
  这是唯一允许截断原名的地方，且必须留痕。
- **`<init>` / `<clinit>` 永不改**：它们不是成员名，改名会破坏构造协议。

### 2.3 什么成员不许改（判据，不是偏好）

1. **覆写**：owner 的任一父类型/接口已有同 `name+descriptor` → 不改（改了就不覆写了）。判据用 `preflight/host/HostMemberNames` 的覆盖链。
2. **`@Shadow` 指向的声明**：它本来就指向别人的成员，矛盾在注入侧。
3. **接口默认方法 / 抽象成员**：被别的类实现着，改名会让实现方不再实现。
4. **原版自己的成员**：只改「本次加载新增的」，不改任何上游已存在的成员——这条同时是我们「不改名」默认值的守卫。

命中以上任一条时，该冲突**不是 P5 能解的**，按 A4 的结局处理（不同则交给玩家选择 / 记缺口），并出一行
`MEMBER_NAMESPACE_UNRESOLVABLE reason=<哪条>` 进摘要。

---

## 3. 引用重定向：形态与自证

### 3.1 用现有 ASM `Remapper` 那一套，不另造索引

```java
final class MemberNamespaceRemapper extends org.objectweb.asm.commons.Remapper {
    @Override public String mapMethodName(String owner, String name, String descriptor) { ... }
    @Override public String mapFieldName(String owner, String name, String descriptor) { ... }
    @Override public String mapRecordComponentName(String owner, String name, String descriptor) { ... }
}
```

- 复用理由：`host/ModByteProjection` 已经在用同一个形态（`OfficialNames extends Remapper`，覆盖 `map`/`mapMethodName`/`mapFieldName`），
  `host/GameClassRemap` 与 `preflight/host/HostRemapTable` 是同类产物。新造一套「成员引用索引」等于第二份判据，
  而两份判据迟早分叉（本项目已为此付过代价，见 `docs/dual-loader-split.md` §7 F5）。
- **链式顺序固定**：投影（官方名 → intermediary）在前，成员命名空间（intermediary 内的改名）在后。
  反过来的话第二跳会拿到官方名做 owner 键，命中率归零——与 `OfficialNames#mapMethodName` 里那条「描述符命名空间要对」的教训同型。
- **只改名字，不改描述符长度以外的东西**：引用改名不改指令长度，`StackMapTable` 与行号表原样保留（`ClassWriter(0)` 不重算），
  与 `ModByteProjection` 的边界条款一致。

### 3.2 「改名集合 ↔ 改写集合」的自证（漏改就在加载期拒绝）

三个集合，由**同一次遍历**产生（不许三处各扫一遍）：

| 集合 | 内容 | 来源 |
| --- | --- | --- |
| `PLANNED` | 计划期决定要改的 `(owner, name, desc, kind) → 新名` | `MemberNamespacePlan` |
| `DECLARED` | 改写后字节里**实际出现**的新名声明 | 改写后逐类扫 `visitField`/`visitMethod` |
| `REFERENCED` | 改写后字节里**仍指向原名**的引用 | 改写后逐类扫字段/方法指令 owner+name+desc、句柄、`ConstantDynamic` |

判据（三条，任一不成立 → `WrittenBytecodeInvalid` 同族的带码拒绝）：

1. `DECLARED ⊇ PLANNED`：计划要改的每一条都真的出现在某份改写后字节里。缺一条 = 说明我们的改写点没覆盖到那个 owner。
2. `REFERENCED ∩ PLANNED.keys = ∅`：**没有任何一份改写后字节还按原名引用被改的成员**。这一条就是「漏改一条就拒」。
3. `REFERENCED` 里指向「被改成员的 owner」但键不在 `PLANNED` 的条目，必须是**改名之外**的合法引用（例如 owner 自己的其它成员）；
   判不出来 → 记一行 `MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE`（风险，进摘要），不当成失败。

**新码（需 L1 登记）**：

| 码 | 形态 | 归因 | **产出点（唯一）** | 说明 |
| --- | --- | --- | --- | --- |
| `MEMBER_NAMESPACE_REFERENCE_STALE` | 拒绝 | `LOADER_DEFECT` | `MemberNamespaceVerifier.requireClean(...)`，被 `LoaderPipeline.preflight` 调用 | 判据 2 不成立：改写后仍有人按原名引用被改成员 |
| `MEMBER_NAMESPACE_DECLARATION_ABSENT` | 拒绝 | `LOADER_DEFECT` | 同上（同一次遍历的两条判据，不拆两处） | 判据 1 不成立：计划改了，输出里找不到那条声明 |
| `MEMBER_NAMESPACE_UNRESOLVABLE` | 风险/缺口（**不拒**） | `LOADER_DEFECT`（债） | `MemberNamespacePlan.decide` 里命中 §2.3 禁止项时逐条记 | 命中 §2.3 的四条禁止项，P5 不解，按 A4 结局走 |
| `MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE` | 风险（**不拒**） | `LOADER_DEFECT`（债） | `MemberNamespaceVerifier` 判据 3 判不出来时逐条记 | 判据 3 判不出来的引用 |
| `RENDER_THREAD_AFFINITY_UNPROVEN` | 风险（**不拒**，`--strict` 转拒绝） | `LOADER_DEFECT`（债） | `RenderTier.classify` 三查之①，一行一渲染单元 | 目标方法不在渲染线程入口名单里 |
| `RENDER_INIT_ORDER_UNPROVEN` | 风险（`--strict` 转拒绝） | `LOADER_DEFECT`（债） | `RenderTier.classify` 三查之② | 新成员可能在管线建立前被 `<clinit>` 触发 |
| `RENDER_HOOK_ORDER_UNDECIDED` | 风险（`--strict` 转拒绝） | `LOADER_DEFECT`（债） | `RenderTier.classify` 三查之③（吃 A4 落点键 + priority） | 同一渲染落点多条注入且未声明优先级 |

**「没有产出点的不登记」**：上表七条每条都点名了唯一产出点；开工时 `CodeLabels` / `Refusals.DECLARED_CODES` / `docs/refusal-codes.json`
三处登记必须与这张表一一对应，缺一处即不登记（项目既有 `const-drift` 判据）。

**这条自证的先例**：A1 的模组字节残留门（`host/ModByteResidueGate`，已合 `84bbaafd`）就是同一形态——
改写后扫一遍，命中就以 `WrittenBytecodeInvalid` 拒并带位置证据。P5 照抄这个形态，不新造失败通道。
（注意 A1 那条教训：**判据要能证伪**——「扰动输入后必须不合并 / 必须拒」的反例用例与正例同等必需。）

### 3.3 决策落盘：同一次冲突，跨运行必须改同一个人

**问题**：排序键是确定性的（§1.3），但玩家的模组集合会变（装/卸一件、改文件名）。今天改 A、明天改 B，同一个存档在两个版本
之间行为不同——玩家会读到两次不一样的启动摘要，而他什么都没改。所以「这一处冲突改谁」要落盘。

**复用 A4 已经在建的机制**（`host/arbitration/ArbitrationChoices`，形参见 `ArbitrationChoices.java:45-104`）：

- **指纹函数**：`ArbitrationChoices.fingerprintOf(kind, subject, rulesFingerprint, identities, overlapFingerprint)`（`:93-104`）。
  P5 的取值：`subject = <memberKey>`（`owner#name+desc`）、`identities = [unitA@ver#sha12, unitB@ver#sha12]`、`overlapFingerprint = ""`。
  需要一个 `ArbitrationFinding.Kind` 常量 `MEMBER_NAMESPACE_CONFLICT`（`ArbitrationFinding.java:40-55` 里今天没有）——
  **由 A4 落完后再加，本设计只用、不加**。
- **文件**：同目录 `config/unimute/`，**单独一个 `member-namespace.json`**，不改 `conflict-choices.json`。
  理由：那个文件的不变式是「每一条都是**玩家**选过的」。P5 的改名是**我们自己的默认裁定**，写进去会让
  `ArbitrationChoices` 的「上次选择」语义被污染，摘要那句「沿用上次选择」也会误导成「玩家选过」。
  **【已裁 · 2026-12-12 · Captain】** 单独文件，不写进 `conflict-choices.json`（理由同上：那条文件的不变式是「每条都是玩家选过的」）。
- **记录内容**：`fingerprint`、`kind="MEMBER_NAMESPACE_CONFLICT"`、`subject=<memberKey>`、`chose=<被改方 unitId>`、
  `renamedTo=<新名>`、`decidedAt`。沿用 `Choice` 的字段形态，`disabledArtifacts=[]`（改名不搬文件）。
- **沿用规则**：下次启动算出同一指纹 → 直接沿用 `chose`/`renamedTo`，并在摘要打一行
  `MEMBER_NAMESPACE_REUSED owner=… member=… to=… fingerprint=<前 8 位>`；**必须留痕**，否则玩家会以为今天又算了一次。
- **指纹不含字节 ⇒ 制品升级后仍可能命中**：这与 A4 的口径一致（玩家/我们的意思是「这一格改谁」，不是「改这段字节」），
  但要求 `renamedTo` 仍满足 §2.2 合法性与 §2.3 禁止项，不满足就**重新决定并整条覆盖**（记 `redecided=1`）。
- **文件读不出来**：按 A4 的既有做法——**当作空表**、带 A4 的码记一行、然后用 §1.3 的确定性规则重新决定。
  **不静默丢弃、不猜一个人、也不因为读不到就拒整组加载**（改名是我们自己的裁定，不是玩家的选择，没有「不许替他挑」那条约束）。

### 3.4 反射字符串在边界外

`Class.forName` / `getDeclaredField("foo")` 这类字符串常量**不在本设计的覆盖内**（与 `docs/dual-loader-split.md` §7 F2 同一条边界）。
被改成员若同时被字符串常量引用，我们查不出来——这一条在摘要里固定印一行：
`MEMBER_NAMESPACE_REFLECTIVE_UNKNOWN owners=<n>`，不假装判过。

---

## 4. 渲染档：判据、三查、与 A5 的关系

### 4.1 怎么判「这是渲染类目标」

两条**都算**，取并集：

1. **类名前缀（来自索引，不硬编码）**：owner 的 **mojmap 名**落在 `net/minecraft/client/renderer/**`（注意是
   `renderer`，不是 `render`——派活文本里的 `client/render/**` 是笔误，实测 1.20.1 该类行为 0）或 `com/mojang/blaze3d/**`。必须在 mojmap 侧判，再经 `HostNameMappings` 投影到
   intermediary——**下面四条是实测，不是推测**（数据源：`libs/maps/mojmap-intermediary-a577a487.tiny` 与
   `D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar`）：

   | 实测项 | 数字 |
   | --- | --- |
   | 映射表类行总数 | 7423 |
   | mojmap 前缀 `net/minecraft/client/render/` 的类行 | **0**（这个包在 1.20.1 不存在，写它就是 0 覆盖） |
   | mojmap 前缀 `net/minecraft/client/renderer/` 的类行 | 462 |
   | mojmap 前缀 `com/mojang/blaze3d/` 的类行 | 128 |
   | 上述 590 个渲染类里，**intermediary 名仍带 `client/renderer` 或 `blaze3d` 标记的** | **18** |
   | 于是按 intermediary 前缀判的**漏判率** | **572 / 590 = 97%** |

   具体一条：`com/mojang/blaze3d/Blaze3D → net/minecraft/class_3673`、`com/mojang/blaze3d/audio/Channel →
   net/minecraft/class_4224`、`com/mojang/blaze3d/systems/TimerQuery → net/minecraft/class_7168`——intermediary 名里
   看不出任何渲染标记。真实客户端 jar 里 blaze3d 有 23 个条目保持**明文**（`RenderSystem`、`GlStateManager` 及其 12 个嵌套、
   `TextureUtil`、`GlConst`、`GLX` 等），其余类走混淆名 + intermediary 行。

   **另一条必须写死的实测**：`com/mojang/blaze3d/systems/RenderSystem` 在映射表里**没有类行**
   （`grep -c $'^c\tcom/mojang/blaze3d/systems/RenderSystem\t'` → `0`；表里只有 `RenderSystem$1`、
   `RenderSystem$AutoStorageIndexBuffer` 两个嵌套）。所以**只从映射表生成 allowlist 会丢掉渲染线程判定的那个中心类**。
   结论：allowlist 必须取「映射表按 mojmap 前缀的行」∪「客户端 jar 里实际存在的明文渲染类」（后者由
   `preflight/host/HostClassIndex` 的 jar 索引给出，不是表）。
2. **管线替换声明**：单元 `provides`/`depends` 命中替换渲染管线的已知 modid（Sodium / Iris 及同族），或它的 mixin 目标落在
   上述类集合的**渲染入口方法**上（清单见 §4.4）。前者由 `UmIr.Mod.identity().provides()` 读，
   后者由 `InjectionTargetRegistry` 的解析结果读——不另立一张表。

判出来之后只是一个**标记**（`RenderTier.RENDER_TARGET`），不是拒绝、不是档位。

### 4.2 三查（各一条判据 + 一条码）

| 查 | 计划期能判什么 | 判不出来时 | 码（风险行，进「本次放弃/风险」） |
| --- | --- | --- | --- |
| **线程亲和** | 目标方法是否在我们的渲染线程入口名单里（名单由索引里 `RenderSystem` 的帧方法构成） | 不在名单 → 无法证明只在渲染线程被调用 | `RENDER_THREAD_AFFINITY_UNPROVEN` |
| **初始化时序** | 新成员是否会被 `<clinit>` 触发（字段带常量初值 / 静态方法引用）且 owner 在渲染管线建立**之前**初始化 | 判不出来 → 不声称证明 | `RENDER_INIT_ORDER_UNPROVEN` |
| **hook 顺序** | 同一渲染落点上有多条注入且没有声明优先级（A4 的落点键相同、`priority` 相同） | 无法定序 | `RENDER_HOOK_ORDER_UNDECIDED` |

三条都是**风险/缺口**（`Debt.LOADER_DEFECT` 债、默认继续加载），不是拒绝——与「默认宽松 + 响亮，`--strict` 才停」一致。
`--strict` 下这三条按 `LOADER_DEFECT` 转成拒绝（复用既有 strict 语义，不新增开关）。

**渲染类冲突在摘要里单独一节**：`summary.render` 一节，包含上面三条风险行 + 渲染档成员冲突（`MEMBER_RENAMED` 里 `render=1` 的那些），
不与普通缺口混排。判据：行首带 `render=` 的进这一节，其它进普通节——**按字段分流，不按人读的顺序分流**。

**三个风险码各要两条用例**（缺一按「从未触发过」处理）：
① 默认档下判据不成立 → **继续加载**，摘要 `summary.render` 节出现该码一行、退出码为 0/计划成功；
② `--strict` 下同一输入 → **转成拒绝**，`REFUSED` + 该码，且 `bucketOf == LOADER_DEFECT`。

### 4.4 渲染入口清单（第一版）：规模与假阴性

完整清单另存 `handoffs/p5-render-entry-list.md`（含实测命令与数字）。要点：

- **强判据层**：`com.mojang.blaze3d.systems.RenderSystem` 的线程判定与断言方法——实测该类在真实客户端 jar 上有 **255** 个成员，
  其中可直接当判据的是 `isOnRenderThread()` / `assertOnRenderThread()` / `isOnRenderThreadOrInit()` /
  `assertOnRenderThreadOrInit()` / `initRenderThread()` / `initRenderer(int,boolean)` 这一小组（`javap -p` 原文见清单附录）。
- **弱判据层**：mojmap 前缀 `net/minecraft/client/renderer/**`（462 类）+ `com/mojang/blaze3d/**`（128 类，其中 23 个在 jar 里是明文）。
- **规模**：590 类 + RenderSystem 的 255 个成员面。**这一笔不做「把 255 个成员逐个定为渲染入口」**——那是猜，不是判据。
- **假阴性风险（明写）**：Sodium / Iris 这类**替换整条渲染管线**的模组，大量调用不经 `RenderSystem`（它们有自己的线程/队列），
  所以「入口名单」对它们基本无效。因此对它们只认 §4.1 第 2 条（管线替换声明），**不许用入口名单去证明它们安全**。
- **决定【已裁 · 2026-12-12 · Captain】**：本笔按「**先接已知名单 + 明确标注覆盖不足**」落地（known-only），不放宽成「已覆盖」。名单 = 上面两层，摘要里固定带一行
  `render-entry-list coverage=known-only classes=590 entry-members=6 source=HostClassIndex+mapping-table`，
  不许写成「渲染目标已全面识别」。要转「全量接入」，先回答清单里 §5 的三个未验证项。

### 4.3 与 A5 五档怎么共存

**渲染是独立一列（正交轴），不是第六档。**

- 理由一：五档是**装载顺序**，渲染是**目标属性**。混进 `LoadOrder.Tier` 会让「渲染类但只是一件附属」没有位置，
  且 `LoadOrder.Tier` 的枚举序就是排序主键（`LoadOrder.java:53-78`），加一档等于改排序契约、改全部既有用例的期望。
- 理由二：用户口径要的是「单独成档**检测**」，检测与排序是两件事；摘要要的是「单独一节」。
- 落法：`LoadOrder` 不动；新增 `plan/RenderTier` 只做标记；排序键仍是那四项全序。渲染单元与普通单元同档时按原键排，
  摘要里按 `render=1` 分流成两节。**若将来要「渲染最后装」，那是改 `LoadOrder` 的一档插入，由主导者单独裁，不在本设计里夹带。**

---

## 5. 不做的事（写死）

1. **不全面改名**：默认零改名。全面改名会打断所有按名字的反射/序列化/数据包引用，收益为零、代价不可控。
2. **不拿「注入点冲突」（A4）替代「成员冲突」（P5）**：前者是「往同一个落点写两次」，后者是「两个人都要声明同一个新成员」。
   两件事的判据、结局、界面都不同；混用会把「等价注入可合并」错用成「同名成员可合并」。
3. **不改覆写/接口实现/`<init>`/`<clinit>`/`@Shadow` 目标**（§2.3）。
4. **不覆盖反射字符串**（§3.4，F2 边界）。
5. **不在装载期加去重层**：唯一性仍由计划期产生（A3 的既定口径）。
6. **不改 `LoadOrder.Tier`**（§4.3）。
7. **不为 P5 新造一条失败通道**：复用 `WrittenBytecodeInvalid` / `LoadRefusal` 两条既有出口。

---

## 6. 验收判据（开工时按这张表写用例）

**主验收（先跑这条，比 9 条正例更能证明「默认不改名」是真的）**

> 用 `scripts/corpus-1201.tsv`（46 行 = 表头 + **45 件**）跑完整个装载计划，断言 **`renamed=0`**：
> 摘要里零 `MEMBER_RENAMED` 行、`PLANNED` 为空。语料经 `scripts/fetch-corpus.sh` 按 sha512/sha256 核过再跑。
> 判据明文：**正常语料里不存在「两个单元往同一 owner 加同名同描述符成员」**；一旦 `renamed>0`，说明要么默认值破了、
> 要么判据把「不是新成员」算成了冲突——两者都必须先停下来查，不许把 `renamed>0` 当成功能生效。

| # | 判据 | 正例 | 证伪（扰动后必须不成立） |
| --- | --- | --- | --- |
| 1 | 无冲突 → 零改名 | 两个模组往**不同** owner 加同名成员：`PLANNED` 为空、摘要零 `MEMBER_RENAMED` 行 | 把其中一个 owner 改成同一个 → 必须出现改名 |
| 2 | 冲突 → 只改后装载一方 | 同 owner 同 `name+desc`：后者的声明变成 `mod_b$foo`，前者仍是 `foo` | 交换两件的文件名 → 被改的一方必须换成另一件（证明用的是排序键，不是入参顺序） |
| 3 | 重载不算冲突 | `foo()V` 与 `foo(I)V` 两件 → 零改名 | 把描述符改成相同 → 必须改名（证明比了描述符） |
| 4 | 引用一起改 | 被改成员在**同一单元**里有 3 处调用 → 3 处全变成新名，`REFERENCED ∩ PLANNED = ∅` | 手工从改名表里删一条（模拟漏改）→ `MEMBER_NAMESPACE_REFERENCE_STALE` 拒绝 |
| 5 | 覆写不改名 | 与父类型同 `name+desc` → 零改名并出 `MEMBER_NAMESPACE_UNRESOLVABLE` | 把父类型那一行从索引里去掉 → 必须开始改名（证明判据吃的是覆盖链） |
| 6 | 转义与保留前缀 | modid `mod-b` → `mod_b$foo`；modid `unimute` → `unimute$unimute$foo` | 构造「目标新名已被占用」→ 必须降级到第二档并记 `escaped` |
| 7 | 渲染标记与分流 | 目标落在 `net/minecraft/client/render/**` 的 mojmap 类 → `render=1`，摘要进 `summary.render` 节 | 换成 `com/mojang/blaze3d/**` 的类 → 仍必须 `render=1`（证明走的是 mojmap 侧判据） |
| 8 | 三查不假装 | 目标方法不在渲染线程名单 → 出 `RENDER_THREAD_AFFINITY_UNPROVEN` | 把该目标加进名单 → 该行必须消失（证明不是常量） |
| 9 | 确定性 | 同一输入两次、打乱 `modJars` 顺序 → 改名表与摘要逐字节相同 | 打乱输入顺序 → 结果不变（不是「碰巧一样」，是排序键全序） |
| 10 | 落盘沿用 | 第一次跑记录指纹与 `chose`；第二次跑（同一集合）→ 沿用、摘要出现 `MEMBER_NAMESPACE_REUSED` | 手工改坏记录里的 `renamedTo`（改成非法名）→ 必须 `redecided=1` 重新决定，不许沿用坏名 |
| 11 | `renamed=0`（主验收） | 45 件语料（`scripts/corpus-1201.tsv`）跑完 `renamed=0`、零 `MEMBER_RENAMED` | 往语料里塞一对「同 owner 同名同描述符新增成员」的夹具 → `renamed=1`（证明主验收不是常量） |

---

## 6.1 落地时写进 `docs/known-gaps.md` 的三行（原文，照抄）

> 照这几行写，让人看到「渲染档覆盖不全是**我们的选择**，不是疏忽」。P5 实现落地的那一笔同步写进缺口页；**本设计不预先写进
> `docs/known-gaps.md`**（功能还没落地，写了会变成一条没有产出点的缺口）。

1. **现状**：渲染档按 known-only 落地——覆盖 = `RenderSystem` 的 6 个入口成员 + 590 个类前缀（`client/renderer/**` 462 +
   `blaze3d/**` 128）。`RenderSystem` 在本项目的 mojmap→intermediary 映射表里**没有类行**，主来源是 jar 侧的 `HostClassIndex`。
2. **后果**：**Sodium / Iris 这类替换整条渲染管线的模组大量调用不经 `RenderSystem`**，入口名单对它们基本无效（对它们只认
   「管线替换声明」）。因此渲染冲突可能**未被发现**——不是我们放过的，是我们看不见的。
3. **消解条件**：① Sodium/Iris 真实调用面实测；② 上述 6 个入口成员在 45 件语料上各被引用过至少一次；③ 包前缀判据的误判率有数。
   三条齐了才转「全量接入」，缺一条就维持 known-only 并在摘要保留 `coverage=known-only` 那一行。

## 7. 依赖与风险

- **前置**：A4（落点冲突三态）合入。P5 把「不是成员冲突」的那一半交给 A4，接口是它的落点键；A4 未合时本设计只能做 §1 的成员表，结局无处交。
- **新码需 L1 登记**（本文件不是码表）：`MEMBER_NAMESPACE_*` 四条 + `RENDER_*` 三条，共七条。
- **未验证**：
  1. 「渲染线程入口名单」能否从现有索引完整生成——没数过 `RenderSystem` 在 1.20.1 上的方法数，也没核过名单的假阴性率；开工前要先出一张清单。
  2. 我们的 mixin 实现能不能安全地把「新增成员」的引用改掉而**不影响 `@Unique` 的语义**（`@Unique` 只是「不与目标原有成员重名」的声明，改名后仍然成立，但需要一条字节级用例证）。
  3. 反射字符串那条边界（§3.4）没有判据，只有一行固定摘要；这是设计接受的范围，不是遗漏。
