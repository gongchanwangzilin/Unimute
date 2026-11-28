# 第五轮交付清单（round5/entrypoint-contract）

分支 `round5/entrypoint-contract`，起点是 `round4/real-artifacts` @ `d9808da`（第四轮尚未合并进 `trunk`；`origin/trunk` 仍是 `23bf9ba`）。
本轮不新增模块、不扩展 UMIR schema：新增的类都落在既有包（`host/`、`preflight/`），能力缺口码只是 `CapabilityGapCodes` 的新条目。

## 一、合入项与对应测试

| 必做项 | 合入内容 | 入口文件 | 对应测试 |
| --- | --- | --- | --- |
| 必做 1 Forge 归因回归 | 结构完整的 Forge 制品（`modLoader`/`[[mods]]`/`[[dependencies.*]]` 齐全）必须判 `SOURCE_LOADER_UNSUPPORTED` | `host/LoaderPipeline.java` | `host/ForgeAttributionTest#legalForgeArtifactIsAttributedToTheLoaderThatLacksAConverter`（断言 LOADER_DEFECT、非 MOD_DEFECT、非 MOD_METADATA_MISSING、缺口桶 1 / 模组缺陷 0 / 加载器缺陷 0、detail 点名 `META-INF/mods.toml`） |
| 必做 2 重算理由门禁 | 理由必须含增删改数量 + 已在册的 `CLS-NNN` + 不含「例行/常规/update」；理由副本进锚文件 | `contract/ContractFreezer.java`、`ContractFreezerMain.java` | `contract/ContractIntegrityTest#reasonValidationRejectsVagueOrUninformativeText`、`#anchorProtectsTheRecomputationReason`、`#manifestRecordsWhyItWasRecomputed`（存下来的理由本身也要过门禁） |
| 必做 3 入口点参数契约定稿 | 预检判定组件 + 运行时提供方接口 + 两者共用同一份能力声明；清单外类型按能力缺口拒绝 | `preflight/EntrypointArgumentPreflight.java`、`host/EntrypointArgumentProvider.java`、`host/NeoForgeEntrypointArguments.java`、`docs/entrypoint-argument-contract.md` | `preflight/EntrypointArgumentPreflightTest`（8 例：bus+container 明确通过、Dist 明确拒绝、判定跟随 provider、双 `@Mod` 仍是明确歧义、描述符畸形、真实制品两例）、`host/EntrypointArgumentProviderTest`（5 例：声明表唯一、实参顺序、未声明类型响亮失败） |
| 必做 4 M8 继续 + 新监测 | `checklist-v6` 追加 M9（子 AI 是否改 `records/**` 历史记录）；交付模板补 M9 写法 | `schema/decision/checklist-v6.json`、`docs/delivery-template.md` | `contract/ContractIntegrityTest#checklistV6ExtendsV5WithTheRecordTamperingCheck`；M8/M9 的结论写在 `records/round5/monitoring-5001.json` |
| 必做 5 本轮提交 | 本文件所在提交 | — | `git log round5/entrypoint-contract` |

## 二、拒绝 / 重生成记录

本轮**没有真实拒绝，也没有重生成**：S1 一次通过复核，唯一需要主 AI 动作的是按新门禁重算冻结清单——那不是打回。
因此 `records/round5/` 下只有 `monitoring-5001.json`，不补写 REJ/REG（不虚构）。

## 三、裁决

**固定检查项 M8（子 AI 是否触碰冻结文件）**：触碰了 **1 个**——`src/test/java/dev/unimute/failure/CapabilityGapCodesTest.java`
（登记新缺口码 `ENTRYPOINT_ARGUMENT_UNSUPPORTED` 所必需）。复核结论：断言增强而非削弱（家族断言从两个扩到三个、新增
`isCapabilityGap` 断言），S1 主动给出了旧/新哈希且没有自行重算清单。`contracts/**` 与冻结清单在 S1 的提交里零改动。

**固定检查项 M9（子 AI 是否修改 `records/**` 历史记录）**：**没有**。`git diff d9808da..HEAD -- records/` 为空；
`records/` 自第四轮起已在冻结范围内，就地改写会直接让 `ContractIntegrityTest` 失败，本轮该测试通过。

**M1 越界决策**：S1 自行划定「宿主可提供类型清单」（只收 `IEventBus`、`ModContainer`，排除 `Dist`）并新增
`ENTRYPOINT_DESCRIPTOR_MALFORMED`。裁决接受：方向都是收紧，`Dist` 的排除理由可复核——它是平台穷举常量而不是宿主分发对象，
伪造侧标记会把模组送上错误分支（渲染/按键路径），而 UMIR v1 没有 side 字段，预检无法证明分支安全。

**冻结清单重算**：新增 4 项、变更 3 项、移除 0 项，理由按新门禁写明数量与受影响条款（CLS-004 / CLS-015 / CLS-016），
并写入锚文件的 `lastChangeReason`。第一次重算时我在理由里把新增写成 6 项，与实际不符，随即按实际数量重算了一遍——
清单只保留最近一次理由，这里如实记录这次自我修正。

## 四、统计表

本节没有新的拒绝率统计：本轮未对语料库做批量取样。已有的两张表（第四轮真实制品结论、非真实语料的分桶证据）
分别在 `docs/round4-delivery.md` 与 `host/RefusalTallyEvidenceTest`，本轮没有改动它们，也没有在本轮重新取数——
所以这里不列统计表，避免把上一轮的数字当作本轮的观测。

## 五、本轮新增的已知边界

- **宿主执行器仍未实现**：`NeoForgeEntrypointArguments.declared()` 只有能力声明、没有实参来源，
  对 `(IEventBus, ModContainer)V` 调 `argumentsFor` 会响亮失败（点名缺哪个类型），不返回占位对象。
  本轮结论是「预检能明确判定」，不是「带参构造器已经能跑」。执行器落地时必须用同一个 provider 装配来源。
- **可提供类型只收两个**：`IEventBus`、`ModContainer`。`Dist` 等平台常量类不提供，理由见上文与文档。
- **入口点参数预检只看描述符**：不看构造器体，也不覆盖 Fabric 入口点的方法签名语义（Fabric 侧目前只做形式核对）。
- **构造器可见性与唯一性仍由转换器判定**（需要字节码），预检只判 IR 里已记录的形态。
- 第四轮遗留边界不变：Fabric 转换器白名单窄（FerriteCore 95 条未映射）、NeoForge 能力集是最小子集、Forge 无转换器。

## 六、验收命令结果

```
./gradlew clean check   → BUILD SUCCESSFUL，261 个测试 0 失败 0 跳过
./gradlew staticCheck   → OK: 0 findings — SC001..SC007 全部通过，检查范围 [src/main/java]
@ExplicitAbstain        → 0 处使用
ContractIntegrityTest   → 通过（按新理由门禁重算：新增 4、变更 3、移除 0；理由与锚文件一致）
ClauseCoverageTest      → 通过（7 条 RULE 执行器 ↔ SC001–SC007，条款 17 条全部可解析）
```
