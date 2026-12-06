# XKX-91 界面文案：去掉第一人称（UNIM-132）

**只改口吻，不改行为**：本笔没有任何控制流、判据、计数、几何、码表改动；改的是玩家会读到的字符串字面量，以及一条扫这些字面量的闸门用例。

## 1. 口吻规则（本笔的执行口径）

1. 玩家可见字符串的主语只能是「加载器」「模组」「游戏」；`我们` / `我方` / `咱们` / `本宿主` 一律不许出现。
   英文同理（早期屏幕只有 ASCII 表）：`we` / `our` / `us` / `ours` 一并算第一人称。
2. 归属三档不混：加载器缺陷 → 文案指向加载器；模组缺陷 → 指向该模组；冲突 → 说清两边，不做软化。
   短标签（如 `加载器未做到`）与档位同向；三档固定长句的产出点在 `failure/**`（UNIM-129 面），本笔不重复实现。
3. 内部 javadoc / 注释不受限；闸门在取字面量之前先剥注释。

## 2. 命中清单（文件:行 · 原文 → 改成 · 归属档 · 为什么是这一档）

### 2.1 启动摘要（`host/LoaderMain`、`host/HostLauncher`、`host/HostBridge`）

| 位置 | 原文 | 改成 | 档 | 理由 |
| --- | --- | --- | --- | --- |
| `host/LoaderMain.java:782` | `=== 本次加载我们放弃了什么（共 N 条）===` | `=== 本次加载放弃了什么（共 N 条）===` | 加载器缺陷 | 这一节整节是加载器放弃的能力，主语是加载器，不是说话的人 |
| `host/LoaderMain.java:889` | `…；我们不替你挑边` | `…；加载器不替玩家挑边` | 冲突 | 冲突需要玩家裁决，处置主体是加载器；「挑边」的主语换成加载器后不再自我指涉 |
| `host/LoaderMain.java:899` | `玩家关窗或没有选择；我们不替你挑边` | `玩家关窗或没有选择；加载器不替玩家挑边` | 冲突 | 同上，两处必须同句（同一码两处出口） |
| `host/LoaderMain.java:737` | `放行前 trace 不自洽（这是我们自己的装配 bug，不是模组被拒）` | `…（这是加载器自身的装配缺陷，不是模组被拒）` | 加载器缺陷 | 这一句要把归因钉在加载器一侧，且不能写成模组缺陷 |
| `host/LoaderMain.java:555` | `依赖制品自有类的目标一律答 UNKNOWN（我方未证），不归模组` | `…（加载器未证实），不归模组` | 加载器缺陷 | 「未证实」是加载器的视野边界，不是任何一方写错 |
| `host/LoaderMain.java:2067` | `清单里有 N 条没解析成文件，我们没看全，不许据此判…` | `…加载器没有看全，不许据此判…` | 加载器缺陷 | 视野缺口归加载器 |
| `host/LoaderMain.java:2142` | `(对账缺失，按我方债计入分母)` | `(对账缺失，按加载器能力缺口计入分母)` | 加载器缺陷 | 债的持有者是加载器 |
| `host/LoaderMain.java:2149` | `" [我方债]"` | `" [加载器能力缺口]"` | 加载器缺陷 | 逐件明细行，与首行判决同一件事 |
| `host/LoaderMain.java:2152` | `(我方债：缺口未承载，按 REFUSED 计入通过率分母…)` | `(加载器能力缺口：缺口未承载…)` | 加载器缺陷 | 同上，母句与子句同改 |
| `host/HostLauncher.java:1008` | `…没有「我们没做到」的事）` | `…没有「加载器未做到」的事）` | 加载器缺陷 | 门面缺口归加载器 |
| `host/HostBridge.java:63` | `ATTRIBUTION_OURS = "我方未做到"` | `= "加载器未做到"` | 加载器缺陷 | 这是门面缺口行里 `attribution=` 的取值，玩家在摘要里读得到；档位不变 |

### 2.2 Mods 屏（`host/builtin`）

| 位置 | 原文 | 改成 | 档 | 理由 |
| --- | --- | --- | --- | --- |
| `host/builtin/LoadOutcomeModel.java:305` | `PARTIALLY_EFFECTIVE（我方债）` | `PARTIALLY_EFFECTIVE（加载器能力缺口）` | 加载器缺陷 | 「部分生效」= 进了运行期但带缺口，缺口是加载器的债，不是模组的 |
| `host/builtin/ModsScreen.java:870` | `Capabilities we gave up: N` | `Capabilities the loader could not apply: N` | 加载器缺陷 | 英文上屏行，`we` 是同一违规的英文形态 |

### 2.3 失败 / 崩溃页（`boot/ui`）

| 位置 | 原文 | 改成 | 档 | 理由 |
| --- | --- | --- | --- | --- |
| `boot/ui/BootFailure.java:210` | `我们自己的前提被破坏: ` | `加载器内部前提被破坏: ` | 加载器缺陷 | 崩溃页结论前缀，主语必须是加载器（这一档对应 `INTERNAL_DEFECT`） |
| `boot/ui/SplashText.java`（`EN.overlay`） | `loading: our panel stays on top until resources finish` | `loading: the loader panel stays on top until resources finish` | 加载器缺陷 | 启动窗口叠层说明，`our` 是英文第一人称 |

### 2.4 缺口提示那一行（`report/GapNotice`）

| 位置 | 原文 | 改成 | 档 | 理由 |
| --- | --- | --- | --- | --- |
| `report/GapNotice.java:130` | `这一件有没有缺口我们没算出来（不是「没有缺口」）` | `加载器没有算出这一件有没有缺口（不是「没有缺口」）` | 加载器缺陷 | 「算不出来」是加载器的视野缺口，必须明确归加载器，否则会被读成模组的错 |
| `report/GapNotice.java:131` | `功能是否正常我们还说不准，逐条原因见加载报告` | `加载器还无法判断功能是否正常，逐条原因见加载报告` | 加载器缺陷 | 同上，半句里也要有主语 |

> 说明：`GapNotice` 位于 `report/**`，不在任务书点名的 `host/**`、`boot/**` 两栏里，但「缺口提示那行（少了 N 项、还能玩）」正是这个类。
> 改动只有上面两条玩家句子，没有碰 `failure/**`、`contract/**`、`contracts/**`、`schema/**`、README/docs。

### 2.5 启动器别名（`boot/launcher`）

| 位置 | 原文 | 改成 | 档 | 理由 |
| --- | --- | --- | --- | --- |
| `boot/launcher/AliasAudit.java:70` | `启动器只会看到我们这一层` | `启动器只会看到加载器这一层` | 加载器缺陷 | PCL2 别名不完整时的拒绝理由，玩家读得到 |
| `boot/launcher/AliasAudit.java:81` | `mainClass 不是我们的入口: ` | `mainClass 不是加载器的入口: ` | 加载器缺陷 | 判据是「交付的入口不是本加载器的」，主语是加载器 |
| `boot/launcher/Pcl2VersionJson.java:155` | `我们的解析器不做继承合并，读不回这份 json` | `加载器不做继承合并，读不回这份 json` | 加载器缺陷 | 能力缺口归加载器 |

## 3. 命中计数

同一套字面量扫描（`host/**` + `boot/**`，剥注释后只取字符串字面量，命中 `我们/我方/咱们/本宿主`）：

| | 改前 | 改后 |
| --- | --- | --- |
| `host/**` + `boot/**` 玩家/诊断字面量命中（中文字面量扫描） | **113** | **97** |
| 其中闸门覆盖的四类玩家可见面（摘要 4 个方法体 / Mods 屏 / 失败页 / 缺口提示） | **13** | **0** |
| 闸门覆盖面里的英文字面量命中（`we`/`our`） | 2 | **0** |

按包（含注释外的字面量，同一套规则）：

| 包 | 改前 | 改后 |
| --- | --- | --- |
| `host/**` | 108 | 96 |
| `boot/**` | 5 | 2（`BootMain` 的两行开发者自证日志，不上屏、不受口吻规则约束） |
| `report/**` | 22 | 20 |

残留的 97 条都在 `host/**` 的**证据文本**里（缺口明细、异常消息、`--dump-*` 行的 reason），见第 7 节。

## 4. 五条代表性对照

1. **启动摘要节标题**（玩家第一眼看到的放弃清单）：
   `=== 本次加载我们放弃了什么（共 12 条）===` → `=== 本次加载放弃了什么（共 12 条）===`
2. **Mods 屏某一行的状态**（同一件制品的结论）：
   `create [forge] PARTIALLY_EFFECTIVE（我方债）` → `create [forge] PARTIALLY_EFFECTIVE（加载器能力缺口）`
3. **冲突拒绝理由**（玩家要据此决定装哪一件）：
   `玩家关窗或没有选择；我们不替你挑边` → `玩家关窗或没有选择；加载器不替玩家挑边`
4. **失败页结论前缀**（玩家贴给别人看的那一行）：
   `我们自己的前提被破坏: INTERNAL_DEFECT · …` → `加载器内部前提被破坏: INTERNAL_DEFECT · …`
5. **缺口提示那一行**（游戏内「还能玩」那半句的上半句）：
   `这一件有没有缺口我们没算出来（不是「没有缺口」）。功能是否正常我们还说不准，逐条原因见加载报告`
   → `加载器没有算出这一件有没有缺口（不是「没有缺口」）。加载器还无法判断功能是否正常，逐条原因见加载报告`

## 5. 闸门：`src/test/java/dev/unimute/ui/PlayerFacingCopyVoiceTest.java`

三条用例，两条正例一条反例组：

1. `playerFacingSurfacesSpeakInThirdPerson` —— 扫 10 个玩家可见类（整份字面量）＋ `LoaderMain` 的
   `printGaveUp` / `printPlanned` / `arbitrate` / `requireSelfConsistentTrace` 四个方法体；命中即失败，并点名
   `文件:行: 命中词: 原文`。同时自证「扫到了东西」：字面量总数 < 100 直接判失败，防止判据取错位置后空转变绿。
2. `theCheckerCatchesFirstPersonInBothLanguages`（**反例**）—— 中文「我们自己没接上」必须命中；英文
   `we could not wire this up` / `our panel stays on top` 必须命中；注释里的「我们自己」必须**不**命中；
   第三方口吻的「加载器还不支持这个注解」必须**不**命中。
3. `theMethodSliceOnlyCoversTheSummaryMethods`（**反例**）—— 同一句坏文案放进 `printGaveUp` 方法体必须命中，
   且取方法体必须停在方法结束处（不许把相邻开发者日志一起吞进来）。

`LoaderMain` 按方法体取而不按整文件取，是因为它同时承载大量开发者日志（如 `host-index … reason=…`），
那些是给开发者的证据，不在口吻规则约束内。这一取舍写在用例的 javadoc 里。

### PASSED 原行

**未取到**：本机停跑令（用户 2026-12-01 明令「本机不再跑任何 gradle」）下我不能跑 `./gradlew test`，
也不许起 JDK 进程单独跑 JUnit；CI 的默认步骤只有 `compileJava compileTestJava staticCheck`，不含测试。
因此本 PR 不附测试输出行，也不编一行替代它。等价的**预检**（同一套规则用独立脚本在树上跑一遍，不是 JUnit 输出）：

```
扫描面字面量 1016 条（10 个整类 + LoaderMain 4 个方法体），第一人称命中 0 条
```

需要 `主导者`/`审查员` 跑一次验收套件才有真正的 `PASSED` 原行。

## 6. 三处「码 ↔ 文案」一致性核对（不一致处只报，未自行统一）

同一个码在摘要、Mods 屏、失败页三处必须指同一件事。逐条核对结论：

- **一致**：码本身在三处都是同一个字符串常量（摘要的 `（码）`、Mods 屏 `code`、失败页 `facts.code()`），
  本笔一个码都没改、也没改码与文案的绑定。
- **不一致 ①（同一状态三套说法，未统一）**：
  同一件 `PARTIALLY_EFFECTIVE` 的制品 —
  摘要逐件行写 `[加载器能力缺口]`、Mods 屏行状态写 `PARTIALLY_EFFECTIVE（加载器能力缺口）`、
  启动画面卡片写 `已加载 · 部分生效`。三处语义相同、措辞不同；本笔按各自原句式只做了去第一人称，
  **没有合并成一套词**，等主导者裁定「以哪一处为准」。
- **不一致 ②（同一码的人话有三个来源，未统一）**：摘要只印 `码 + 声明`，不印人话句；Mods 屏印
  `LoadReport.Detail.detail()`（产出行写的证据句）；缺口提示与失败页印 `Buckets.place(code).sentence()`
  （`CodeLabels`）。同一码在两个界面上可能一句话不同。本笔不改变任何一处的取词来源。
- **不一致 ③（启动卡片「缺 …」清单比同一个数字短，未修）**：`SplashMods.gapsOf` 只收
  `GAP/REFUSED/NOT_REGISTERED/NOT_DISPATCHED`，而计数与 Mods 屏的 `gaps` 走 `LoadReportHandle.lost`
  （含 `LOCATED`/`SKIPPED`/`UNKNOWN`）。于是启动卡片上的「缺 N」条数可能大于后面列出来的条目。
  这是判据差异，不是文案问题，按「别自己统一」只报不改。

## 7. 残留（未改，共 97 处，全部在 `host/**`）

| 类别 | 数量 | 为什么本笔不改 |
| --- | --- | --- |
| 缺口明细 / 异常消息 / `--dump-*` reason 的证据文本 | 97 | 它们是 `归属/人话/证据/指引` 四段里的**证据**一半，与码一一绑定；`EventWiringTest`、`RegistryReadbackReconciliationTest` 两条冻结用例直接钉住其中两条（`不是模组写错了`、`不是模组写错`）。整批改口吻需要 `主` 同一批改这两条断言，属下一笔 |

另外（不在本笔范围，转交）：

- `failure/**` 里玩家可见的字面量仍有 **165** 处第一人称（`CodeLabels` 的 `请把日志里的阶段名报给我们`、
  `CapabilityGapCodes` 的说明句等）——那是 UNIM-129 的面，本笔一字节未动。
- 三档固定长句（`这是加载器的问题，请向加载器开发者报告` / `这是模组 <id> 的问题，请向该模组作者报告` /
  `<A> 与 <B> 冲突，无法同时加载`）目前尚未在 `CodeLabels`/`Buckets` 落地，需要 UNIM-129 在拒绝码文案那一笔里定稿。

## 8. 需要协调的一处（红不在笔内，在断言里）

本笔按任务书改了四类玩家文案，其中三条**冻结测试断言钉的是旧文案**（`src/test` 整棵树在
`contracts/frozen-files.json` 的冻结根里，层线程不许改）：

| 文件:行 | 断言 | 需改成 |
| --- | --- | --- |
| `src/test/java/dev/unimute/boot/ui/BootFailureTest.java:116` | `.contains("我们自己的前提被破坏")` | `.contains("加载器内部前提被破坏")` |
| `src/test/java/dev/unimute/host/builtin/LoadOutcomeModelTest.java:98` | `assertEquals("PARTIALLY_EFFECTIVE（我方债）", …)` | `"PARTIALLY_EFFECTIVE（加载器能力缺口）"` |
| `src/test/java/dev/unimute/report/GapNoticeTest.java:76` | 期望行含 `这一件有没有缺口我们没算出来` / `功能是否正常我们还说不准` | 换成第 2.4 节的新文案 |
| `src/test/java/dev/unimute/boot/launcher/VersionMergeTest.java:146` | `.contains("mainClass 不是我们的入口")` | `.contains("mainClass 不是加载器的入口")` |

改字面量、不改判据。请 `主` 在合并批里与 `freezeContract` 一起收；本笔不动这四行。

CI（run 47633940703 / job 146032583875）实测：`2258 tests completed, 8 failed, 32 skipped`。红的构成——
上面四行**能力红**（断言钉着旧文案）＋ `ContractIntegrityTest`×3 与 `ChainRewriteBoundaryTest` 共四条**记账红**
（新增 `src/test` 撞重算链）。除此之外没有别的新红。

## 9. 运行面

- **未启动游戏、未起 JDK**（停跑令）；本笔不产生任何运行期证据。
- 未跑 `./gradlew`（本机停跑）；编译与 `staticCheck` 由 CI 判。
- 新增 `src/test` 文件 → 重算链（`ContractIntegrityTest`）会红，按记账红口径交 `主` 的 `freezeContract` 收。
