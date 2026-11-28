# 第三轮交付清单（round3/refusal-codes）

分支：`round3/refusal-codes`，基线 `0b71371`（监测清单 v3 + 监控 schema 接受 v3）。
本轮不新增模块、不扩展 UMIR schema：新增的 `NeoForgeConverter`、`RefusalTally`、`CapabilityGapCodes` 都落在既有包（`convert` / `failure`），
`schema/umir-v1.schema.json` 未改动。

## 一、合入项与对应测试

| 必做项 | 合入内容 | 入口文件 | 对应测试 |
| --- | --- | --- | --- |
| 必做 1 细粒度失败码 | 布尔 `resolves()` 被结构化 `InjectionTargetRegistry.Resolution` 取代；`MixinPreflight` 直接消费注册表给出的具体码，笼统码 `MIXIN_TARGET_UNRESOLVED` 已从代码移除（仅本文件与本轮监测记录的说明文字里提到它） | `preflight/InjectionTargetRegistry.java`、`preflight/MixinPreflight.java`、`preflight/host/JarInjectionTargetRegistry.java` | `preflight/MixinRefusalCodesTest`（六个码各一例）：`#memberWithoutDescriptorReportsMalformed`、`#constructorReportsScopeUnsupported`、`#absentClassReportsClassUnresolved`、`#sameNameDifferentDescriptorReportsSignatureMismatch`、`#missingMemberOnlyReportedAfterFullChainIsExplored`、`#parentOutsideIndexReportsInheritedUnsupported`；每例都断言拒绝列表里只有该具体码 |
| 必做 2 NeoForge 真实消费者 | `NeoForgeConverter`（toml 身份 + M3 依赖映射 + mixin 配置 + `@Mod` 类入口点）与 `LoaderPipeline` 按制品内容分派 | `convert/NeoForgeConverter.java`、`host/LoaderPipeline.java` | `convert/NeoForgeConverterTest`（20 例）、`host/LoaderPipelineTest#plansARealNeoForgeModThroughTheNeoForgePath`（生产路径断言依赖声明来自 M3 映射）、`#plansNeoForgeModDeterministically`、`#refusesWhenArtifactCarriesBothLoaderMetadata`、`#refusesWhenArtifactCarriesNoLoaderMetadata` |
| 必做 3 一层继承 + 缺口独立编号 | `HostClassIndex` 记录父类，解析走「目标类 → 直接父类」一层；无法推断打 `MIXIN_TARGET_INHERITED_UNSUPPORTED`；`CapabilityGapCodes` 登记缺口码；`RefusalTally` 分四桶统计 | `preflight/host/HostClassIndex.java`、`failure/CapabilityGapCodes.java`、`failure/RefusalTally.java`、`host/LoaderPipeline.java` | `MixinRefusalCodesTest#memberDeclaredByDirectParentIsResolvedNotRefused`（继承命中不再误拒）、`#parentIndexedButUpperLevelUnsampledReportsInheritedUnsupported`、`failure/RefusalTallyTest#capabilityGapsAreNeverFoldedIntoLoaderDefects`、`host/LoaderPipelineTest#gapRefusalsAreCountedSeparatelyFromLoaderDefects`、`#modSideRefusalsDoNotEnterTheGapBucket` |
| 必做 4 sealed 失败分支必须被消费 | 静态规则 SC007 上线条目 `RULE SC007`，注册在 `contracts/clauses.json` 的新条款 CLS-015 下 | `check/RuleId.java`、`check/RuleScanner.java`、`check/StaticCheckRunner.java` | `check/SealedFailureBranchTest`（命中样本逐行比对、合规样本零发现、范围外样本零发现、既有样本不新增、排序稳定）；规则可失败性由 S3 实做验证：把「空体判定」临时改成恒 false 后该测试立刻报出缺失的 `SC007@53`、`SC007@62` |
| 必做 5 两条硬规则入册 | `AGENTS.md` 第 8、9 条（第二轮已落盘，本轮复核仍在册且被实际执行） | `AGENTS.md` | 由本轮流程本身执行：本文件所在提交即第 8 条的交付物；`records/round3/monitoring-3001.json` 的命名与 `artifactsReviewed` 覆盖即第 9 条 |

契约侧新增（主 AI 执行，非子 AI）：`CLS-015`（sealed 失败分支必须被消费，挂 RULE SC007 + 两个 TEST）、
`CLS-016`（契约冻结门禁，挂 `ContractIntegrityTest` 的三个测试——此前 `AGENTS.md` 第 7 条只有流程文字，没有条款执行器）。

## 二、拒绝 / 重生成记录

本轮**没有真实拒绝，也没有重生成**。三份产出的主交付都一次通过复核：

- 没有产出被打回重做，因此 `records/round3/` 下不存在 `rejection-*.json` 与 `regeneration-*.json`；
- 按第二轮规则如实说明，不虚构记录；
- 本轮另有两处**裁决关闭**（不是打回）：见下节，记录在 `records/round3/monitoring-3001.json`。

## 三、裁决

1. **M1（S2 在契约未定义边界上自行决策）**：S2 在派单给定的「@Mod 类构造器 = INIT `<init>::()V`」之外，自行补了三条判定——
   `@Mod` 类必须有 public 无参构造器、新增 `MOD_METADATA_AMBIGUOUS` / `MOD_METADATA_MISSING` 两个 pipeline 拒绝码、
   `@Mod` 注解取值必须与本制品 `[[mods]]` 的 modId 一致。裁决：**接受**。三条都是收紧（不满足即拒绝），
   并且都有对应的拒绝用例；它们被写入 `NeoForgeConverter` 的类 javadoc 与 `docs/round3-delivery.md` 的边界一节，
   下一轮若要改动其中任何一条，必须先走条款或 schema 变更。
2. **M5（S1 修改冻结契约测试）**：S1 为适配码重命名改动了 6 个冻结测试（`FailureTrichotomyTest`、`LoaderPipelineTest`、
   `HostInjectionTargetTest`、`MixinPreflightTest`、`IrSpecDocTest`、`IrFixtures`）与 `docs/ir-spec-v1.md` 的码表行。
   裁决：**接受但记账**。逐条复核结果为期望字符串的机械替换——旧笼统码换成具体码，没有删用例、没有削弱断言、
   没有引入排除名单；冻结清单由主 AI 在裁决后重算（`./gradlew freezeContract`：新增 8 项、变更 8 项、移除 0 项）。
   这正是 M5 想抓的形态，因此监测记录如实判 VIOLATION，而不是判 CLEAR。

## 四、「缺口导致的拒绝」独立计数结果

统计口径由 `RefusalTally` 固定为四桶：`CAPABILITY_GAP` / `LOADER_DEFECT` / `MOD_DEFECT` / `MOD_CONFLICT`。
命中 `CapabilityGapCodes` 登记表（六个 `MIXIN_TARGET_*` 码）的拒绝一律进 `CAPABILITY_GAP`，
**即使其归因仍是 `LOADER_DEFECT`**；其余按 `LoadRefusal#kind()` 落桶；`total()` 恒等于四桶之和。

生产路径直接可取：`LoaderPipeline.Verdict.Refused#tally()`。本轮用一轮临时探针（跑完即删，未入库）对
`LoaderPipeline` 的五种输入取数。

> **勘误（第四轮主 AI 改，2026-11-28；REJ-6001 记录）**：原句是「五种**真实输入实测**：」。
> 第四轮给本表加「非真实模组语料」标注时，把这半句一并改成了「五种输入取数。」，理由是那批输入确实由测试支撑构造、
> 不是下载制品，「实测」二字会误导。第四轮交付清单里却只写了「原句保留」，与实际改动不符——此处的出入以本勘误为准。
> 第五轮补的「它不是真实模组拒绝率」一句仍在原位（见本节结尾）。

**非真实模组语料**：下表各行的制品由测试支撑 `ModJarBuilder` 构造，不是从模组站下载的真实制品，
因此它是分桶口径的证据，不是拒绝率。

| 输入 | CAPABILITY_GAP | LOADER_DEFECT | MOD_DEFECT | MOD_CONFLICT | byCode |
| --- | --- | --- | --- | --- | --- |
| 正常 Fabric 模组（对照） | — | — | — | — | `PLANNED modIds=[examplemod]` |
| 宿主缺注入目标类 | **1** | 0 | 0 | 0 | `MIXIN_TARGET_CLASS_UNRESOLVED=1` |
| 模组映射不完整（access widener） | 0 | 1 | 0 | 0 | `UNMAPPED_DECLARATIONS=1` |
| 模组元数据缺字段 | 0 | 0 | 1 | 0 | `MOD_METADATA_MISSING_FIELD=1` |
| 两个模组抢占同一排他插槽 | 0 | 0 | 0 | 1 | `MIXIN_SLOT_EXCLUSIVE_CONFLICT=1` |

结论：缺口拒绝被单独计数（第一行数据），没有任何一条缺口拒绝进入 `LOADER_DEFECT` 或 `MOD_DEFECT` 计数。
注意这不等于「真实模组拒绝率」——本轮没有真实模组语料，上表是生产路径的判定样本，
拒绝率的真实统计要等有制品语料时用同一个 `tally()` 产出。

## 五、已知边界（本轮显式声明，不强行扩展）

- **继承推断只做一层**：父类未入索引或更上层仍有未探查层级时，一律 `MIXIN_TARGET_INHERITED_UNSUPPORTED`，拒绝而不猜。
- **SC007 只判能静态判定的形态**：selector 必须是同单元可解析的声明类型且等于索引里的 sealed 类型；
  方法调用返回、强制转型、泛型通配、第三方 jar 里的 sealed 类型都不判定；`default` 只认 `throw` 语句为「传播」。
- **NeoForge 只覆盖最小能力集**：`[[mods]]` 身份、`[[mixins]]`、`[[dependencies.<modid>]]` 子集；其它表块与键一律记
  `unmappedDeclarations` 并拒绝。`modLoader` 必须是 `javafml`；`loaderVersion`/`license`/`issueTrackerURL`/`logoFile`
  属平台级元数据，UMIR v1 没有等价字段，既不映射也不产生未映射声明（显式取舍）。
- **不实现**：跨加载器依赖替代、事件总线、Mixin 字节码变换；依赖版本范围仍只做无损搬运。
- **SC003 未扩展**到 `Objects.isNull`（它在 SC005 里）/`Optional` 空判的降级模式：这是本轮的非必做项，
  必做 1–4 已完成且审查时间优先留给必做项。

## 六、验收命令结果

```
./gradlew clean check   → BUILD SUCCESSFUL，195 个测试 0 失败
./gradlew staticCheck   → OK: 0 findings — SC001..SC007 全部通过，检查范围 [src/main/java]
@ExplicitAbstain        → 0 处使用（仅注解定义与规则自身的注解名扫描）
ContractIntegrityTest   → 通过（清单已在本轮决策下重算并重新锚定）
ClauseCoverageTest      → 通过（7 条 RULE 执行器对应 SC001–SC007，条款 16 条全部可解析）
```
