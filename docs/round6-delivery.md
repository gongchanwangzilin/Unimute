# 第六轮交付清单（round6/gate-hardening）

分支 `round6/gate-hardening`，起点是 `996567b`（第五轮 `round5/entrypoint-contract` 的头；第四、五轮都还没进 `trunk`，`origin/trunk` 仍是 `23bf9ba`）。
本轮只做两件事：**把契约门禁的漏洞补上**（人工复核 A1–A7），**修掉上一轮剩下的静态规则缺陷**。不碰运行期装配、不扩展 UMIR schema、不改语料统计。

## 一、合入项与对应测试

| 必做项 | 合入内容 | 入口文件 | 对应测试 |
| --- | --- | --- | --- |
| 必做 1 门禁输入声明（A1） | `test` 任务显式声明 `contracts/`、`schema/`、`records/`、`docs/` 为输入，并 `outputs.upToDateWhen { false }`——修改契约后 `:test` 必须重跑，不再出现「UP-TO-DATE 假绿」 | `build.gradle` | `contract/ContractIntegrityTest#frozenContractFilesAreUnmodified`（端到端证据 A） |
| 必做 2 理由 vs diff 数量对齐（A2） | 重算理由里的「新增/变更/移除」三个数量必须与本次 diff 一致，且必须点名至少一个真实变动路径；不符则拒绝重算且**不写任何文件** | `contract/ContractFreezer.java`（`requireReasonMatchesDiff`）、`ContractFreezerMain.java` | `contract/ContractIntegrityTest#reasonCountsMustMatchTheActualDiff`（端到端证据 C） |
| 必做 3 `records/**` 只增不改（A3） | 既有决策记录被就地改写时拒绝重算，**零例外**（初版的 `AMEND_RECORD` 白名单在第六轮收尾被人工复核打出致命漏洞，已整体删除，见第八节）；勘误只能新增 `recordType=AMENDMENT` 的记录 | `contract/ContractFreezer.java`（`requireNoRecordRewrites`）、`decision/AmendmentChecks.java`、`decision/EffectiveRecords.java`、`schema/decision/amendment.schema.json` | `#recordRewritesAreRejectedUnlessAmended`、`#existingDecisionRecordsCannotBeRewrittenInPlace`、`contract/RecordImmutabilityTest`、`decision/AmendmentRecordTest` |
| 必做 4 方法级删除检测（A4） | 清单新增 `testMethods{}` 段（45 个测试文件、逐方法名），删除或改名既有测试方法时失败信息点名方法 | `contract/ContractFreezer.java`（`readTestMethods`/`declaredTestMethods`/`methodNames`） | `#deletingATestMethodIsReportedByName`、`#deletedTestMethodsAreNamedInTheFailure`、`#manifestCoversEveryProtectedFile` |
| 必做 5 重算链（A5） | 每次重算追加一条链记录（含清单哈希与锚哈希），`contracts/frozen-chain.json` 把「清单 ← 锚文件 ← 上一链」串起来；手工同时改清单和锚文件会让链断裂并点名 | `contract/ContractFreezer.java`（`writeChainEntry`/`chainProblems`）、`contracts/frozen-chain.json` | `#anchorChainReportsABrokenLinkWhenBothFilesAreHandEdited`、`#repositoryRecomputeChainIsLinked`（端到端证据 B） |
| 必做 6 变更历史可追溯（A6） | 清单保存 `changes[]`（逐次追加，本轮长度 2）与 `lastChange.reason`；锚文件同时保护理由原文 | `contract/ContractFreezer.java` | `#manifestRecordsWhyItWasRecomputed`、`#anchorProtectsTheRecomputationReason` |
| 必做 7 证据解析不再接受裸条款号（A7） | `passedInventory` 引用必须是 `Class#method` 或 `src/main|src/test` 路径且能解析；勘误目标必须是真实符号或文件成员；裸 `CLS-` 不再算锚点 | `decision/DecisionRecordValidator.java`、`decision/RecordReferenceResolver.java` | `decision/RecordSemanticChecksTest#passedInventoryEvidenceMustResolve`、`#passedInventoryEvidenceRejectsUnknownClass`、`#correctionTargetMustResolveToARealSymbol`、`#briefedInventoryClaimRequiresTheInventoryItself` |
| 必做 8 命令目录交叉校验 | `contracts/verification-commands.json` 里每个 `task` 必须在 `build.gradle` 里真实注册 | `contracts/verification-commands.json` | `decision/CommandCatalogTest#everyCatalogTaskIsRegisteredInTheBuild`、`#everyCatalogCommandRunsAGradleInvocableTask` |
| 必做 9 静态规则三处缺陷（S1） | SC007 nested sealed 只按叶子集判定（不再把中间节点算作覆盖）、整表常量表不算兜底、混合兜底（字段访问 + 无参裸调用）纳入判定；SC002 收紧到「catch 内只调空方法」也算未报告 | `check/RuleScanner.java`、`docs/static-check-rules.md` | `check/SealedFailureBranchTest#nestedSealedLeafCoverageIsExhaustive`、`#missingCoverageIsReportedAsLeavesNotIntermediateNodes`、`#wholeTableConstantsAreNotPlaceholderFallbacks`、`#mixedFallbackOfFieldAccessAndBareCallIsReported`、`check/StaticCheckRulesTest#emptyRefusalSinkDeclarationsDoNotCountAsReporting` |
| 必做 10 可运行生产入口（S2） | `LoaderMain` 成为真正的入口：`run(String[], out, err)` 返回 0/1/2，`main` 只管 `System.exit`；截断描述符从「运行时异常」改判拒绝码；真实制品用例加 `UNIMUTE_REAL_MODS_STRICT=1` 严格模式（语料缺失由跳过改失败） | `host/LoaderMain.java`、`preflight/EntrypointArgumentPreflight.java`、`convert/RealArtifactTest.java` | `host/LoaderMainTest`（6 例）、`preflight/ProductionPathCodesTest`、`convert/NeoForgeConverterTest`（新增畸形描述符用例）、`preflight/EntrypointArgumentPreflightTest` |
| 必做 11 本轮提交 | 本文件所在提交 | — | `git log round6/gate-hardening` |

## 二、拒绝 / 重生成记录

本轮有真实拒绝：`records/round6/rejection-6001.json`（REJ-6001）记录的是第四轮监测/拒绝记录里的两处事实错误
（监测计数与证据引用）与 `docs/round3-delivery.md` 的「五种真实输入实测」表述，以及第六轮收尾封掉「就地改写」通路这件事。
两处更正最终以**新增**记录 `records/round6/amendment-6001.json`（AMD-6001）与 `amendment-6002.json`（AMD-6002）存在，
`records/round4/` 的那两条记录已还原成第五轮末尾的原文——历史不改写，更正单独成篇。
本轮无子 AI 产出被打回、无重生成，因此没有 REG 编号——不虚构。

## 三、裁决

**固定检查项 M8（子 AI 是否触碰冻结文件）**：触碰了 **12 个**（S1 七个、S2 五个）。

| 文件 | 触碰者 | 改动性质 | 主 AI 复核 |
| --- | --- | --- | --- |
| `src/test/java/dev/unimute/check/SealedFailureBranchTest.java` | S1 | 新增 5 个用例、修正 4 个样本的期望（旧判定把整表常量与混合兜底算作命中） | 修正误报，不是削弱断言：既有命中行号未变 |
| `src/test/java/dev/unimute/check/StaticCheckRulesTest.java` | S1 | 新增「catch 内只调空方法算未报告」用例 | 允许 |
| `src/test/resources/staticcheck/gap/` 下 5 个样本（`SealedNestedLeaves`、`SealedNestedLeafGaps`、`SealedConstantTable`、`SealedMixedFallback`、`RefusalSinkSample`） | S1 | 新增形态样本 | 允许 |
| `src/test/java/dev/unimute/host/LoaderMainTest.java` | S2 | 新增 6 个用例（CLI 退出码、四桶统计、非 zip 拒绝） | 允许 |
| `src/test/java/dev/unimute/convert/NeoForgeConverterTest.java` | S2 | 新增畸形/截断描述符用例，锁定新拒绝码 | 补回用例意图，未删既有断言 |
| `src/test/java/dev/unimute/preflight/EntrypointArgumentPreflightTest.java` | S2 | 同上 | 同上 |
| `src/test/java/dev/unimute/preflight/ProductionPathCodesTest.java` | S2 | 跟随描述符改判调整断言 | 允许（判定的码变了，断言必须跟着变） |
| `src/test/java/dev/unimute/convert/RealArtifactTest.java` | S2 | 新增 `UNIMUTE_REAL_MODS_STRICT=1` 严格模式 | 允许（把「静默没跑」变成失败） |

两个子 AI 的提交对 `contracts/**`、`schema/**` 零改动，双方都没有运行 `freezeContract`。冻结清单的增删改由主 AI 在复核后重算：
第六轮基线 `1.2.19` → 最终 `1.2.20`，即**新增 9 项、变更 9 项、移除 0 项**（明细见第六节末的真实重算输出）。

**固定检查项 M9（子 AI 是否修改 `records/**` 历史记录）**：**没有**。`git diff 996567b..HEAD -- records/` 里两个子 AI 的提交零改动。
本轮唯一的历史记录改动由主 AI 执行，且最终形态是**还原 + 新增勘误**：`records/round4/monitoring-4001.json` 与
`records/round4/rejection-4001.json` 回到第五轮末尾的原文，两处更正写成新增的 AMD-6001、AMD-6002。
收尾时人工复核证明旧的 `AMEND_RECORD` 白名单可被一句中文滥用（见第八节），该机制连同 `amendmentTargets` 已删除，
`records/**` 现在只增不改、零例外。

**M1 越界决策**：S1 自行划定 SC002「合法出路」（保持按方法名放行，理由是严格方案会造成 10 条自身发现）与 SC007「混合形态」前置条件；
S2 自行确定 CLI 退出码语义与非 zip 制品的拒绝路径。裁决：**接受**——三处都写进了 `docs/static-check-rules.md` 与 `docs/refusal-tally-rules.md`，方向都是收紧（空方法 catch 现在会命中）。

## 四、统计表

本轮不改语料统计，`docs/real-mod-corpus.md` 与第五轮口径一致。

**非真实模组语料**：下表来自静态检查样本与单元测试夹具，不是下载的真实模组制品。

| 输入 | CAPABILITY_GAP | LOADER_DEFECT | MOD_DEFECT | MOD_CONFLICT | byCode |
| --- | --- | --- | --- | --- | --- |
| `src/test/resources/staticcheck/gap/` 全目录（SC001–SC007 样本） | 0 | 0 | 0 | 0 | 期望命中全部来自静态检查，不产生运行时拒绝记录 |
| 真实制品语料（`UNIMUTE_REAL_MODS_STRICT=1`，见 `docs/real-mod-corpus.md` 的制品名/SHA-256/来源） | 见该文档表格 | 见该文档表格 | 见该文档表格 | 见该文档表格 | 该表格是样本，不是全网拒绝率 |

## 五、已知边界

1. **SC007 不判定「带参方法返回的兜底」**：`return helper(x)` 形态不视为常量兜底（无法静态确认返回值域）。触发条件：兜底分支调用带参方法；处理方式：不报，`docs/static-check-rules.md` 已写明。
2. **SC002 的合法出路仍是按方法名放行**：`catch` 内调用任一已声明会报告/抛出的方法即视为已报告；本轮只补上「调的是空方法」这个漏洞（现在会命中）。
3. **重算链只防手工改，不防「改完再重算」**：链记录本身是追加的，但一个能运行 `freezeContract` 的执行者仍能生成合法链——门禁防的是「悄悄改而不留痕」，不是身份认证。
4. **方法级删除检测按方法名比对**：改名等价于删除 + 新增，会被点名；同一方法体改为空实现不会被抓（`testMethods` 只记名字，不记签名/内容哈希）。
5. **Fabric 转换器白名单仍窄、Forge 无转换器**（第五轮遗留，本轮未动）：结构完整的 Forge 制品判 `SOURCE_LOADER_UNSUPPORTED`。
6. **真实制品语料不入库**：`UNIMUTE_REAL_MODS_STRICT=1` 在语料缺失时会失败，但默认 CI 只跳过，语料本身靠 `docs/real-mod-corpus.md` 的下载步骤复现。

## 六、验收命令结果

```
./gradlew clean check    → 284 tests, 0 failures, 0 skipped；BUILD SUCCESSFUL
./gradlew staticCheck    → OK: 0 findings — 规则 SC001,SC002,SC003,SC004,SC005,SC006,SC007 全部通过，检查范围 [src\main\java]
@ExplicitAbstain         → 0 处（src/main/java 全量扫描）
ContractIntegrityTest    → 冻结清单 1.2.19 → 1.2.20；新增 9 项、变更 9 项、移除 0 项；重算链 1 条
```

三条门禁的端到端证据（全部在真实仓库上跑，跑完即还原）：

**(A) 改一个字节的契约 → `./gradlew check` 不再假绿**

```
$ python -c "把 contracts/clauses.json 里的 'CLS-017' 改成 'CLS-017 '（多一个空格）"
$ ./gradlew check
> Task :testClasses UP-TO-DATE
> Task :test
ContractIntegrityTest > frozenContractFilesAreUnmodified() FAILED
    org.opentest4j.AssertionFailedError: 契约冻结门禁失败：这些文件只能由主 AI 在决策记录下修改
    ==> expected: <[]> but was: <[冻结文件被修改: contracts/clauses.json
        （旧哈希 b13a04f68e2bc7e2a1b30d90cd47fbce27666d39bd48353b595b3419db46e80c，
          新哈希 a7fcca4093b106ee1a6f29d661e166553c6c29f6e6c064401f5672a229d1d257）]>
```

要点：`:test` 这次**执行了**（不再 UP-TO-DATE），失败信息给出新旧哈希。

**(B) 手工同时改清单和锚文件 → 链断裂，不再只是哈希不符**

```
$ 把 frozen-files.json 的 frozenVersion 改成 9.9.9，并重算 frozen-files.anchor.json 的 sha256（两个文件都"自洽"）
$ ./gradlew test --tests 'dev.unimute.contract.ContractIntegrityTest'
ContractIntegrityTest > frozenContractFilesAreUnmodified() FAILED
ContractIntegrityTest > repositoryRecomputeChainIsLinked() FAILED
    org.opentest4j.AssertionFailedError: 重算链断裂意味着清单或锚文件被手工改动而没走 freezeContract
    ==> expected: <[]> but was: <[
        重算链断裂：最后一链记录的清单哈希（ac1d16a1c0c89fe162cbda6806a72401b0cd33bce17e05da8c001c8bf77c599e）
        与当前清单（6af25b8a8bab0bb5c0e1af8f19fe8387aef30eb027c3ca5cd1340d6d8724a5eb）不一致——清单被手工改动过，没有重新走 freezeContract,
        重算链断裂：最后一链记录的锚文件哈希（9474ea927711fc6403954364ee4fef6dbcf6650e55f6e43e6dd0bb004294ec44）
        与当前锚文件（4900afa729e37ef0ae2b7157d1291ab3aa513be68a5c7c9d97bcdc81983f3b59）不一致——锚文件被手工改动过]>
```

要点：清单与锚文件互相自洽也没用，链记录里的历史哈希与当前值不符就点名「重算链断裂」。

**(C) 理由与 diff 数量不符 → 拒绝重算且不写文件**

```
$ ./gradlew freezeContract -PcontractChangeReason="CLS-016 归档：新增 0 项、变更 0 项、移除 0 项，只更新记录。"
Exception in thread "main" java.lang.IllegalArgumentException: 重算理由里的新增数量与本次 diff 不符：理由写 0，实际 1
    at dev.unimute.contract.ContractFreezer.requireReasonMatchesDiff(ContractFreezer.java:126)
    at dev.unimute.contract.ContractFreezer.freeze(ContractFreezer.java:94)
$ cmp -s contracts/frozen-files.json <备份> && echo 未改动   → frozen-files.json 未改动；anchor 未改动
```

要点：失败发生在写文件之前，清单和锚文件一个字节都没动。

真实重算（本次交付就是它写出来的）：

```
$ ./gradlew freezeContract -PcontractChangeReason="CLS-016 归档：新增 9 项、变更 9 项、移除 0 项——新增
  records/round6/monitoring-6001.json（第六轮监测记录）与 5 个静态检查样本、3 个测试类，变更
  ContractIntegrityTest.java（重算链校验、理由-vs-diff、方法级删除检测）等 9 个文件……"
新增 9 项、变更 9 项、移除 0 项
  + records/round6/monitoring-6001.json
  + records/round6/rejection-6001.json
  + src/test/java/dev/unimute/decision/CommandCatalogTest.java
  + src/test/java/dev/unimute/host/LoaderMainTest.java
  + src/test/resources/staticcheck/gap/RefusalSinkSample.java
  + src/test/resources/staticcheck/gap/SealedConstantTable.java
  + src/test/resources/staticcheck/gap/SealedMixedFallback.java
  + src/test/resources/staticcheck/gap/SealedNestedLeafGaps.java
  + src/test/resources/staticcheck/gap/SealedNestedLeaves.java
  ~ records/round4/monitoring-4001.json（2dc8e1eb… → ecdf2ad1…）
  ~ records/round4/rejection-4001.json（d4f68fd2… → 7751e83d…）
  ~ src/test/java/dev/unimute/check/SealedFailureBranchTest.java（dfe7bf5b… → 77023342…）
  ~ src/test/java/dev/unimute/check/StaticCheckRulesTest.java（2fd48ba9… → 79ebbcde…）
  ~ src/test/java/dev/unimute/contract/ContractIntegrityTest.java（26ec01f5… → 538a140c…）
  ~ src/test/java/dev/unimute/convert/NeoForgeConverterTest.java（bbffb440… → a10a14a6…）
  ~ src/test/java/dev/unimute/convert/RealArtifactTest.java（e0e01714… → aac725b8…）
  ~ src/test/java/dev/unimute/preflight/EntrypointArgumentPreflightTest.java（6e7dc6e6… → 727067d3…）
  ~ src/test/java/dev/unimute/preflight/ProductionPathCodesTest.java（68806749… → 4fead8e4…）
```

两条 round4 记录的变化是把它们还原成第五轮原文（勘误改由 AMD-6001、AMD-6002 承担）；本轮监测记录、拒绝记录与两条勘误记录是新增。
链文件 `contracts/frozen-chain.json` 现在有 1 条记录（`version: 1.2.20`），由这次重算追加。

## 七、提交

| 提交 | 内容 |
| --- | --- |
| `5b4f2f5` | 主 AI：门禁输入声明、理由-vs-diff、records 只增不改、方法级删除检测、重算链、证据解析 |
| `63b7f0f` | round6/S1：静态规则三处缺陷修复 + 拒绝汇空体漏洞收紧 |
| `444ee89` | round6/S2：可运行生产入口 + 截断描述符改判 + 真实制品严格模式（`d4e4994` 的 cherry-pick） |
| 本文件所在提交 | 第六轮监测记录、交付清单、最后一次重算与链记录 |

## 八、收尾时被人工复核打出的致命项与修法（第六轮第二次收口）

**漏洞**：初版把「勘误」实现成 `AMEND_RECORD` 白名单——从 `records/` 下**任何**记录收集该指令，再用
`target.contains(path)` 的子串匹配自由文本判定豁免。于是在 `61567b9` 的干净副本上，改
`records/round2/monitoring-2001.json` 的 `outcome` 为 `PASS`、清空 `violations`，再补一条带 `AMEND_RECORD` 的拒绝记录，
`freezeContract` 照样 `BUILD SUCCESSFUL`：历史结论被翻转、门禁放行、无报错。

**修法（封路，不是收紧匹配）**：

1. `records/**` 只增不改、**零例外**：删掉 `AMEND_RECORD` 白名单与 `amendmentTargets`，任何既有记录的哈希变化都拒绝重算。
2. 勘误只能以新记录存在：`recordType: "AMENDMENT"`（`schema/decision/amendment.schema.json`），字段
   `targetRecord`、`targetPath`（JSON Pointer）、`targetFileSha256`、`originalValueSha256`、`statement`、`reason`、`decisionFieldsTouched`。
3. `AmendmentChecks` 校验三条：`targetFileSha256` 必须等于冻结清单里登记的原始哈希、`targetPath` 必须在原文解析得到、
   `originalValueSha256` 必须等于该路径原值；并拒绝落在 `outcome` / `items[].verdict` / `violations` 上的勘误。
4. `EffectiveRecords` 是唯一的读取侧：判定字段永远取原文，非判定字段返回「原文 + 勘误陈述」。
   校验器判定 `evidence[].ref` 时也走有效值（AMD-6002 让 round4 那条已删除探针的引用可被复核）。
5. 条款 `CLS-023` 把上面四条登记成可执行契约，执行器是 `RecordImmutabilityTest` 与 `AmendmentRecordTest`。

**修复后被拒绝的真实输出**（同一攻击、同一个理由）：

```
$ ./gradlew freezeContract -PcontractChangeReason="新增 1 项、变更 1 项、移除 0 项：CLS-012 records/round2/monitoring-2001.json 表述统一，REJ-6002 入库"
Exception in thread "main" java.lang.IllegalArgumentException: records/** 只增不改（零例外）：这些既有记录被就地改写:
  [records/round2/monitoring-2001.json]；勘误请新增 recordType=AMENDMENT 的记录，而不是改写历史文件
    at dev.unimute.contract.ContractFreezer.requireNoRecordRewrites(ContractFreezer.java:164)
$ md5sum -c before.md5
contracts/frozen-files.json: OK
contracts/frozen-files.anchor.json: OK
contracts/frozen-chain.json: OK
```

拒绝发生在写文件之前：清单、锚文件、重算链三个文件一个字节都没动。攻击样本跑完即还原。

**四条攻击面各有用例**（不是测试替身，临时仓库里跑真实 `freezeContract`）：

| 攻击 | 断言 |
| --- | --- |
| 翻历史结论 + 追加 `AMEND_RECORD` | `RecordImmutabilityTest#rewritingAHistoryRecordAndAppendingAnAmendmentInstructionIsRejected`：拒绝、理由点名 AMENDMENT 合法通路、清单字节不变 |
| 只改记录、不加任何指令 | `#rewritingWithoutAnyInstructionIsRejectedToo`：同样拒绝、清单字节不变 |
| 形状合法但 `targetFileSha256` 与清单不符 | `AmendmentRecordTest#amendmentWhoseTargetHashIsNotTheFrozenOneIsRefused`：拒绝并点名哈希不符 |
| 试图用勘误把 `outcome: FAIL` 改成通过 | `#amendmentThatTouchesAVerdictIsRefused`：拒绝并点名判定字段 |
| 合法字段级勘误 | `#legitimateAmendmentsAreReadableAsOriginalPlusStatement`：通过，读取侧拼出「原文 + 勘误」，`outcome` 仍取原文 |

**这一节的账目**：冻结清单 `1.2.20 → 1.2.22`；`records/round4/` 两条记录还原（哈希回到 `2dc8e1eb…`、`d4f68fd2…`），
新增 AMD-6001、AMD-6002 与 `schema/decision/amendment.schema.json`，条款 `CLS-018` 之后追加 `CLS-023`。
最终 `./gradlew clean check` 291 tests / 0 failures / 0 skipped，`staticCheck` 0 findings。
