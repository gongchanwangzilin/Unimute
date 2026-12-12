# 已知缺口（当前轮）

> **判据（2026-12-12 起只有一个数）：`PASS ⇔ 该制品 `artifact … gaps=` 为 0`。**
> 这一个数由产品按**制品**从同一份欠账记录求并（`LoaderPipeline.recordDebt` → `artifactOutcomes()`），
> 转换期缺口、注入面那几轮的欠账都算在内；脚本只读它，不再数 `DEBT` 行、也不再从 `DEBT … 模组=` 重算。
> 观测另走独立一行 `debts total=/attributed=/unattributed=`（两数不等就是有欠账没归到件上，也不许让脚本去猜）。
> 逐件行还带 `surface=evaluated|skipped`：整批在依赖/转换阶段就被拒时预检一次都没跑，那一行的 `gaps=0`
> 说的是「我们没评过」而不是「它没有债」，这种行记 **`NOT_MEASURED`**（不进分子，也不并进 `NOT_RUN`）。
>
> - **已修（原「待修」那条判据缺陷）**：改之前 `balm-forge-1.20.1-7.3.44.jar` 逐件行写 `gaps=0`、日志里却有 32 条
>   `DEBT 放弃：…`，于是 **batch 判它 PASS、single 判它 PARTIAL——同一件两个判决**。根因：逐件行只数转换期缺口；
>   batch 侧按 `DEBT … 模组=<id>` 归件重算，而注入面那几轮的欠账行字段是 `clause=/subject=/detail=`，没有 `模组=`。
>   修法：欠账只有一处产生，逐件行按制品求并；两处重算全部删掉。
> - **本机产线自检（`single` 模式，`f31409d88` + 本笔，加载器 jar sha256 `ba564898e09be269f27779d4e0a1a7fc1e90735dd5d298b897df79ab98cf75fa`）**——
>   **这一组只算产线验证，不进发布说明、不当趋势；发布数字只认 CI 的 batch 结果（按分组，`NOT_MEASURED` 单列、不进分母也不进分子）**：
>   ```
>   ACCEPTANCE_BATCH group=all total=45 PLAN_OK=1 PLAN_PARTIAL=25 REFUSED_OURS=19 REFUSED_MOD=0 DID_NOT_RUN=0 NOT_MEASURED=0 plan_ok_rate=0.0222   (mode=single；该次运行早于本笔改名，原文打的是 PASS=1/PARTIAL=25，本笔只改类别名、不改判决)
>   ```
>   唯一 PASS 是 `cloth-config-11.1.136-forge.jar`；`balm-forge-1.20.1-7.3.44.jar` 由 PASS → `gaps=27`（等于它自己 27 条 `DEBT`）。
> - **本机整批（`batch` 模式，45 件一次装载）`batch exit=1`**（4 组 `MOD_ID_DUPLICATE` 在依赖阶段整组拒绝）：
>   `NOT_MEASURED=4 PARTIAL=33 REFUSED_OURS=8`，`debts total=2747 attributed=2747 unattributed=0 surface=skipped`——
>   **这一版整批不产生通过率**：注入面没评估，PASS 不成立（这正是本次要堵的形态）。
>   CI 的正式读数见本笔 PR 的 head 树（run id / sha 由交付报告给出）。
> - 缺口码分布（single 逐件日志诊断，**不进对外数字**）集中在 `UNIQUE_MEMBER_UNSUPPORTED` / `METADATA_KEY_UNSUPPORTED` /
>   `MIXIN_INJECTOR_UNSUPPORTED`，逐码表见 `handoffs/acceptance-runbook.md` §7。
>
**先读这一页，再看通过率。** 缺口是债，不是通过：`gaps>0` 的制品判决记 `REFUSED`（加载器自身的债），
不进通过率分子。只有四类算非加载器问题——模组冲突、模组重名、重复模组、不正常依赖。

每条都带码：码是唯一入口，报表按码聚合；码表在 `failure/CapabilityGapCodes`、
`failure/LedgerCodes`（注入台账，第三族）、`failure/Refusals`（制品级拒绝）。

## 缺口索引（26 条）

**这一节是下一轮派活的来源**：每条缺口都写成「怎么算修好 / 谁去修 / 怎么验证修好了」。
§一–§九 是原有叙述（成因、教训、修前读数），一字未删，只在每条前面加了 `<a id="g-NN"></a>` 锚点供本表跳转。

**状态只有三档**：

- `open` —— 缺口仍在，且下面有能判它的入口：跑入口就能看出修没修；
- `fixed(<sha> + 证据)` —— 已修，sha 与读数写在这一格的括注里，正文只留锚点；
- `无入口` —— 今天没有任何命令能证明它修好了。**这一档本身是债**，清单见下一节。

**证伪形态只写「跑哪条命令、看哪一行出现/不出现」**，不写「应能正常加载」。写不出这个形态的缺口，状态必然落到 `无入口`。

| 编号 | 一句话缺口 | 归属线程/层 | 证伪形态 | 验证入口 | 状态 |
| --- | --- | --- | --- | --- | --- |
| G-01 | 注入请求的字节码改写未落地：`@ModifyArg` / `@ModifyArgs` / `@ModifyConstant` 的参数与常量改写，以及 MixinExtras 族（`WrapOperation` / `ModifyExpressionValue` / `ModifyReturnValue` / `WrapMethod`）——两个码同属这一笔 | L4 `inject/**` | `UNIMUTE_TASKS="test" bash ~/.capy/work/unimute-build.sh . --tests '*ModifyArgAppliedShapeTest*' --tests '*InjectorMetaAnnotationsAreObservationsTest*'`：前者绿 = 参数改写已落地；后者仍把 `WrapOperation` 记成 `MIXIN_INJECTOR_UNSUPPORTED` = 第二半未修 | `src/test/java/dev/unimute/inject/arg/ModifyArgAppliedShapeTest.java` | open |
| G-02 | 上游启动插件阶段（`META-INF/services/…`）看见了但没有阶段可落 | L1 码 + L6 `boot/**` | 造一件带 `META-INF/services/cpw.mods.modlauncher.api.ITransformationService` 的探针启动一次：日志出现 `LAUNCH_PLUGIN_UNSUPPORTED` = 仍未修，出现插件执行行 = 修好。今天 `grep -rl LaunchPlugin src/test scripts` 为 0 | 无入口 | 无入口 |
| G-03 | 入口点描述符里的某类参数宿主提供不了实参 | L5 `host/**` | `--tests '*EntrypointArgumentProviderTest*'` 绿，且 `bash scripts/judge-corpus.sh` 逐件 `refusal` 行里 `ENTRYPOINT_ARGUMENT_UNSUPPORTED` 计数为 0 | `src/test/java/dev/unimute/host/EntrypointArgumentProviderTest.java` | open |
| G-04 | 成员级「加载器视野没覆盖到这个拼写」 | L3 `preflight/host/**` | 今天 `--tests '*ViewTargetCoverageUnprovenTest*'` 绿的是「未覆盖 → 产出该码」；修好后同一输入必须改判成 `MIXIN_TARGET_*_UNRESOLVED`（模组缺陷），该用例随之改断言 | 无入口 | 无入口 |
| G-05 | 类级「加载器说不了它在不在」 | L3 `preflight/host/**` | `--tests '*RealHostIndexTest*'` 的 `realHostIndexClearsClassUnresolvedForRealArtifacts` 绿，且 lithium 那 11 条 `class_` 目标在 `refusal` 行里归零 | `src/test/java/dev/unimute/preflight/host/RealHostIndexTest.java` | open |
| G-06 | 打包启动里没有仓库根，条款表取不到 | L1 `contract/**` | `bash scripts/entry-jar.sh dist/unimute-boot-0.1.0.jar` 之后在仓库外 `java -jar`：判决行仍带 `clause=` 且日志无 `CLAUSE_REGISTRY_UNAVAILABLE` = 修好，出现该码 = 仍缺 | 无入口 | 无入口 |
| G-07 | Forge 制品的 SRG 成员命名空间没投影到选择器与 `@Shadow` 成员 | L2 `convert/RefMap` + L3 | `bash scripts/judge-corpus.sh` 单跑 `touhoulittlemaid-1.5.3-forge`：`refusal` 行里 `MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN` 计数 0，且该件逐件 `gaps=0` | `scripts/judge-corpus.sh` | open |
| G-08 | 25 个真实客户端类没被 mojmap 覆盖（7436 → 7411） | L3 `preflight/host/**` | `--tests '*RealHostIndexTest*'` 的 `unmappedClassesAreWhyOneIndexServesOneNamespace`：25 个类各自贴齐「类事实 + 成员表 + 索引键」后该数归零；归零前任何「这个类不存在」的结论都要打折扣 | `src/test/java/dev/unimute/preflight/host/RealHostIndexTest.java` | open |
| G-09 | P5 命名空间：同单元重复事实、已带前缀的名字、存盘整份清理、裁定重复调用共同导致误改名 | L2 `plan/**` + `convert/member/**` | 判定面对 lithium / krypton / sodium 各跑一次：逐件行出现 `member-namespace … renamed=0`，且 `MEMBER_RENAMED` 与引用陈旧拒绝各 0 行；`--tests '*MemberNamespace*Test*'` 绿 | `src/test/java/dev/unimute/plan/MemberNamespaceIdempotenceTest.java` | fixed(ea9e61d2b + 三件 renamed=0) |
| G-10 | 方法体 `Code` 字节的直接比较需要自写 class 读取器（ASM 9.11.1 没有 `readBytecode`），今天只有类文件级 sha 快路径 | L4 `inject/**` | `grep -rn "readBytecode" src/main/java` 命中我们的读取器且被 A4 落点比较调用，同时一次双加载器注入的启动摘要出现快路径命中计数（今天这类输入必走归一化慢路径） | 无入口 | 无入口 |
| G-11 | 同一落点上两条不同注入的指令级合成（相同前缀 + 不同后缀合并成一段新代码） | L4 `inject/**` | 造一件两条 `@Inject` 打同一 `@At` 的探针模组（`scripts/probe-mod`）：日志里两条处理器的探针 token 都出现、且出现「合成」行；今天的结局只有「一份代码两个名字」或「玩家选择」 | 无入口 | 无入口 |
| G-12 | `LoadReport.abandonedLines()` / `CapabilityGap#carryReport` 只有测试在调（启动摘要、Mods 屏、`unimute-report.json` 应同源） | L1 `failure/**` + L5 消费 | `--tests '*FacadeGapReachesAbandonedSummaryTest*'` 绿，且一次真实启动的摘要出现「本次加载我们放弃了什么」节、内容与 `unimute-report.json` 同源；只有测试绿而摘要没有该节 = 仍未接 | `src/test/java/dev/unimute/host/FacadeGapReachesAbandonedSummaryTest.java` | open |
| G-13 | `convert/GapLedger#reconcile` 把声明总数写成 `carried + gaps.size()`，差值恒 0，对账从上线起没生效过 | L2 `convert/**` | 造一件「声明数 ≠ 携带数」的制品走 `LoaderPipeline`，reconcile 必须抛；今天同一输入不抛（恒等） | 无入口 | 无入口 |
| G-14 | `scripts/sandbox-run.sh` 把 `exit=1` 直接记 `refused`、不看判决行 → 崩溃与拒绝同形 | L6 `scripts/**` | 用一件已知崩溃的制品跑 `bash scripts/sandbox-run.sh <…>`：`SANDBOX_VERDICT` 行必须给 `verdict=CRASHED`（或 `DID_NOT_RUN`）；出现 `verdict=REFUSED` 而日志里没有 `refusal` 判决行 = 未修 | `scripts/sandbox-run.sh` | open |
| G-15 | 五档装载顺序第 1 档在生产路径恒为假阴性（`registersIntoVanillaRegistry` / `overridesVanillaData` 恒 `Signal.UNKNOWN`） | L5 `host/**` | 一次真实整批启动的摘要里第 1 档件数 > 0；今天 `--tests '*LoadOrderTest*'` 绿的正是「证据不足退第 3 档」，修好后该用例改判 | 无入口 | 无入口 |
| G-16 | 模组字节残留门的结局③（表里有映射、输出仍是原名 → `WRITTEN_BYTECODE_INVALID`）没在真实输入上分过类 | L5 `host/**` | 两代映射表拼接、绕过 `ModByteProjection.project` 的写字节路径、表退化三类中任一类真实或构造输入被它拒一次，附制品名 + sha + 台账原文 | 无入口 | 无入口 |
| G-17 | `PLAN_REGISTRATION_ID_TWICE` 在 `LoaderPipeline#planUniqueness` 上拿到的是空事实表，生产路径不可达 | L1 `plan/**` + L5 接线 | 造一件同一制品两个单元声称同一 `registryKey#namespace:path` 的制品走 `LoaderPipeline.convert → planUniqueness`，台账出现该码；今天传进去的是空表 | 无入口 | 无入口 |
| G-18 | 1.20.1 的 Forge 系身份分不清 Forge 与 NeoForge（三条候选判据全部落空） | L2 `convert/LoaderClaims` + L5 `adapt/identity` | `--tests '*ForgeLineIdentityTest*'` 绿，且同一制品的 `LoaderClaims.select` 结果与身份答复一致（`isForge()=true` / `isNeoForge()=false`，启动摘要带「身份推定 family=forge-line」行） | `src/test/java/dev/unimute/adapt/identity/ForgeLineIdentityTest.java` | open |
| G-19 | Access Widener：字节已放宽，判定档 `AccessVerdict.WIDENED` 从未产出（`AccessWidenerView#of` 无生产调用点） | L5 `host/**` + L4 `preflight/**` | 字节侧 `--tests '*AccessWidenerApplicationTest*'` 绿且摘要 `access-widener declared/applied/missed` 有读数；判定档在真实件上与 `JarInjectionTargetRegistry#accessOf` 输出里 `WIDENED` 计数非 0 | `src/test/java/dev/unimute/host/AccessWidenerApplicationTest.java` | open |
| G-20 | `net.neoforged` 身份查询垫片暂不实现 | L5 `adapt/**` | 语料扫 `INVOKESTATIC net/neoforged/fml/Platform.isNeoForge()Z` 是否出现在被调用方法体里：计数 > 0 = 触发条件成立（届时必须建），今天为 0；点号反射串不算 | 无入口 | 无入口 |
| G-21 | `LOADER_FAMILY_AMBIGUOUS` 的归档口径（我方债，不是 `MOD_CONFLICT` / `MOD_DEFECT`） | L1 码 + L2 `convert/ForgeLineGap` | `--tests '*ForgeLineGapTest*'` 绿，且报表里该码进缺口计数、命中件判 `PARTIALLY_EFFECTIVE` 而不是 `REFUSED` | `src/test/java/dev/unimute/convert/ForgeLineGapTest.java` | open |
| G-22 | 安装程序没在真实启动器上端到端验证过（全部判据都在 `@TempDir` 假实例上） | L6 `install/**` | 真实启动器：装一次 → 版本列表出现 `1.20.1-unimute` → 启动 → 日志出现 `UNIMUTE_ENTRY passThroughArguments=` 与 `mod-mappings tables=` 两行 | 无入口 | 无入口 |
| G-23 | `dev.unimute.semantic` 包与随包 `semantic/shape/*.json` 已删（#470），发行件不得带回来 | L1 / 主 | `bash scripts/check-dist-has-no-shape-assets.sh <dist.jar>` 退出 0；退出 2 = 没跑起来（不算过），退出 1 = 条目被带回来了 | `scripts/check-dist-has-no-shape-assets.sh` | open |
| G-24 | `coerceReturnType` / `captureTargetArgs` 无读者，`@Redirect` / `@ModifyArg` 处理器返回值不按签名强转 | L4 `inject/**` | 扫参评制品每条 `@Redirect` / `@ModifyArg` 处理器：`Type.getReturnType(handler.descriptor()) != Type.getReturnType(calledDescriptor)` 的条数 > 0 即触发，命中后引擎调用点必须生成 `CHECKCAST` / `I2J` 并有用例 | 无入口 | 无入口 |
| G-25 | 形状档案删除后的反向闸门（发行件里 `semantic/shape` 条目数必须为 0） | L6 `scripts/**` | `bash scripts/check-dist-has-no-shape-assets.sh <dist.jar>` 退出 0；有条目时退出 1 并逐条打印；缺产物退出 2 = 没跑起来 | `scripts/check-dist-has-no-shape-assets.sh` | open |
| G-26 | `ENTRYPOINT_INACCESSIBLE` 在当前运行形态不可达（`Constructor#trySetAccessible()` 对未命名模块里的类返回 true） | L5 `host/**` | `--tests '*PrivateConstructorEntrypointTest*'` 绿 = 仍不可达（断言 `Outcome.Ran`）；它变红 = 第一次真实触发，届时改为断言该码 | `src/test/java/dev/unimute/host/PrivateConstructorEntrypointTest.java` | open |

**读表须知三条**：

1. **G-01 是同一笔债的两个出口**（`ARG_TRANSFORM_UNIMPLEMENTED` 与 `MIXIN_INJECTOR_UNSUPPORTED`），派活时当一项，不要让这两行各被派一次。
2. **§四「明确不在范围内」不入表**：那是威胁模型声明，不是我们欠着的功能；硬塞进来会把「不在威胁模型内」读成「我们欠着」。
3. **`open` 不等于「本轮验过它还开着」**：本轮只做了索引，没有重跑每一条；文末「复核提示」列了叙述与今天的代码可能不符的三条。

## 无入口：12 条没有验证入口的缺口（下一轮派活的来源）

这 12 条今天**没有任何命令能证明它修好了**——它们要么只能由测试构造、要么需要一次真实运行而脚本还没有这一档。**这本身就是债**：一条没有入口的缺口，下一轮既不能判它修没修，也不能判它有没有回归。

| 编号 | 一句话缺口 | 缺什么入口 | 谁去建 |
| --- | --- | --- | --- |
| G-02 | 启动插件阶段看见了但没有阶段可落 | 带 `META-INF/services/…` 的探针 + 启动日志里找 `LAUNCH_PLUGIN_UNSUPPORTED` 的判据 | L6（`scripts/**` 起探针）+ L1（码） |
| G-04 | 成员级视野没覆盖到这个拼写 | 输入必须改判成 `MIXIN_TARGET_*_UNRESOLVED` 的对照用例（今天只有「未覆盖 → 产出该码」那一向） | L3 |
| G-06 | 打包启动里条款表取不到 | 仓库外跑 entry jar 的 harness（今天的用例只证明仓库内取得到表） | L6 + L1 |
| G-10 | `Code` 字节比较缺自写读取器 | 快路径命中计数要能从一次双加载器注入里读出来 | L4 |
| G-11 | 两条注入落在同一 `@At` 的指令级合成 | 一条「前缀 + 后缀不同」的探针模组与合成后行为断言 | L4 |
| G-13 | GapLedger 对账恒等 | 一件「声明数 ≠ 携带数」的制品，让 reconcile 真的抛一次 | L2 |
| G-15 | 装载顺序第 1 档恒为假阴性 | 生产侧两个证据源接上后，一次真实整批上的档位分布 | L5 |
| G-16 | 残留门结局③没分过类 | 一类可达输入（两代表拼接 / 绕过投影 / 表退化）与它被拒的台账 | L5 |
| G-17 | `PLAN_REGISTRATION_ID_TWICE` 生产不可达 | 「注册事实 → 单元」归属判据接上后的一件制品 | L1 + L5 |
| G-20 | `net.neoforged` 垫片暂不实现 | 语料扫「被调用方法体里的 `INVOKESTATIC net/neoforged/…`」的作业 | L2（扫）+ L5（建垫片） |
| G-22 | 安装程序没在真实启动器上跑过 | 一台装了官方 / PCL2 / HMCL 的机器与一次真实安装 + 启动 | L6（需要人配合） |
| G-24 | `coerceReturnType` 无读者 | 全语料扫「处理器返回类型 ≠ 被替换调用返回类型」的作业 | L4 |

## 复核提示（本轮索引时看到、未运行验证，不改状态）

索引过程里逐条核了入口是否存在，顺带看到三处**叙述与今天的代码可能不符**。本轮没有跑它们，所以状态照旧；下一轮第一条命令就该是这三条：

1. **G-01**：`src/test/java/dev/unimute/inject/arg/**` 已有 8 个类（`ModifyArgAppliedShapeTest`、`ModifyArgsTest`、`ModifyArgsIndexTest`、`ModifyConstantEngineTest`…）且带落地断言，§一 的「改写未实现」可能已过期。要么带 sha 改成 `fixed`，要么把这一行收窄到 MixinExtras 族。
2. **G-12**：`src/main/java/dev/unimute/host/HostLauncher.java:1073` 已经在调 `report.abandonedLines()`，注释自述「此前全仓只有测试在调」。同 G-01 处理。
3. **G-14**：`scripts/sandbox-run.sh` 现在把归因交给 `scripts/lib/verdict.sh`（脚本头写明 `DID_NOT_RUN` / `CRASHED` / `REFUSED` 三档），与 §三 那句「`:160` 把 `exit=1` 直接记 `refused`」不符；但没有跑过一件崩溃制品，所以仍记 `open`。

## 一、能力缺口（加载器自身的债）

<a id="g-01"></a>
- **`ARG_TRANSFORM_UNIMPLEMENTED` + `MIXIN_INJECTOR_UNSUPPORTED`（同一笔债的两个出口，派活当一项）**
  - 缺什么：`@ModifyArg` / `@ModifyArgs` / `@ModifyConstant` 一类的参数与常量变换；MixinExtras 注入族（`WrapOperation` / `ModifyExpressionValue` / `ModifyReturnValue` / `WrapMethod`）。
  - 现状：落点能解析、改写未实现，逐条记台账；MixinExtras 族 v1 只做五版原版注解，遇到即记缺口。
  - 消解条件：实现参数/常量改写并有字节码级正例；支持上述注解并落地字节码。

<a id="g-02"></a>
- **`LAUNCH_PLUGIN_UNSUPPORTED`**（上游启动插件，`META-INF/services/…`）
  - 现状：看见了但没有那个阶段，记缺口。消解条件：实现启动插件阶段。

<a id="g-03"></a>
- **`ENTRYPOINT_ARGUMENT_UNSUPPORTED`**（入口点描述符里的某类参数，宿主提供不了实参）
  - 现状：记缺口并继续。消解条件：宿主为该参数类型提供实参来源。

<a id="g-04"></a>
- **`MIXIN_TARGET_COVERAGE_UNPROVEN`**（成员级「加载器视野没覆盖到这个拼写」）
  - 现状：与类级那档分开，不合并。消解条件：成员投影覆盖该名字，转为可复查的否定。

<a id="g-05"></a>
- **`MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT`**（类级「加载器说不了它在不在」）
  - 现状：归加载器自身债务、继续加载。消解条件：索引在该命名空间上完整，转为 `…UNRESOLVED`（模组缺陷）。

<a id="g-06"></a>
- **`CLAUSE_REGISTRY_UNAVAILABLE`**（打包启动里没有仓库根，条款表取不到）
  - 现状：只影响「引用哪条条款」，拒绝记录照旧构造。消解条件：入口 jar 随包带 `contracts/clauses.json`。

## 二、真实语料上的已知缺口

<a id="g-07"></a>
- **Forge 制品的 SRG 成员命名空间**：`touhoulittlemaid-1.5.3-forge` 一件 10 条缺口，其中 9 条是
  SRG 名称没投影到选择器上（`MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN` 一族）。其余 44/45 件转换零缺口。
  消解条件：把 SRG→intermediary 的成员级映射套到选择器与 `@Shadow` 成员上。
<a id="g-08"></a>
- **mojmap 类覆盖 7436 → 7411**：真实客户端 jar 上有 25 个类没被 mojmap 覆盖（`RealHostIndexTest` 正面判据）。
  在这 25 个类名被贴出并查明之前，任何「这个类不存在」的结论都要打折扣。消解条件：这 25 个类各自
  有类事实 + 成员表 + 索引键三样证据。

<a id="g-09"></a>
### P5 命名空间：已修（2026-12-12）

**P5 命名空间：已修（合入 head `ea9e61d2b`，PR #480；判定面对 lithium / krypton / sodium 三件各跑一次，`renamed=0` 三件全中，`MEMBER_RENAMED` 与引用陈旧拒绝均 0 行）。** 修法：`@Shadow`/`@Overwrite`/`@Accessor`/`@Invoker` 记为宿主已有成员的重述、不计新增；事实按 `unit|owner#name+desc` 去重；裁定粒度改为单元且名字已带 `$` 不再套前缀；`preflight` 只裁定一次；存盘只增不删。

补充事实（测量口径）：`@Shadow` 被计入「新增成员」的原因是 `LoaderPipeline#collectMemberAdditions` 只跳过
`<init>` 与 `lambda$`；同一 `(unit, owner, member, kind)` 会按 `config × mixin × member × target` 重复入账；
`decide()` 在缺口轮次里会被重复调用，已安装的 `unimute$…` 名再套一层前缀。
上面那组 `renamed>0` 是**修前读数**（PR #460 合入的代码）；修法与三件 `renamed=0` 的读数见本节首段（PR #480，head `ea9e61d2b`）。
合入 ≠ 验收通过：本条就是把「合入」与「验收」分开记的那一格。

## 二·五、A4 注入落点：两笔待做（2026-12-12）

<a id="g-10"></a>
- **方法体 `Code` 字节的直接比较需要一个自写的 class 读取器**：用户口径的主判据是「先比方法体字节的 sha256」，
  而本仓 ASM 9.11.1 的 `ClassReader` 没有 `readBytecode(MethodNode)`（`javap` 只列
  `readBytecodeInstructionOffset`），取不到 `Code` 属性原文。今天的形态是
  **类文件级 sha 快路径 + 归一化慢路径**：类字节与成员键都相同（即同一个方法）才短路，
  否则逐条比归一化后的指令与操作数。
  为什么够用：判据仍是「代码是否一样」，语义上与 `Code` 字节比较等价（唯一的差别是类字节相同但成员不同时不短路——
  那是必须的，同一个类里两个不同处理器的类文件当然相同而方法体可以完全不同）。
  代价：双加载器上两份混入是**不同的类**，类字节必然不同，常见形态仍走慢路径，**不是 O(1)**。
  要拿到 O(1) 就得实现那个读取器（独立一笔）。
<a id="g-11"></a>
- **同一落点上两条不同注入的「指令级合成」**：一条指令只能被替换一次，第二条注入找不到可改目标，
  所以本层只做「代码相同 → 一份代码两个名字」与「代码不同 → 玩家选择」。
  「相同前缀 + 不同后缀合成一段新代码」需要指令级重写与语义等价校验，不是本层的重构。

## 三、加载器自己的不变量还没接进运行路径

这些不影响判决，但会让「听起来有据」变成「其实没人看」：

<a id="g-12"></a>
- `LoadReport.abandonedLines()` / `CapabilityGap#carryReport` 模型建好，只有测试在调；
  启动摘要与 Mods 屏要读同一份对象。
<a id="g-13"></a>
- `convert/GapLedger:343` 的 `reconcile` 把声明总数写成 `carried + gaps.size()`，
  那条「差值 ≠ 0 就抛」的不变量因此恒等于 0——**对账从上线起没生效过**，
  在此之前报表里的缺口数只当「代码算出来的值」，不当对过账的数。
<a id="g-14"></a>
- `scripts/sandbox-run.sh:160` 把 `exit=1` 直接记 `refused`、不看判决行 → 崩溃与拒绝同形。
  在这条修好之前，批量跑出来的「全部被拒」都要先怀疑脚本。
<a id="g-15"></a>
- **五档装载顺序的第 1 档（机制修改）在生产路径上恒为假阴性**（`host/LoadOrder`，PR #424 落地）。
  ① 第 1 档靠三条间接证据判：mixin 目标类属于原版 / 注册进原版注册表 / 制品带 `data/minecraft/**` 覆盖。
  后两条由 `LoadOrder.Evidence#registersIntoVanillaRegistry` / `#overridesVanillaData` 回答，
  **生产路径上恒为 `Signal.UNKNOWN`**：原版类索引要到预检阶段才建立（装配层手上只有本次加载的模组类集合
  `LoadClassSet`），注册点扫描要读模组字节（`RegistrySiteScanner` 在运行期扫描，不在排序期）。
  ② 后果：机制修改类模组退到第 3 档（普通），只留一行「证据不足，按普通档」。
  这一档错位的加载期影响**有限但不为零**：同目标上的织入先后由 mixin 优先级（`MixinClass#effectivePriority`）
  决定，不由档位决定，所以不会因此新造注入顺序错误；影响是「机制类模组失去了相对普通档的提前权」，
  以及第 1 档在整个报表里恒为 0 件——一个永远不产出的档位看起来像「这批模组都不是机制修改类」，那是假绿。
  第 5 档不受影响：它的判据是「目标类属于本次加载的另一件制品」，`LoadClassSet` 就能回答，生产上是真判据。
  ③ 消解条件：把两个证据源接成 `LoaderPipeline` 的入参——原版类集合取预检阶段已有的宿主类索引
  （`preflight/InjectionTargetRegistry` 一侧的类集合，或装配层传入的 `HostClassIndex`），
  注册扫描取 `host/RegistrySiteScanner` 在转换后对模组字节的静态预计。接口与落点见
  `handoffs/a5-evidence-sources.md`。

<a id="g-16"></a>
### 模组字节残留门的结局③（A1 / UNIM-154）：判决路径今天还没分过类

`host/ModByteResidueGate` 的「表里明明有映射、输出里却仍是原名 → `WRITTEN_BYTECODE_INVALID` 拒绝」这一档，
**目前在真实输入上一次都没分过类**。按「每加一条判决路径必须回答它在哪一次真实输入上分过类」这条口径，
它今天还只是纸上的分支，不许当成防线计入。

1. **为什么今天不可达**：投影走 `ClassRemapper`，它在每一个类型位置都会被调用（父类、接口、字段与方法描述符及签名、
   指令里的 owner/描述符、`LDC` 类常量、`invokedynamic` 的引导方法与参数），而门扫描的正是同一批位置。
   单跳表（`X→Y`）下「该换却没换」不会出现：投影成功时门必然沉默。
2. **什么条件下变可达**：① **两代映射表拼接**（`X→Y` 与 `Y→Z` 同时在一张表里，投影只做一跳，输出停在 `Y`）；
   ② **绕过投影器的写字节路径**（任何不经 `ModByteProjection.project` 直接 `defineClass` 的模组字节）；
   ③ **表退化**（`resolveClass` 说有映射而投影那一次查找没命中）。三类都不需要改门，门会直接拒。
3. **今天用什么证明证据格式**：`ModByteResidueGateTest#aMappedResidueIsRefusedWithClassMemberAndByteOffset`
   用两跳表（`ResourceKey→class_5321`、`class_5321→class_9999`）走产品路径 `ModByteProjection.project`
   构造出结局③，断言码、类名、成员位置、残留名、表里目标名与字节位置都在证据里；
   `#theGateRefusesAnUnprojectedMappedNameWithEvidence` 另用未投影字节直接对门验同一格式。
   反例是 `#aResidueTheTableDoesNotCoverIsNeverRefused`：同一处位置把「表里有没有」换成「没有」，结局必须变成缺口而不是拒绝。
4. **消解条件**：上面第 2 条里任一类真实输入被它拒过一次（附那次输入的制品名与 sha），这一条即从「纸上的分支」
   变成真实防线，届时从本页删除。

<a id="g-17"></a>
### 计划期唯一性：注册 id 那一档今天在生产路径上不可达（A3 / UNIM-162）

`PLAN_REGISTRATION_ID_TWICE`（`plan/PlanUniqueness`，归 `LOADER_DEFECT`）**今天只有用例能触发，生产路径不可达**。
按「每加一条判决路径必须回答它在哪一次真实输入上分过类」这条口径，它现在等于**这一档没有检查**，不许当成防线计入。

1. **现状**：识别器（`semantic/RegistrationRecognizer`）是按**类字节**认出「这个类要注册一项」，而它不知道
   那个类属于哪个装载单元——单元是按描述符声明切出来的（`convert/LoadUnits`），两者之间没有归属判据。
   于是 `host/LoaderPipeline#planUniqueness` 传给 `PlanUniqueness.apply` 的注册事实是**空表**。空表的意思是
   「没有注册事实要合并」，**不是**「合并过了、结果干净」；这句话同时写在调用点的注释里。
2. **后果**：同一个 `registryKey#namespace:path` 被同一制品的两个单元同时声称时，**不会**被拒（也不会被合并）——
   这一档在真实制品上今天等于没检查。**`SAME_BYTES` 那一档不受影响**：字节归一用的是这次读到的类条目字节，
   在 `planUniqueness` 里是真判据，`PlanUniquenessTest#threeDeclarationsOfOneJarCollapseToOneCodeCopy` 与
   `#byteIdenticalCodeKeepsOneOwnerAndSaysWhoSharesIt` 走的就是产品那条路。
   **同一个空事实表也让注入等价那一档（`PLAN_INJECTION_INCOMPARABLE`）保持「纸上的分支」**：它的产出点在 A4 的
   注入一致性判定那一笔，本笔只登记、不产出，也不进任何「已覆盖」统计。
3. **消解条件**：把「注册事实 → 单元」的归属判据接上（谁认领哪个注册项：按承载注册的那个类属于哪个单元的载荷清单，
   或按声明指针指向哪份描述符），然后以**一条真实或构造制品**让 `PLAN_REGISTRATION_ID_TWICE` 在生产路径
   （`LoaderPipeline.convert` → `planUniqueness`）真的产出一次，附上制品名与台账原文——这是「纸上的分支」
   变成真实防线的唯一凭据，届时从本页删除。

<a id="g-18"></a>
### 1.20.1 的 Forge 系身份分不清 Forge 与 NeoForge（UNIM-160 调查，2026-12-12）

1. **事实（逐字段原文见 `docs/real-mod-corpus.md` 同名小节）**：1.20.1 的 NeoForge（47.x）是 Forge 47.x 的分叉，
   两者共用 `META-INF/mods.toml`、共用 `net.minecraftforge` 包名、依赖里写的都是 `modId="forge"`。
   三条候选判据全部落空：
   - 依赖 modId 是 `neoforge`：**45 件语料 + 候选件 0 命中**（连 geckolib 的 neoforge 构建也写 `forge`）；
   - `loaderVersion` 区间：geckolib 的 neoforge 与 forge 构建都是 `"[47,)"`，其余件取 `*`/`[28,)`/`[32,)`/`[41,)`/`[46,)`/`[47,)`，与格式无关；
   - `net/neoforged/**`：**条目 0 个、常量池引用 0 个类**（45 件语料 + 候选件 46 个制品全扫）。
   唯一区分物是分发渠道标签（Modrinth/CurseForge、文件名里的 `neoforge`），属站外元数据，不能当字节证据。
2. **后果（为什么算债）**：唯一主导原则要求「加载器身份查询由我们按模组来源格式作答」。今天一件真实 NeoForge 1.20.1
   制品会被判成 `forge`（`LoaderClaims.select` → `format=forge by=evidence(E3)`），而**制品里确实没有任何字节能推翻这个判定**。
   危险不在于这个判定错，而在于它是**静默的**：如果将来某件真 NeoForge 件在运行期问 `isNeoForge()`，
   我们会答 false 而日志里没有任何痕迹说明「这条身份是推定的」。
3. **身份答复取法（本次结论，待实现）**：
   - `isForge()` → **true**；`isNeoForge()` → **false**，并在启动摘要里留一行
     「身份推定 family=forge-line（依据：描述符 mods.toml + 依赖 modId=forge；1.20.1 无 net.neoforged 判据）」。
   - **不答「两位都 true」**：1.20.1 的 NeoForge 件里没有一个类引用 `net.neoforged`（46 个制品实测），
     答 true 只会把模组推进一条我们没实现的 API 面，而且那正是模组会按它分支的地方。
   - 判据留给将来：若某件 1.20.1 制品**真的**引用了 `net/neoforged/**` 或声明 `modId="neoforge"`，那它超出本行；
     按能力缺口记债（我们的垫片没有 `net.neoforged` 面），不靠猜身份掩盖。
4. **消解条件**：`主` 在 `failure/CapabilityGapCodes` 登记一个「Forge 系身份不可分辨」的码（本包只做调查，
   不新增码、不改 `convert/**`/`adapt/**`）；随后 `LoaderClaims` 的判定结果带上「推定」标记，身份垫片按第 3 条作答，
   并由一条用例钉住「同一制品的 `select` 结果与身份答复一致」。

<a id="g-19"></a>
### Access Widener 完全没有应用路径（2026-12-12 立项为 P0）

1. **事实（三处静态证据）**：`preflight/host/AccessWidenerView#of(...)` 在 `src/main/java` **一次都没被调用**——
   `JarInjectionTargetRegistry` 的十个构造点全部传 `AccessWidenerView.empty()`（`:282/292/760/853/874/907/980/997/1014`）；
   `UmIr.Identity#accessWideners()` 在**产品侧零读者**（只有 `UmIrFieldSlotsTest`、`RegistryAccessVerdictTest` 读）；
   于是 `JarInjectionTargetRegistry#accessOf`（`:660-664`）→ `HostMemberAccess#decide`（`:91`）里 `widenedMember(...)`
   恒为 false，`AccessVerdict.WIDENED` 这一档**从未产出过**。另外 `convert/AccessWidenerFile#modifierOf`（`:172-179`）
   只认 `accessible|extendable|mutable`，语料里 828 条 `transitive-*`（`transitive-accessible` 811 /
   `transitive-extendable` 15 / `transitive-mutable` 2）走 `:94-99` 被记成 `ACCESS_WIDENER_UNSUPPORTED`。
2. **后果**：模组的 access widener **今天全被忽略**——普通 `accessible` 与 `transitive-*` 一样不生效，区别只是后者
   被记成「未实现」。真实后果是**后置崩溃**：模组靠 AW 才拿得到的私有/包私有成员，会在第一次链接时以
   `IllegalAccessError` / `NoSuchMethodError` 炸在运行期，栈指向模组，而我们交付的观感是「装上了、一碰就崩」。
   **教训（必须留档）：能力缺口挂在台账上会掩盖后置崩溃。** 828 条缺口让报表看起来只是「transitive 解析没做」，
   而事实是整条通路没有应用点——台账按码聚合只能回答「我们没做到哪一步」，回答不了「这个能力有没有接线」。
   以后凡是「解析成功但没人消费」的码，一律按后置崩溃候选处理。
3. **消解条件**：建「AW 应用路径」工作包（设计见 `handoffs/wp7-access-widener-design.md`）：
   ① 跟 Forge AT 一样在**定义期**（`HostClassLoader:895`）与编译视图（`CompileView:329-330`）应用放宽，
   让普通三类修饰符真正生效；② `transitive-*` 解析成基础修饰符 + 传递维（IR 维度随应用路径一起提 amendment，
   **没有消费者之前不进 `schema/`**）；③ 两类都生效后再谈按依赖方传递。落地判据 = 一件真实依赖 AW 的制品
   在接上前后有可对照的状态变化（`docs/known-gaps.md` 与 `records/` 各留一份证据）。
4. **已落地的那一半（2026-12-12，AW 应用路径第一批）**：`host/AccessWidenerEngine` 在
   `HostClassLoader`（定义原版类之前）与 `CompileView`（编译视图）两处按声明改写 access 位，
   `convert/AccessWidenerFile#modifierOf` 认 `transitive-` 前缀，IR `AccessWidenerDeclaration` 带 `transitive` 维
   （`schema/umir-v1.schema.json` 同步加 optional 字段）。**仍未接线的一半**：判定档
   （`JarInjectionTargetRegistry#accessOf` → `AccessVerdict.WIDENED`）没有变，仍然从未产出过——
   **字节已放宽、判定档未接线，这两句必须一起看**，否则会误以为 `WIDENED` 生效了。
5. **字节级对照已完成、游戏内未验（发布前必验项）**：AW 应用路径已落地并完成字节级对照——
   `libs/maps/official-mojmap-intermediary-d725f882.tiny`（sha256 `d725f882…`）把 38 个类级目标 remap 成
   intermediary 后，接上后 `changed=36/38`、`declared=700 applied=39 transitive-applied=22`，同一输入两次逐字节相等
   （`net/minecraft/class_1959$class_5482` access `0x30 → 0x31`）。**「游戏内 `IllegalAccessError` / `NoSuchMethodError`
   消失」这一层未验证，属发布前必验项**——它不能被「单测 + 字节证据」替代。
6. **已知盲区：判定档 `WIDENED` 仍未接线（不是漏做）**：现状 = **字节已放宽、判定档未接线**；后果 = **报表与预检看不到
   放宽状态**（`JarInjectionTargetRegistry#accessOf` 的 `AccessVerdict.WIDENED` 仍从未产出）。这是有意留给下一笔的接线，
   在它落地之前，任何「本次放宽了几条」只能从启动摘要的 `access-widener declared/applied/missed` 那一行读。
7. **代价（全局放宽，必须明说）**：我们只有一个宿主类空间，所以 `transitive-*` 与普通声明在字节层面同效。
   全局放宽意味着「**不依赖它的模组也可能拿到放宽**」，方向是**更宽松而不是更严**，**不会误杀**正常模组，
   但可能让某些模组走到上游不会走的路径。启动摘要里有一行 `access-widener: N 条 transitive 已全局放宽
   （上游只对依赖方生效）`，`docs/known-gaps.md` 这一节与 PR 正文同时留档。

## 四、明确不在范围内

威胁模型只覆盖①恶意/畸形模组输入（必须显式拒绝 + 有码 + 不崩溃）②正常模组不许误判。
**不在范围内**：需要改本地 `.jar`、伪造构建环境才能触发的形态（删校验器、替换重算链、篡改记录）——
不修，只写已知边界。这类「绕过」不算靶。

<a id="g-20"></a>
## 五、暂不实现：`net.minecraftforge/**` 的 NeoForge 身份查询垫片（2026-12-12 记）

1. **今天不建**：`Platform.isNeoForge()` / `net.neoforged.*` 这一层身份查询垫片**暂不新建**。理由是「没有消费者」：
   语料 45 件里对 `net/neoforged` 的引用只有 2 件，且都是**点号反射串**
   （`BadOptimizations` 的 `net.neoforged.fml.ModList` + `Class.forName`、`ModernFix`），
   没有一处是对上游身份 API 的**真实可达调用**；建一个没人调用的垫片只会扩大垫片面与审计面。
2. **触发条件（建它的唯一理由）**：语料里出现对 `net.neoforged` 身份查询的**真实可达调用**
   （例如 `INVOKESTATIC net/neoforged/fml/Platform.isNeoForge()Z` 出现在被调用的方法体里，
   而不是只在常量池/反射字符串里）。届时：先由 L5 补垫片、再由本笔的
   `adapt/identity/ForgeLineIdentity` 作答（`isForge()=true` / `isNeoForge()=false`）。
3. **判据怎么量**：`convert/NeoForgeIdentityReferences` 按引用计（含点号反射串），
   `ForgeLineGap` 只在「Forge 线装载 且 有引用」时给那一件记 `LOADER_FAMILY_AMBIGUOUS`。
   本条的「可达」与「按引用」是两个刻度，报数时不许混：引用数 ≥ 可达数。

<a id="g-21"></a>
## 六、`LOADER_FAMILY_AMBIGUOUS` 的归档口径（2026-12-12 记）

它是**能力债（我方）**：`CapabilityGapCodes.Code` 里的缺口码，落「我方债」那一栏——
**不是** `MOD_CONFLICT`、**不是** `MOD_DEFECT`。报表与对账时它进缺口计数，不进通过率分子；
命中它的制品判 `PARTIALLY_EFFECTIVE`（进了运行期、带缺口继续加载），不是 `REFUSED`。

<a id="g-22"></a>
## 七、安装程序未在真实启动器上端到端验证（2026-12-12 记）

**事实**：`dev/unimute/install/**` 的全部判据都在 `@TempDir` 里造的假实例上（官方 / PCL2 / HMCL 三套目录形态），
**没有**任何一次「在真实启动器里装一次、在它里面选到 `1.20.1-unimute` 并启动成功」的实测。
另外「目录只读」那条拒绝的反向用例只在类 Unix 上跑（Windows 上只读目录行为不可靠），**未在 Windows 上验过**。

**为什么现在不做**：真实启动器验证需要一台装有官方 / PCL2 / HMCL 的机器与一次真实启动；
它不影响「安装器的写入判据」（那些都有假实例用例），只影响「启动器端到端」这一格。

**触发条件（做它的唯一理由）**：第一次在真实启动器上分发安装程序之前，
在至少一个真实启动器上执行「装一次 → 版本列表出现 `1.20.1-unimute` → 启动 → 日志出现
`UNIMUTE_ENTRY passThroughArguments=…` 与 `mod-mappings tables=…` 两行」，把那次输出贴进本轮交付清单。

**对外口径**：`docs/installer-codes.md` 的「未验证」小节与 `RELEASE.md` 的安装程序一节写的是同一句话，
玩家第一次接触我们的东西时必须看得到它，不许只留在内部文档里。

<a id="g-23"></a>
## 八、`dev.unimute.semantic` 包与随包 shape JSON 已删（2026-12-12 记，UNIM-148）

**事实**：`src/main/java/dev/unimute/semantic/**`（`GapKind`、`Recognition`、`RegistrationAdapter`、
`RegistrationRecognizer`、`ShapeCatalog`、`ShapeProfile`）、`src/main/java/dev/unimute/ir/semantic/RegistrationIntent.java`
与 `src/main/resources/semantic/shape/{1.20.1/fabric,1.20.1/forge,1.21.1/neoforge}.json` **曾随包发运**，
但运行期与预检里**没有任何消费者**：

- `grep -rn "import dev.unimute.semantic" src/main/java` → 0 条；
- 运行期的注册链路是 `HostRunner → RegistrySiteScanner.scan(classBytes) → RegistryBridge.deferred/registerNow`，
  `RegistrationRecognizer` / `ShapeCatalog` / `RegistrationAdapter` 一个都不在链上；
- 全仓唯一读 `semantic/shape/*.json` 的是 `ShapeCatalog.load`（`getResourceAsStream`），
  而它唯一的调用方是测试 `BlockRegistrationAcrossLoadersTest`；
- `ir.semantic.RegistrationIntent` 同样零生产消费者，唯一提及是 `plan/RegistrationFact.java:9` 的一句 javadoc 类比。

**为什么删**：无消费者的残留会持续被审计器计成 `[unconsumed]`，也让人误以为形状知识已在链上生效——
报表里「我们认得注册形状」与实际能力不符。删的是**无消费者的残留，不是放弃形状知识**：
形状知识若将来要用，按需求重造，并带一条「谁在读」的用例（先有消费者，再有档案与识别器）。

**清掉的是什么，没清的是什么**：本次只删 `src/main` 的 7 个类与 3 份 JSON。
该测试也在本 PR 中一并删除：`src/test/java/dev/unimute/semantic/BlockRegistrationAcrossLoadersTest.java`，
它的 12 条冻结方法随之消失。它登记在 `contracts/frozen-files.json` 的 `testMethods` 与 `changes[204].added` 里，
所以这一笔由 `主` 的 `freezeContract` 记账：链条目 seq 267 记 **移除 1 / 新增 0 / 变更 0**，
删除声明见 `records/round19/removal-1905.json`（原始 sha256 `a08cbf749d77fcbdd5fa4f48a8fe88219efe63dd97665188b76c95e3567b9122`）。
**触发条件（重新造形状知识的唯一理由）**：出现一条**运行期**消费者需求——
例如宿主注册链路要在不执行字节码的前提下判定「这条注册语句产出的 intent 是什么」，
且该判定要有产品侧的调用点与用例；届时补齐 `intent` 记录 + 识别器 + 档案，并在同一次交付里给出消费点。
<a id="g-24"></a>
## 九、返回值强转（`coerceReturnType`）不生效（2026-12-12 记，审计 HIGH L-6）

**事实**：`org/spongepowered/asm/mixin/injection/code/Injector.InjectorData` 里 `coerceReturnType` /
`captureTargetArgs` 两个字段**没有任何读者**（`grep` 全仓只有声明与赋值）。上游的读者是注入器的字节码生成：
`@Redirect` / `@ModifyArg` 的处理器返回值按 `coerceReturnType` 强转、按 `captureTargetArgs` 截取实参。
所以声明了 `coerceReturnType=true` 的处理器，我们**不会**把返回值按它的签名强转。

**后果（这是最恶劣的一档失败形态）**：不报错、不缺功能、静默按错的类型走——校验器可能在改写后才炸，
也可能一路跑到调用方拿到一个类型不对的值。

**为什么不现在做**：接上它要在注入引擎的调用点生成 `CHECKCAST`/`I2J` 一类转换，并配「处理器返回类型 ≠ 被替换
指令返回类型」的真实制品用例；本批只有审计报告，没有一件真实制品被确认踩到这一条。
**此前这里挂过一个拟码 `INJECT_RETURN_UNCOERCED`，码表里并不存在——已删，不许再留这种承诺。**

**触发条件（可机械判定，只此一条即成立）**：存在一件参评真实制品，其中有一条 `@Redirect` / `@ModifyArg`
处理器满足

```
Type.getReturnType(handler.descriptor()) != Type.getReturnType(calledDescriptor)
```

——即「处理器声明的返回类型」与「被它替换的那条调用的返回类型」不同。这一条本身就是「我们静默按错类型走」的
充分条件，**不需要**再等一次崩溃或功能失效的观测；观测到失败只是把它从「债」提级为「优先债」。

判法（对每件制品、每个含上述注解的 Mixin 类各跑一次，输出即证据）：

```bash
# 列出所有 @Redirect/@ModifyArg 处理器及其返回类型；与目标调用返回类型的人工比对表放本轮报告里
bash ~/.capy/work/runlog.sh gap8 -- javap -p -c <artifact.jar>  # 处理器返回类型 = 描述符里 ) 之后那一段
```

命中之后在引擎的 `@Redirect`/`@ModifyArg` 调用点接 `coerce`，同批登记码，并在本文件这一节写「已消解 + 制品名 + sha」。

**对外口径**：属于「垫片语义边界」，进 `docs/known-gaps.md` 而不是进拒绝码表——它不是「我们判不了」，
是「我们没实现这一档转换」，而声明了它的模组在别的注入点上仍然正常工作。

<a id="g-25"></a>
## 九、形状档案删除后的反向闸门（#470，L-9）

§八 删掉了包与三份 `semantic/shape/*.json`。删掉之后需要一个**反向闸门**，否则它们将来可能被重新打进发行件而没人发现：

**判据**：发行件里 `semantic/shape` 条目数必须为 0。
**输入**：打包后的 dist 路径（`<dist.jar>`），不是源码树——单测看不见打包结果。
**命令**：`bash scripts/check-dist-has-no-shape-assets.sh <dist.jar>`；缺产物时退出码 2（「没跑起来」不算通过），有条目时逐条打印并退出 1。
**这条不等于「已覆盖」**：它只证明「这次打出来的包没带形状档案」，不证明任何运行期能力存在。

<a id="g-26"></a>
## 九、当前运行形态下不可达的判决分支

- **`ENTRYPOINT_INACCESSIBLE`（LOADER_DEFECT）**：入口构造器/方法存在但不可访问时使用。实测：`Constructor#trySetAccessible()` 对**未命名模块**里的类**返回 true**，所以 private 构造器的普通模组类照常实例化，该分支触发不了。
  - 证据用例：`src/test/java/dev/unimute/host/PrivateConstructorEntrypointTest.java`（断言 `Outcome.Ran`；它变红即说明运行形态变了、该分支第一次被真实触发，届时改为断言该码）。
  - **机械触发条件**：`Constructor#trySetAccessible()`（或 `Method#trySetAccessible()`）对入口类返回 `false`；等价形态是入口类落在**具名模块**或**隐藏类**里。
  - 按项目口径：本笔的产出点在当前形态下**未分过类**，不算验过。
