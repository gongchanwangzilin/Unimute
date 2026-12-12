# UMIR v2 差分草案（v1 → v2，**未冻结**）

> 状态：草案，等主导者看过再动 `schema/`。本文件不改任何 schema、不挂执行器，也不参与冻结；
> 定稿后按窗口冻结一次性收 `schema/umir-v2.schema.json` 与本文件。

前提（用户 2026-12-05 定）：**UMIR 就是原生输入**，Unimute 不发明第四种模组描述符。原生件指的是一份
符合 UMIR 的声明 + 类，由 Unimute 自己的格式装载；它不是「Fabric 模组的另一种写法」，而是**Unimute 这个加载器的一等输入**。
原生设计直接按 **26 版本的官方 API 名字**书写，再应用到旧版（1.20.1）：符号身份用官方名，版本差异由映射档
（`MappingProfile`）在装载时解析，**不写进 IR 字段**。

---

## 0. 一句话结论

v2 相对 v1 只有 **1 个枚举加值 + 2 个入口点字段 + 1 个来源枚举值 + 1 条版本分派规则**，
其余字段名、类型、必填性一律不动；v1 文档继续被读，且**不需要任何迁移**。

| 类别 | 变化 |
| --- | --- |
| 加值 | `sourceLoader` 增加 `UNIMUTE`；`origin.loader` 同步 |
| 加字段 | `entrypoints[].side`（可选，缺省取 `mod.side`）、`entrypoints[].order`（整数，原生件必填） |
| 加枚举值 | `RegistrationIntent.Provenance` 增加 `DECLARED`；`Binding.site` 允许 `文件:JSON指针` 形态 |
| 分派 | `umirVersion` 从 `const "1.0.0"` 变成「已知版本集合」：`1.0.0` 走 v1 schema，`2.0.0` 走 v2 schema，其它带码拒绝 |
| 不动 | `side`、`artifact`、`mod`、`mixins`、`dependencies`、`unmappedDeclarations`、`carriedDeclarations` |

---

## 1. 符号身份：26 官方名，版本无关（不新增字段）

IR 里出现的类名/成员名一律是**规范身份**，不是某个版本的映射名。v2 把这件事写死成一条判据：

1. 规范身份 = 26 版本的官方（Mojang 发布的）API 名；
2. 目标版本（1.20.1）的名字由 `MappingProfile` 解析，**只在解析层出现**，IR 里一个字节都不出现；
3. 解析不到不是「IR 写错了」，是**映射债**：带码（`*_UNRESOLVED`）归加载器自身，不许写成「这个类不存在」；
4. 「无混淆版本」（26+）必须能被表达成一份普通 profile（identity 映射），**不是特例分支**——
   谁在代码里写 `if (version == 26)` 谁就是在给下个版本加钱。

这条不改任何字段，但它决定了 v2 里 `entrypoints.target`、`mixins.targets`、`dependencies.modId` 的**值语义**，
所以写进 v2 文档正文，与字段表同级。

两条并行的落地路线（用户定「两条都排」）：

| 路线 | 内容 | 对 IR 的要求 |
| --- | --- | --- |
| A. API jar | 按 26 官方名出 Unimute 自己的 API jar 给新工程编译 | IR 不需要变 |
| B. 装载期翻译 | 装载时把 26 名翻到 1.20.1 | 需要 `MappingProfile` 能表达「26 官方名 → 1.20.1」这份档，且缺项要带码 |

---

## 2. `sourceLoader`：加 `UNIMUTE`

```diff
- "enum": ["FABRIC", "FORGE", "NEOFORGE"]
+ "enum": ["FABRIC", "FORGE", "NEOFORGE", "UNIMUTE"]
```

### 2.1 为什么是这个值，不是 `NATIVE`

这个字段回答的是「**这份制品按哪种格式装载**」，现有三个值都是**格式的所有者名**。`NATIVE` 描述的是
「相对于谁原生」，没有所有者：读的人拿 `NATIVE` 查不到规范在哪，而且本项目里 native 已经被
「native 方法 / 本地库」占了，同一个词两个意思。

`UNIMUTE` 与另外三个值同构：它是格式的所有者，`origin.loader` 里写它时读起来就是「这条声明出自这份 UMIR 描述符」。

### 2.2 原生需要它的三个地方

1. **`origin.loader`**：原生件每条声明的溯源必须能指回「出自 UMIR 描述符的哪个 JSON 指针」，
   而不是假装出自某份上游描述符。`origin.path` 是描述符文件名，`origin.pointer` 是 JSON 指针，天然适配。
2. **报表口径**：`LoadReport.Loader` 现在是 `FABRIC/FORGE/NEOFORGE/UNKNOWN`，`loaderOf()` 的默认分支落
   `UNKNOWN`——**不加值就会把每一件原生件静默算成「未知来源」**，这正是本项目反复踩的「查不到≠不存在」。
   必须同时加 `LoadReport.Loader.UNIMUTE`。
3. **垫片选择**：`ModClassLoader` 按 `sourceLoader` 决定给这件制品挂哪套兼容垫片。原生件不靠上游垫片，
   它是**Unimute 自己的 API**；`UNIMUTE` 这一档要写成「不挂上游垫片」，而不是落进默认分支。

`convert/classification/LoaderFamily` **不加**：那个枚举讲的是「这个制品属于哪个上游生态」，原生件不属于任何
上游生态。它不该进分类路径，进了反而会让「按原格式作答」这条判据失去意义（见待裁定 ②）。

---

## 3. `unmappedDeclarations`：不新增规则，v1 已经钉死

v1 schema 里这一栏本来就是 `required` + `maxItems: 0`，**非空在 schema 层就过不去**；`CLS-006` 的运行期检查
是第二道门。所以 v2 不需要为此加任何东西，只需要在文档里把语义说清：

- 转换来源（Fabric/Forge/NeoForge）：非空 ⇒ 拒绝加载，归 `LOADER_DEFECT`（「转换不完整」归加载器自身）；
- 原生来源：这一栏必须为空——但为空的**理由不同**：这里没有转换这一步，出现非空只可能是 Unimute 自己的描述符
  写坏了，归 `LOADER_DEFECT`，**不是** `MOD_DEFECT`。归错一次，玩家就会去找作者。
- `carriedDeclarations` 同理（原生件没有「认得但没承载」的中间态）。

---

## 4. 入口点：加两个字段，slot 枚举不动

v1 形状（`slot` + `className` + `methodName` + `descriptor` + `classEntry` + `origin`，可选 `sourceInterface` /
`methodReference`）对原生件**基本够用**：原生就是 Unimute 自己写的 Java，class + method + descriptor 是唯一定位形态。
缺的两件都不是形状问题，而是**装载语义**问题：

### 4.1 `entrypoints[].side`（可选，缺省取 `mod.side`）

原生件经常在同一个类里同时有客户端和服务端的入口（UI 初始化 vs 服务端事件表）。v1 只有整件侧别，
写死整件会让客户端入口在专用服上也执行、或者反过来。

- 缺省值 = `mod.side`（不是 `BOTH`）：缺省必须跟随模组声明，而不是把「没写」当成「两侧都跑」；
- 判定点不新增：仍在预检（`CLS-007` 那句「预检是侧别唯一的判定点」），只是判定粒度从整件细到单条入口；
- 不兼容时**不拒绝加载**，逐条记 `Plan.sideInapplicable`——与现有侧别口径一致。

### 4.2 `entrypoints[].order`（整数，原生件必填）

上游三族都有「声明顺序」这个隐含裁决（Fabric 按 json 数组顺序、Forge 按扫描顺序），原生件没有这个凭据。
不给显式次序键，`CLS-007`（转换输出确定性）在原生这条路上就没有落点：两个线程调度出两种初始化顺序，
而加载器的确定性判据只说「排序键固定」，没说键是什么。

- 排序键固定为 `(slot, order, className, methodName)`；
- 同一个 `(slot, order)` 下允许多条，靠后两个键定序——**不要求作者给全局唯一 order**，那是给作者添麻烦；
- 转换来源的 `order` 由转换器按声明顺序填，读起来与「原来的顺序」等价。

### 4.3 不做的两件

- **不加新 slot**：`PRE_LAUNCH / INIT / CLIENT_INIT / SERVER_INIT` 四档够覆盖现在的装配阶段；
  将来要加按 v2.x 增量走（加值是 additive，老读者读到未知 slot 带码拒绝，不许静默当成 INIT）。
- **不把事件订阅塞进入口点**：订阅是「注册意图」那一维的事（见 5.2），塞进入口点会让
  「入口执行了」与「订阅挂上了」两件事在同一张表里混成一个数。

---

## 5. 注册意图与依赖：现有形状够，只加一个来源枚举值

### 5.1 依赖 / 能力：`dependencies` + `Identity.provides` 够用

`Dependency(modId, kind, versionRange, origin)` 里的 `RECOMMENDS / SUGGESTS` 就是「可选依赖」，
`Identity.provides` 就是「我提供什么能力」，`BREAKS / CONFLICTS` 已经折进冲突仲裁。原生件不需要第四种 kind。

- `versionRange` 继续用 Maven 区间语法（`[1,)`、`[1.20.1,1.21)` 这类），`null` = 未声明；
- 唯一变化是 `origin.loader` 多一个 `UNIMUTE`；
- 「能力」不在 v2 新增字段：现在按 mod id 声明提供关系足够支撑 REQUIRED 判定。等真有「同一能力多提供者、
  需要选择」的需求再谈，**今天不加**。

### 5.2 `RegistrationIntent`：加 `Provenance.DECLARED`

现有三值 `LITERAL / CONSTANT_FIELD / SYNTHESIZED` 都在回答「这个值是从字节码里怎么推出来的」。
原生件的值是**作者写下来的**，塞进任何一个现有值都会让审计分不清「加载器推的」与「作者写的」——
这正是 `SYNTHESIZED` 当初存在的理由，不能反着用它。

```diff
  public enum Provenance {
      LITERAL, CONSTANT_FIELD, SYNTHESIZED,
+     DECLARED
  }
```

配套：`Binding.site` 在原生件里没有字节码偏移可指，允许 `描述符文件:JSON指针` 形态（与 `origin.pointer`
同一套指针语法），而不是硬编一个不存在的 `内部名:偏移`。

槽位（`REGISTRY / NAMESPACE / PATH / ID / VALUE / FACTORY`）不动。原生件若需要事件订阅、命令注册这类
「非注册表」意图，按「加槽位是 additive」在 v2.x 增，不在 2.0 一并猜。

---

## 6. 向后兼容

1. **两个版本两份 schema**：`schema/umir-v1.schema.json` 一个字节不改；v2 新文件 `schema/umir-v2.schema.json`，
   `umirVersion` 为 `const "2.0.0"`。
2. **读取端按版本分派**：已知集合 `{1.0.0, 2.0.0}`；集合外的版本带码拒绝（建议 `UMIR_VERSION_UNSUPPORTED`），
   **不猜、不降级**。这条要配两条用例：已知版本放行、未知版本拒绝并给码。
3. **v1 文档继续被读**：`docs/ir-spec-v1.md` 与 `IrSpecDocTest` 的字段表双向比对不动；v2 定稿后再写
   `docs/ir-spec-v2.md`（先把 schema 定下来，免得文档先漂）。
4. **v1 → v2 不需要迁移**：v2 是 v1 的超集，字段名/类型/必填性不变；也就是说旧转换器不改一行也能产出被 v2
   读取端接受的文档，只是 `sourceLoader` 不会是 `UNIMUTE`。
5. **冻结方式**：v2 落地时走一次窗口冻结，`schema/umir-v2.schema.json` 与 `docs/ir-spec-v2.md` 都进清单，
   理由串写「新增 N 项」并点名完整路径。

---

## 7. 风险与代价（先说清，不藏）

| 风险 | 后果 | 处置 |
| --- | --- | --- |
| `LoadReport.Loader` 不加值 | 原生件被算成 `UNKNOWN`，报表里凭空多一批「未知来源」 | 同一批改 `LoadReport.Loader` 与 `loaderOf()`，并加一条正反用例 |
| 26 名当规范身份但映射表缺项 | 症状是 `*_UNRESOLVED`，容易被当成「类不存在」 | 归因写「映射债 / 加载器自身」，并在启动摘要里成节列出 |
| `order` 变成事实上的全局排序义务 | 作者被逼着给全模组排序号 | 排序键带 `slot` 前缀，同 slot 内才比较；文档写明「同值合法」 |
| 原生件与上游垫片共存 | 原生件若也依赖 Forge 类型，垫片选择会含糊 | v2 先写死「原生件不挂上游垫片」，真需要时按显式声明加 |
| 「载入期 26→1.20.1 翻译」放大映射面 | 一处缺项 = 一类注入落空，且症状指向模组 | 翻译层只在 `MappingProfile` 内，缺项带码；不给运行期兜底 |

---

## 8. 主导者裁定（2026-12-05 已定，照此实现）

1. **值名 `UNIMUTE`**。理由：「NATIVE」描述的是类别，不是产出者；这个字段要答的是「这份 UMIR 是谁写下的」。
   同一句理由对 `origin.loader` 也成立。→ 已落进 `schema/umir-v2.schema.json` 的两处枚举。
2. **原生件不进 `LoaderFamily`**（生态分类只谈上游三族），但**加载器身份查询单独答**：
   - Unimute 自己的身份枚举里加 `UNIMUTE`，与三家并列但语义是「宿主自身」，不是第四家上游；
   - `Platform.isForge()` / `isFabric()` / `isNeoForge()` 对原生件**一律答 `false`**——没有上游加载器是事实，`false` 是答案不是缺省；
   - `Loader.getModContainer(id)` / `isModLoaded(id)` 这类**必须答**，答的是 Unimute 自己的容器（原生件也是模组，只是来源不同）。
   两类不许混：问「哪个上游加载器」答没有；问「有没有这个模组」照常答。
3. **`entrypoints[].order` 用整数**，排序键 `(slot, order, className, methodName)`。phase 列表给的是加载器暂时用不上的
   表达力，而这个键要解决的是**确定性**——原生件没有上游「声明顺序」可当隐含裁决，`CLS-007` 在这条路上靠它才有落点。

主导者追加的三条，已一并写进 spec 与 schema：

4. `LoadReport.Loader` 同批加 `UNIMUTE`，`loaderOf()` 不许落 `UNKNOWN`——「未知来源」与「原生来源」在报表里必须是两个值；
   已写进 `docs/ir-spec-v2.md` 第 0.2 节。
5. **v1 文档必须继续被读**：落 schema 时配一条用例，拿仓库里现有的 v1 样例喂 v2 解析器（用例随冻结批次一起进 `src/test`）。
6. `unmappedDeclarations` 的归因差别与两道门已写进 spec：schema 的 `maxItems: 0` 是结构门，`CLS-006` 是运行期第二道门；
   原生来源非空 ⇒ `LOADER_DEFECT`（Unimute 自己的描述符写坏了），**不是** `MOD_DEFECT`。

## 9. 下一步

`schema/umir-v2.schema.json` 与 `docs/ir-spec-v2.md` 已按上述裁定落好（本 PR），**未冻结**。
冻结批次要带的三样：新增 `schema/umir-v2.schema.json` 与 `docs/ir-spec-v2.md` 的清单条目（`docs/` 不在冻结根里，
只有 `schema/`、`contracts/`、`records/` 与登记在册的测试文件在册）、`LoadReport.Loader` 的改动、以及第 5 条要求的
「v1 样例喂 v2 解析器」用例。
