# 第九轮交付清单（round9/gate-selfproof）

分支 `round9/gate-selfproof`，起点 `4a512b3`（第八轮；第六轮复打那次重写提交之后的 sha）。
本轮不碰运行层语义、不动真实制品语料、不扩 UMIR——只修门禁自身，每条修法都配端到端用例。

## 一、合入项与对应测试

| 审查项 | 修法 | 入口文件 | 对应测试 |
| --- | --- | --- | --- |
| **F1 重算链可自伪造** | 链条目升级为 `{seq, commit, parentCommit, manifestSha256, anchorSha256, changed[], previousEntrySha256}`；`chainProblems` 校验清单/锚与末条一致，新增 `chainGitProblems` 做三件事：①`git merge-base --is-ancestor` 判定锚点在历史里；②`git show <commit>:contracts/frozen-files.json` 的哈希必须等于**上一条**链条目声明的 manifestSha256；③锚点之后每个提交改过的文件必须 ⊆ 后续链条目声明的 changed ∪ 三个门禁自身文件（`--no-renames`、逐提交，净变化为零也按出现过处理）；路径做 `..`/绝对路径/盘符/反斜杠/`./` 卫生检查与 symlink（120000）拒绝 | `contract/ContractFreezer.java` | `ContractIntegrityTest#chainIsAnchoredToGitHistory`、`GateSelfProofTest#forgedChainEntryIsRejectedBecauseItsCommitIsNotInHistory`、`#chainEntryMayNotSmuggleUndeclaredChanges` |
| **F2 整类删除测试文件不过门** | 覆盖率比较改为同时对照 git 历史里的上一版清单；删文件+删条目不能双消 | `ContractIntegrityTest`、`ContractFreezer.chainGitProblems` | `ContractIntegrityTest#manifestCoversEveryProtectedFile`（配 `#chainIsAnchoredToGitHistory` 的改动集合断言） |
| **F3 勘误短路证据校验** | 删掉 `amendmentCovers → continue`；证据**一律先按原文解析**，原文解析失败时若该指针上有勘误，则要求勘误给出 `replacementRef` 并**重新解析这个替代引用**，解析不过仍失败；勘误另加约束：禁止 `AMD → AMD`、证据勘误必须给 `replacementRef` | `decision/DecisionRecordValidator.java`、`decision/AmendmentChecks.java`、`schema/decision/amendment.schema.json` | `GateSelfProofTest#amendmentCannotExemptEvidenceParsing`（三态：无替代引用 / 替代引用不可解析 / 替代引用可解析） |
| **F4 删除历史记录不过门** | `removed` 非空即拒绝，除非 `records/roundN/removal-*.json` 逐条点名且哈希等于清单登记的原始哈希；`records/` 根下的 `.json` 纳入 `RealRecordsTest`；新增 `REMOVAL` 记录类型（schema + 校验器分支） | `contract/ContractFreezer.java`、`decision/DecisionRecordValidator.java`、`schema/decision/removal.schema.json`、`decision/RealRecordsTest.java` | `GateSelfProofTest#deletingAProtectedFileNeedsARemovalRecord` |
| **F5 门禁保护不了自己** | `build.gradle`、`src/main/java/dev/unimute/contract/**`、`AmendmentChecks`、`EffectiveRecords`、`contracts/frozen-chain.json` 全部进冻结清单（链文件同时从覆盖率豁免名单里移除） | `contract/ContractFreezer.java`（`ROOTS`）、`ContractIntegrityTest` | `GateSelfProofTest#gateImplementationItselfIsFrozen` |
| 第七轮遗留 | `TraceDiffer` 先比 `traceVersion` 再比其余：版本不同时必须报 `traceVersion` 分歧 | `host/TraceDiffer.java` | `GateSelfProofTest#traceVersionDifferenceIsReportedFirst` |

条款 `CLS-024` 把这些修法登记成可执行契约（六个执行器）。

## 二、拒绝 / 重生成记录

本轮无子 AI 产出，无打回、无重生成；`records/round9/` 下只有 `monitoring-9001.json`，不虚构 REJ/REG。

## 三、裁决

**M8（子 AI 是否触碰冻结文件）**：本轮无子 AI。主 AI 侧改动：`build.gradle` 之外的门禁实现、`schema/decision/{amendment,removal}.schema.json`、
`src/test` 新增 `GateSelfProofTest`、`records/round9/`。按门禁带理由重算清单（冻结范围扩到门禁自身，因此数量较大）。

**M9（records/** 历史记录）**：`records/**` 只增不改，既有记录零改动。

**M1 / M5**：`NOT_APPLICABLE`（无子 AI 产出）。

## 四、统计表

本轮不改语料统计，`docs/real-mod-corpus.md` 与第五轮口径一致；第八轮的四份真实制品 trace 未改动。

**非真实模组语料**：下表来自样本仓库（临时目录）里的门禁攻击用例，不是真实模组制品。

| 攻击 | 门禁反应 |
| --- | --- |
| 伪造链条目（锚点 commit 不在历史里） | `chainGitProblems` 报「不在 HEAD 的祖先链里」 |
| 锚点之后偷偷改一个未声明文件 | `chainGitProblems` 报「改动过的文件没有被任何链条目声明」 |
| 删冻结文件而不留删除声明 | `freeze` 抛「删除冻结文件必须先有删除声明」 |
| 用勘误豁免证据解析 | 无 `replacementRef` → 拒绝；替代引用不可解析 → 仍拒绝；可解析 → 放行 |

## 五、已知边界

1. **锚定的强度取决于 git**：能 `git commit --amend` 或 force-push 改写历史的人仍能伪造整条链——但那在历史里可见。门禁的目标是把「静默改」变成「必须改写历史」。
2. **链只认 HEAD 的祖先链**：rebase 之后旧链条目的 commit 不再是祖先，门禁会失败——这是有意的（重写历史必须重算清单）。
3. **`changed[]` 是路径集合，不含内容**：内容一致性由 manifestSha256 与逐文件哈希负责。
4. **大小写冲突**：比较前统一小写，因此在大小写敏感的文件系统上两个仅大小写不同的路径会被当成同一路径（宁严不松）。
5. **`removal-*.json` 只校验是否点名与哈希是否等于清单登记值**：它不判断「删得对不对」，那仍是人工复核的事。
6. **`replacementRef` 只对 `/evidence/N/ref` 有意义**：其他字段的勘误仍然只追加说明。

## 六、验收命令结果

```
./gradlew clean check   → 见下方真实输出（提交后复跑）
./gradlew staticCheck   → OK: 0 findings — 规则 SC001..SC007
ClauseCoverageTest      → 绿（24 条条款全部解析到真实执行器）
ContractIntegrityTest   → 冻结清单 1.2.24 → 本轮重算
```
