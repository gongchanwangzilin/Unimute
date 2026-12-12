# NeoForge 能力白名单与失效条件（第四轮）

本文是 `dev.unimute.convert.NeoForgeConverter`、`dev.unimute.depend.NeoForgeModsToml` 与
`dev.unimute.convert.MixinClassReader` 的**判定依据**：每一条「加载器能映射」都写出为什么等价、什么条件下失效；
每一条「加载器拒绝」都写出拒绝的理由形态。执行器是这三个类，证据是 `RealArtifactTest` 里跑的真实制品。

统计口径声明（AGENTS.md 第 10 条）：下表所有结论来自**真实下载制品**，逐个制品名、sha256 与下载来源都写在
下面；本文件不含任何「拒绝率」统计，也不把样本统计冒充实测。

## 1. 真实语料（实测）

下载来源：Modrinth 官方 CDN（`https://cdn.modrinth.com/...`），`game_version=1.21.1`，`loader=neoforge`。
目录：`~/.capy/work/round4/mods/`（同一台设备，测试直接读取）。sha256 由 `RealArtifactTest` 逐个核对，
不符即失败（防止语料被替换）。

| 制品 | sha256 | 结论（`LoaderPipeline.loadAgainstHostJar`） | 一句话原因 |
| --- | --- | --- | --- |
| `cloth-config-15.0.140-neoforge.jar` | `65e722e0d98431a07c45f8bdd8d529a217cc8c175fde1740248bd5c1b4f3c0d4` | **Planned**（`modIds=[cloth_config]`，0 个插槽） | 无 `[[mixins]]`、无非映射声明，转换与预检都走完 |
| `appleskin-neoforge-mc1.21-3.0.9.jar` | `38b48dd6231341c9f964ce6e42c57ec866c6cc8f72bec938390a59bafb3922df` | Refused `UNMAPPED_DECLARATIONS` | 依赖 `side="CLIENT"`（单侧限定）在 UMIR v1 无字段表达（G4） |
| `Jade-1.21.1-NeoForge-15.10.6.jar` | `276f1f65a20d04f536989c4f311949d770b52c440c23c2b904a08860f3c93810` | Refused `UNMAPPED_DECLARATIONS` | 22 条：mixin 字段/方法声明注解（`@Shadow`/`@Final`/`@Mutable`）、`@Inject` 选择器缺描述符、`injectors`（G2、G3、G5） |
| `curios-neoforge-9.6.1%2B1.21.1.jar` | `84188457b9ef22e74113f1856fca7ffeb1195445627bfdf976f2e3006f0f3f5b` | Refused `UNMAPPED_DECLARATIONS` | 28 条：同上，另加 `[modproperties.curios]`（G7） |
| `jei-1.21.1-neoforge-19.76.1.483.jar` | `84d497eb971c0cc27421dfa98cd4f64a6b8a5d2d9de958efc12b56ce36449762` | Refused `UNMAPPED_DECLARATIONS` | 4 条：`ordering="AFTER"`、`side="CLIENT"`、`[modproperties.jei]`（G4、G7） |
| `balm-neoforge-1.21.1-21.0.67.jar` | `eaae887582a67a02f55a970ec2d7353f1886a99924ed6144aa4d898266606c34` | Refused `NEOFORGE_ENTRYPOINT_AMBIGUOUS` | 两个 `@Mod` 类（主类 + 客户端类），v1 无「多入口」表达（G1） |

三条被真实制品推翻的旧判定（本轮修掉，不是放宽）：

1. **`@Mod` 构造器必须是 `<init>::()V`**（第三轮结论）。实测三件带参数：`AppleSkin <init>(IEventBus;ModContainer)V`、
   `Jade <init>(IEventBus)V`、`JEI <init>(IEventBus;Dist)V`。见第 3 节。
2. **`version` 只能是字面量**。appleskin / Jade 都写 `${file.jarVersion}`。见第 4 节。
3. **TOML 字面量只能是单行**。balm / cloth-config / curios / jei 用 `'''多行字面量'''` 写 `description`，
   jei 还大量用行尾 `#mandatory`。见第 5 节。

另：第三轮记录的「jei 卡在 `version="19.76.1.483" #mandatory` 的行内注释」与实测不符——行内注释在第四轮之前的
`stripComment` 里已经正确剥离；jei 的真实阻塞点是第 51 行的 `description='''`（多行字面量）。这条纠正记录在此，
以免下一轮按错误的根因去改去注释逻辑。

## 2. `[[mods]]` 与顶层键

| 声明 | 处理 | 依据 |
| --- | --- | --- |
| `[[mods]].modId` | 映射为 `UmIr.Identity.id`，必须匹配 `^[a-z0-9_-]{2,64}$` | NeoForge 资源位置同规则；IR 身份的另一半 |
| `[[mods]].version` | 映射为 `UmIr.Identity.version`（可含 `${file.jarVersion}`） | 见第 4 节 |
| `[[mods]].displayName` | 映射为 `UmIr.Identity.name`（缺失即 `null`，不填默认值） | 唯一有 IR 字段的展示性键 |
| `[[mods]]` 的 `description` / `authors` / `credits` / `logoFile` / `displayURL` / `issueTrackerURL` / `license` / `displayTest` | 展示性，不映射也不报未映射 | 不影响加载结果；`displayTest` 只影响客户端联机提示 |
| 顶层 `loaderVersion` / `license` / `issueTrackerURL` / `logoFile` / `logoBlur` / `displayName` / `description` / `authors` / `credits` / `displayURL` | 展示性平台元数据，不映射也不报未映射 | 顶层展示键是「所有 `[[mods]]` 的默认值」，只有展示效果；IR 只记录 `[[mods]]` 的 `displayName` |
| 顶层 `modLoader` | 只接受 `javafml`；其它取值记未映射 | 非 `javafml` 的入口不是 `@Mod` 类，入口点映射不成立 |
| 其它顶层键 / 其它表块 / 其它 `[[mods]]` 键 | 记未映射并拒绝（CLS-006） | 未知语义，搬运即丢失 |

失效条件：如果某一版 NeoForge 让上述「展示性」键参与准入（例如 `displayTest` 变成加载期强制项），
或让 `[[mods]]` 里出现影响注册行为的键，本白名单必须重新裁定。

## 3. `@Mod` 类 → INIT 插槽：记录真实描述符（修订第三轮决策）

**映射**：制品里恰好一个类带 `Lnet/neoforged/fml/common/Mod;` 时，把它的**唯一一个 public 构造器**搬到
`UmIr.Slot.INIT` 上：`methodName="<init>"`，`descriptor` = **字节码里实测的那个描述符**（例如
`(Lnet/neoforged/bus/api/IEventBus;Lnet/neoforged/fml/ModContainer;)V`）。

**为什么记录真实描述符，而不是编一个约定**：第三轮要求 `()V`，等于要求真实模组符合一个它们从不遵守的形态。
真实 NeoForge 模组的 `@Mod` 类构造器由 FML 在模组构造阶段注入实参（`IEventBus`、`ModContainer`、`Dist` 等），
`<init>()V` 只存在于极少数不注入任何东西的模组。若 IR 里写 `()V`：

- 对 5/6 个真实制品，拒绝理由会指向「模组没有无参构造器」——而真正缺的是宿主侧的实参来源，
  归因错在模组身上（违背 AGENTS.md 第 4 条的「缺口与缺陷分开」）；
- 对真正只有 `()V` 的模组，`()V` 恰好是实测值，不需要「约定」。

记录实测描述符之后，IR 的入口点与制品字节码逐字符一致，**宿主能否调用**变成宿主侧能力问题（见下的缺口 G0），
而不是一个被写进 IR 的谎言。

**唯一性规则**：public 构造器数量必须是 1。

- 0 个 public 构造器 → `NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE`，detail 列出**实测到的全部构造器**（含可见性）；
- ≥2 个 public 构造器 → 同一个码，detail 同样列出全部构造器。不按「取第一个」「取无参的那个」猜。

**失效条件**：如果 NeoForge 允许一个模组类有多个都会被调用的构造器（目前不允许），或允许 `@Mod` 出现在接口/枚举上，
唯一性规则必须重订。若将来宿主能注入实参，本映射不需要改——描述符已经是真实的，只需要宿主侧补齐对象。

**G0（宿主侧能力缺口，第五轮起有契约）**：宿主 INIT 阶段目前只能执行无参构造器。要执行带 `IEventBus` /
`ModContainer` 参数的构造器，宿主需要提供这两个类型的等价物（事件总线、模组容器句柄），并保证语义与 FML 一致
（例如 `IEventBus` 必须是该模组自己的总线，而不是全局总线）。第五轮把这件事故定为可判定的契约：
`dev.unimute.preflight.EntrypointArgumentPreflight` 在预检阶段逐参数对照宿主的能力声明，不在清单内的类型按
`ENTRYPOINT_ARGUMENT_UNSUPPORTED` 明确拒绝（能力缺口，不判模组缺陷）；`Dist` 明确不进清单——它是平台穷举常量，
宿主伪造侧标记会把模组送上错误回合。接口、清单理由与「为什么不扩 schema」见
`docs/entrypoint-argument-contract.md`。在这些对象就位之前，带参数构造器的入口点<b>不可执行</b>：
IR 是忠实的（记录事实），预检能判定，宿主执行器仍未实现。

## 4. `${file.jarVersion}` 版本占位符

**映射**：`[[mods]].version` 里出现 `${file.jarVersion}` 时，用制品 `META-INF/MANIFEST.MF` **主节**的
`Implementation-Version` 代入（JAR 规范：ISO-8859-1、续行以单个空格开头、主节以空行结束）。

**依据**：这是 FML 自己在模组构造前做的事——`${file.jarVersion}` 的唯一文档化来源就是制品 MANIFEST 的
`Implementation-Version`。实测：appleskin → `3.0.9+mc1.21`，Jade → `15.10.6+neoforge`，两者都进入了 IR 的
`Identity.version`。

**拒绝分支**（都不把占位符当版本号放行）：

| 情形 | 码 |
| --- | --- |
| 没有 `META-INF/MANIFEST.MF` | `NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED` |
| 有 MANIFEST 但主节没有 `Implementation-Version`（或为空） | `NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED`（detail 列出实测主节属性） |
| 出现非 `${file.jarVersion}` 的占位符（如 `${gradle.version}`） | `NEOFORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED` |

失效条件：若 NeoForge 增加新的占位符（例如 `${file.jarVersion}` 之外的构建期变量），必须在同一处补上来源，
否则一律拒绝——不做「猜一个」的兜底。

## 5. TOML 读取（`NeoForgeModsToml.scan`）

唯一读取入口，转换器与依赖映射共用，避免两边各写一份转义规则。

| 形态 | 支持 | 说明 |
| --- | --- | --- |
| 单行 basic `"..."`，转义 `\" \\ \n \t \r` | 是 | 其它转义（`\uXXXX` 等）报具体字符与位置后拒绝 |
| 单行 literal `'...'` | 是 | 无转义 |
| 多行 basic `"""..."""` | 是 | 吞掉紧跟起始分隔符的一个换行；收尾后只允许空白与行尾注释 |
| 多行 literal `'''...'''` | 是 | 同上，无转义（真实制品的 `description` 主要用这一形态） |
| 行尾 `#` 注释 | 是 | 引号内的 `#` 保留（`versionRange=">=1.0#build"`） |
| 布尔 / 整数 / 浮点标量 | 识别但**不映射** | 合法 TOML，不能报成格式错误；UMIR v1 只承接字符串，报为未映射（`[[mods]]` 的键报格式缺陷） |
| 内联数组 / 内联表 / 日期时间 | 拒绝（`MalformedValue`） | 不做形式推断 |

失效条件：多行字符串里以 `[` 开头的行会被当成表头吗？不会——多行字符串在起始行的读取过程里被整体消费，
续行不进入语句流。但**表头写在多行字符串里**这种写法（TOML 不允许）不在保证范围内。

## 6. `[[dependencies.<modid>]]` 字段

| 字段 | 处理 | 依据 |
| --- | --- | --- |
| `modId` | 必需，映射为 `UmIr.Dependency.modId` | 被依赖方 |
| `type` | 必需，`required/optional/incompatible/discouraged` → `REQUIRED/RECOMMENDS/BREAKS/SUGGESTS` | NeoForge 四枚举语义，见 `NeoForgeModsToml` 类注释 |
| `versionRange` | 逐字符搬运（缺失即 `null`，不编默认值） | 不做区间求解 |
| `ordering="NONE"` | **值特定白名单**：不映射、不报未映射 | NeoForge 的 `NONE` 就是「没有加载顺序约束」，与 IR 里「没有顺序字段」逐字同义 |
| `side="BOTH"` | **值特定白名单**：不映射、不报未映射 | 「两侧都要」与没有 side 字段的 `REQUIRED` 完全同义 |
| `ordering=BEFORE/AFTER/BY_DEPENDENCY_ORDERING` | 拒绝（未映射，LOADER_DEFECT） | 真实加载顺序语义，IR 无顺序插槽（G4） |
| `side=CLIENT/SERVER` | 拒绝（未映射，LOADER_DEFECT） | 单侧限定，IR 的 dependency 无 side 字段（G4） |
| `mandatory` | 字符串形式 → MOD_DEFECT；布尔形式 → LOADER_DEFECT（未映射） | Forge 布尔语义与 NeoForge `type` 不同，`false` 无 IR 对应 |
| 其它字段 | 拒绝（未映射） | 未知语义 |

失效条件：`side="BOTH"` 与 `ordering="NONE"` 的白名单以「宿主不区分客户端/服务端」为前提。宿主一旦引入单侧
装载，`side` 就必须进 IR（这需要改 schema，主 AI 决定）。

## 7. `[[mixins]].config` 与 Mixin 配置键

| 键 | 处理 | 依据 |
| --- | --- | --- |
| `package` | 必需，映射为 `UmIr.MixinConfig.packageName` | Mixin 类清单的公共包前缀 |
| `mixins` / `client` / `server` | 三者的取值都是「`package` 内类简单名」数组，**一并映射**进 `MixinConfig.mixins` | v1 宿主是客户端与服务端同进程的整合宿主，客户端专用 Mixin 在该宿主上同样适用；三者语义差别只在单侧可见性（G6） |
| `required` | 接受，不映射 | 表示「配置缺失即失败」，加载器的转换把「配置缺失」直接判为 `MIXIN_CONFIG_ABSENT` |
| `compatibilityLevel` | **白名单，忽略** | 只声明 Mixin 生成字节码的 Java 目标级别，不改变注入目标集合 |
| `minVersion` | **白名单，忽略** | Mixin 运行时版本下限；宿主不装 Mixin，该值对注入目标集合无影响 |
| `refmap` | **白名单，忽略** | 运行期重映射表，由 Mixin 在混淆环境里消费。UMIR 已把解析后的 `targetClass#member` 写成字面量，预检按字面量对着宿主字节码核对；名字对不上就拒绝（fail-closed），因此这里丢掉 refmap 不会让加载器悄悄注入到错误成员 |
| `injectors` | 拒绝（未映射） | 它改变注入点的要求语义（`defaultRequire` 等），忽略会让加载器加载一份与模组意图不同的注入集合（G3） |
| 其它键 | 拒绝（未映射） | 未知语义 |

失效条件：

- `refmap` 白名单只在「宿主按命名（named）字节码解析注入目标」时成立。宿主一旦要跑混淆（intermediary/official）
  产物，`refmap` 必须变成必需输入，否则名字解析会静默落到另一个成员上——届时这条白名单立即失效。
- `client` / `server` 一并映射只在整合宿主上成立。专用服务端宿主需要「per-mixin side」字段（G6），
  而 UMIR v1 没有这个字段。

## 8. 记录但本轮不修的缺口

| 编号 | 缺口 | 后果 | 为什么本轮不修 |
| --- | --- | --- | --- |
| G1 | 多个 `@Mod` 类（主类 + 客户端类，balm 实测） | `NEOFORGE_ENTRYPOINT_AMBIGUOUS` 拒绝 | IR 的入口点没有「侧」的概念，选一个就是猜；需要先决定多入口表达 |
| G2 | Mixin 声明注解（`@Shadow`/`@Final`/`@Mutable`/`@Unique`，Jade/curios 实测） | 记未映射并拒绝 | `@Final`/`@Mutable` 会改目标成员修饰符，IR 无对应插槽；`@Shadow` 不产生注入点，但与它们混在同一套白名单里就会顺手放行语义变更 |
| G3 | `injectors`（Jade/balm 实测） | 记未映射并拒绝 | 需要把 `defaultRequire` 等要求搬进 IR |
| G4 | `ordering=BEFORE/AFTER`、`side=CLIENT/SERVER`（appleskin/jei 实测） | 记未映射并拒绝 | 依赖 schema 没有顺序与 side 字段；改 schema 不在本轮授权范围 |
| G5 | `@Inject` 的 `at=@At(...)` 注入点（HEAD/RETURN/INVOKE…） | **静默丢弃**（MixinClassReader 只记录 `method` 选择器） | 这是第四轮之前就存在的边界，UMIR 的 `InjectionTarget` 只有 `(targetClass, member, strategy)`，没有注入点字段。要修必须同时改 schema 与全部样本；本轮只把它写清楚，避免下一轮误以为已经覆盖 |
| G6 | per-mixin side（`client`/`server` 清单的可见性） | 客户端 Mixin 在专用服务端宿主上也会被计划 | 同上，IR 无字段 |
| G7 | `[modproperties.<modid>]`（curios/jei 实测） | 记未映射并拒绝 | 跨模组元数据约定，IR 无位置 |
| G8 | 混淆宿主下的 `refmap` 重映射 | 目前 fail-closed（名字对不上则拒绝） | 需要混淆映射表输入，超出本轮 |

G5 是需要主 AI 特别注意的一条：它不是「拒绝」而是「未覆盖而不报」，与 AGENTS.md 第 2 条（不允许隐藏错误）
的精神相冲突。本轮把它写进本文件而不是悄悄留着，是因为修它必须动 schema 与所有既有样本，
不属于「修掉真实制品暴露的根因」授权范围。

## 9. 测试映射

| 判定 | 测试 |
| --- | --- |
| 六个真实制品逐个走 `LoaderPipeline.loadAgainstHostJar`，至少一个 Planned，且不出现 `MIXIN_TARGET_UNRESOLVED` | `RealArtifactTest#everyRealArtifactEndsInAPlanOrASpecificRefusal` |
| 带参数构造器的 `@Mod` 类 → 记录实测描述符 | `RealArtifactTest#plansAFixedSampleWhoseModClassTakesInjectedConstructorArguments`、`NeoForgeConverterTest#mapsTheMeasuredConstructorDescriptorInsteadOfAssumingNoArgsConstructor` |
| 0 个 / ≥2 个 public 构造器 → 拒绝并列出实测构造器 | `RealArtifactTest#refusesAFixedSampleWithoutAnyPublicConstructor`、`#refusesAFixedSampleWithTwoPublicConstructors`、`NeoForgeConverterTest#refusesWhenTheModClassHasNoPublicConstructor`、`#refusesWhenTheModClassHasMoreThanOnePublicConstructor` |
| `${file.jarVersion}` 从 MANIFEST 解析 / 缺失即拒绝 | `RealArtifactTest#resolvesTheFileJarVersionPlaceholderFromTheManifest`、`#refusesTheFileJarVersionPlaceholderWithoutAManifest`、`NeoForgeConverterTest#resolvesFileJarVersionFromTheManifest`、`#refusesFileJarVersionWithoutAManifest`、`#refusesFileJarVersionWhenTheManifestLacksImplementationVersion`、`#refusesAnUndefinedVersionPlaceholder` |
| 行内注释与多行字面量 | `RealArtifactTest#acceptsInlineCommentsAndMultilineLiteralDescriptions`、`NeoForgeConverterTest#stripsInlineCommentsAndAcceptsMultilineLiteralDescriptions` |
| `client`/`server` 清单真正映射，无行为语义的键不产生未映射 | `RealArtifactTest#mapsCuriosShapedMixinConfigKeysThroughThePipeline`、`NeoForgeConverterTest#mapsClientAndServerMixinListsLikeTheMainList` |
| `injectors` 继续拒绝 | `RealArtifactTest#refusesInjectorsThroughThePipeline`、`NeoForgeConverterTest#refusesInjectorsKeyBecauseItChangesInjectionSemantics` |
| 同一个 Mixin 类出现在两个清单 → 拒绝 | `NeoForgeConverterTest#refusesAMixinClassListedInTwoLists` |
| `ordering="NONE"` / `side="BOTH"` 白名单 | `NeoForgeConverterTest#stripsInlineCommentsAndAcceptsMultilineLiteralDescriptions`（样本里同时出现两者且零未映射）、`DependencyMappingTest#neoForgeSideFieldRefusesAsLoaderDefect`（`side="CLIENT"` 仍拒绝） |
