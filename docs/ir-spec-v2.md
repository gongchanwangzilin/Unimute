# UMIR v2.0.0 中间表示规范（原生输入）

本规范是 v1 的**超集**：v1 的字段名、类型、必填/可选一律不变，v2 只解决「UMIR 就是原生输入」这一件事。

权威载体是 **`schema/umir-v2.schema.json`**：字段名、类型、必填/可选都由 schema 定义，本文件是它的人类可读投影。
v1 的 `schema/umir-v1.schema.json` 与 `docs/ir-spec-v1.md` **继续被读，一个字节不改**——两个版本各自一份
schema，读取端按 `umirVersion` 分派：已知集合 `{1.0.0, 2.0.0}`，集合外带码拒绝，不猜、不降级。

## 0. v2 相对 v1 的全部变化

| 位置 | 变化 | 为什么原生需要 |
| --- | --- | --- |
| `/sourceLoader` 与 `/origin/loader` | 枚举增加 `UNIMUTE` | 原生件不是第四家上游，是 Unimute 自己的格式；`origin.loader` 写它才读得出「这条声明出自这份 UMIR 描述符」 |
| `/entrypoints[]/side` | 新增，可选，缺省取 `mod.side` | 原生件常常一个类里同时有客户端与服务端入口，整件侧别太粗 |
| `/entrypoints[]/order` | 新增，整数，`sourceLoader=UNIMUTE` 时必填 | 上游三族靠「声明顺序」这个隐含裁决，原生件没有这个凭据；`CLS-007` 的确定性在原生这条路上靠它才有落点 |
| `RegistrationIntent.Provenance` | 增加 `DECLARED`（Java 侧枚举，不在 JSON schema 里） | 前三个值都在回答「我是怎么从字节码里推出来的」；原生件的值是作者写下的，混进去审计就分不清 |
| `umirVersion` | `const "2.0.0"`，读取端按已知集合分派 | 两个版本并存，v1 文档必须继续被读 |

### 0.1 符号身份是 26 官方名，版本无关

IR 里的类名/成员名是**规范身份**，取 26 版本的官方（Mojang 发布）API 名；1.20.1 的名字只由 `MappingProfile`
在解析层给出，**IR 里一个字节都不出现**。解析不到不是「类不存在」，是**映射债**，带码归加载器自身。
「无混淆版本」必须能表达成一份普通 profile（identity 映射），不许写成特例分支。

### 0.2 加载器身份查询分两类，不许混

原生件没有上游加载器，所以「问上游」与「问模组」必须分开答：

| 查询 | 对原生件怎么答 | 依据 |
| --- | --- | --- |
| `Platform.isForge()` / `isFabric()` / `isNeoForge()` | **一律 `false`** | 事实就是没有上游加载器，`false` 不是缺省而是答案 |
| `Loader.getModContainer(id)` / `isModLoaded(id)` | **照常答**，答的是 Unimute 自己的容器 | 原生件也是模组，只是来源不同 |

Unimute 自己的身份枚举里加 `UNIMUTE`，与三家并列但语义是「宿主自身」，不是第四家上游。
报表口径同批改：`LoadReport.Loader` 加 `UNIMUTE`，`loaderOf()` 不许落 `UNKNOWN`——「未知来源」与「原生来源」
必须是两个值，否则原生件会被静默算进未知桶。


## 1. 顶层结构

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/umirVersion` | const "2.0.0" | 必填 | 中间表示版本；v2 固定为 2.0.0。读取端按已知集合 `{1.0.0, 2.0.0}` 分派，集合外带码拒绝 |
| `/sourceLoader` | enum(FABRIC, FORGE, NEOFORGE, UNIMUTE) | 必填 | 来源格式：这份 UMIR 由哪种格式的描述符写下。`UNIMUTE` 是原生输入（Unimute 自己的格式），不是第四家上游；它是格式所有者名，与前三个值同构。转换后不参与运行，只用于溯源、审计与报表口径 |
| `/side` | enum(CLIENT, SERVER, BOTH) | 可选 | 模组声明的侧别；字段缺失等价于 BOTH（Fabric 的 `environment="*"`、NeoForge `@Mod` 不带 `dist`） |
| `/artifact` | artifact | 必填 | 来源制品标识 |
| `/mod` | identity | 必填 | 模组身份 |
| `/entrypoints` | array\<entrypoint\> | 必填 | 入口点；按 slot 序号、类名、方法名排序后写入 |
| `/mixins` | array\<mixinConfig\> | 必填 | Mixin 配置；按 configId 排序后写入 |
| `/dependencies` | array\<dependency\> | 必填 | 依赖声明；按 modId、kind 排序后写入 |
| `/unmappedDeclarations` | array\<unmapped\> | 必填 | 已识别但无法转换的声明。**两道门**：schema 里 `maxItems: 0`（非空在结构层就过不去）、运行期 `CLS-006` 再判一次（非空即拒绝加载）。归因按来源分：转换来源非空 ⇒ `LOADER_DEFECT`（「转换不完整」归加载器自身）；原生来源非空 ⇒ 同样 `LOADER_DEFECT`，因为这里没有转换这一步，出现非空只能是 Unimute 自己的描述符写坏了，**不是** `MOD_DEFECT` |
| `/carriedDeclarations` | array\<unmapped\> | 可选 | 加载器知道没承载、但在宽松模式下仍带着加载的那批声明。与 `/unmappedDeclarations` 判据方向相反：那个是「带着它就不许加载」，这个是「带着它加载了，判决词必须是 `REFUSED`（加载器自身的债）并在启动摘要逐条列出放弃了什么」。缺省空数组 |

## 2. 定义字段

### artifact —— 制品标识

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/artifact/fileName` | string | 必填 | 制品文件名，不含目录（杜绝绝对路径） |
| `/artifact/sha256` | string | 必填 | 制品内容 SHA-256，64 位小写十六进制 |
| `/artifact/sizeBytes` | integer | 必填 | 制品字节数，正整数 |
| `/artifact/breaks` | array\<object\>?（可空） | 可选 | 「不兼容」声明，元素为 `{modId, versionRange, source}`。缺省或 null 与空表同义（＝没有这类声明）；**不参与拒绝判决**，只由冲突仲裁消费——它不是加载器的判据，是模组自己说的「别和谁一起装」 |

### identity —— 模组身份

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/identity/id` | string | 必填 | 模组标识，沿用来源加载器命名空间规则（`[a-z0-9_-]{2,64}`） |
| `/identity/version` | string | 必填 | 模组版本字符串，原样保留，不做语义解释 |
| `/identity/authors` | array\<string\> | 可选 | 作者串，**只承载展示信息**：Fabric 的两种形态（`["a","b"]` 与 `"a, b"`）都收成数组、整体作为一个元素，不按逗号猜着拆；Forge / NeoForge 的 `authors` 是纯文本字段， 同样原样保留。缺失即空数组，不填默认值，不参与任何兼容判定 |
| `/identity/name` | string?（可空） | 可选 | 展示名，无行为语义 |
| `/identity/provides` | array\<object\> | 可选 | 别名供货声明（fabric.mod.json 的 `provides`），**生效字段**：每项带 `modId`（本制品提供的模组标识，另有可选 `origin`）。依赖解析按它判 REQUIRED 是否被满足，不是台账；同一标识被两个不同制品以真名声明时由装配层判冲突并拒绝。没有 provides 的制品写空数组 |
| `/identity/accessWideners` | array\<object\> | 可选 | 访问扩宽声明（AW），**生效字段**：每条 `declarations` 带 `modifier`（ACCESSIBLE/EXTENDABLE/MUTABLE）、`kind`（CLASS/METHOD/FIELD）与 `target`，宿主类加载器据此放宽访问 |
| `/identity/ignoredKeys` | array\<string\> | 可选 | 模组级元数据里已识别但无语义的键（展示字段、ApiStatus 标注这类），按字典序留痕；与 `/mixinConfig/ignoredKeys` 分工不同 |

### origin —— 溯源

`origin.path` 是制品内文件路径，`origin.pointer` 只放定位、不含文件路径：JSON 声明用 JSON 指针（以 `/` 开头），
字节码位置用 `类#成员@注解`。因为 `unmapped` 结构里没有 `path` 字段，它的 `pointer` 采用 `文件#指针` 形式。

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/origin/loader` | enum(FABRIC, FORGE, NEOFORGE, UNIMUTE) | 必填 | 来源格式类型；原生件的每条声明出自 Unimute 自己的描述符，写 `UNIMUTE` 与 `origin.path`/`pointer` 一起读才是完整溯源 |
| `/origin/path` | string | 必填 | 制品内文件路径，例如 `fabric.mod.json` |
| `/origin/pointer` | string | 必填 | 定位指针：JSON 指针，或字节码位置（`类#成员@注解`） |

### entrypoint —— 归一化入口点

来源加载器把入口点表达为“实现了某个接口的类”。UMIR 把它展开成**加载器定义的插槽 + 显式方法 + 描述符**，
方法名与描述符由插槽契约决定，不来自模组声明。这是“转换式统一”与“寄生式适配”的分界点。

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/entrypoint/slot` | enum(PRE_LAUNCH, INIT, CLIENT_INIT, SERVER_INIT) | 必填 | 加载器定义的插槽，与来源加载器的键无关 |
| `/entrypoint/className` | string | 必填 | 入口点类全限定名 |
| `/entrypoint/methodName` | string | 必填 | 入口点方法名，由插槽契约决定 |
| `/entrypoint/descriptor` | string | 必填 | JVM 方法描述符，例如 `()V` |
| `/entrypoint/sourceInterface` | string?（可空） | 可选 | 来源加载器要求实现的接口，仅用于溯源 |
| `/entrypoint/classEntry` | string | 必填 | 入口点类在制品内的条目路径 |
| `/entrypoint/methodReference` | object | 可选 | `Class::method` 写法的入口点：`kind`（STATIC/INSTANCE）+ `descriptor`。缺失表示按 `sourceInterface` 契约解析 |
| `/entrypoint/methodReference/kind` | enum(STATIC, INSTANCE) | 必填 | 调用形态：静态方法直接调用，实例方法先取单例再调用 |
| `/entrypoint/methodReference/descriptor` | string | 必填 | 方法描述符，例如 `(Lnet/minecraft/client/MinecraftClient;)V` |
| `/entrypoint/origin` | origin | 必填 | 溯源 |
| `/entrypoint/side` | enum(CLIENT, SERVER, BOTH) | 可选 | 这条入口自己的侧别；**缺省取 `mod.side`，不是 `BOTH`**——缺省跟随模组声明，不把「没写」当成「两侧都跑」。判定点仍是预检：不兼容时逐条记 `Plan.sideInapplicable`，不拒绝加载 |
| `/entrypoint/order` | integer（≥0） | 可选 | 确定性次序键：排序键 `(slot, order, className, methodName)`。同一个 `(slot, order)` 下允许多条，靠后两个键定序。转换来源由转换器按声明顺序填；`sourceLoader=UNIMUTE` 时 schema 用 `if/then` 强制必填 |

### injectionTarget —— 注入目标

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/injectionTarget/targetClass` | string | 必填 | 被注入类的全限定名 |
| `/injectionTarget/member` | string | 必填 | 被注入成员：方法选择器或 `name+descriptor` |
| `/injectionTarget/strategy` | enum(OVERWRITE, INJECT, REDIRECT, MODIFY_ARG, MODIFY_VARIABLE, ACCESSOR, INVOKER) | 必填 | 注入策略；OVERWRITE 为排他策略，参与冲突判定 |
| `/injectionTarget/origin` | origin | 必填 | 溯源，指向 Mixin 类内的注解位置 |
| `/injectionTarget/memberNamespace` | enum(INTERMEDIARY, SRG, MOJMAP, MOD_OWN, UNKNOWN) 或 null | 可选 | 选择器成员名的命名空间。`UNKNOWN` 是合法值（写了但判不出来，保留原文供下游拒绝或降级），**`null` 只表示没写**——两者不许合并：前者是证据，后者是缺席。当前实现里该字段非空，实际输出总是五个枚举值之一；schema 留 null 只为将来能表达『缺席』 |
| `/injectionTarget/requiredCount` | integer ≥ 0 | 可选 | 匹配数要求（上游 `@Inject(require=N)`）：0 = 没有计数要求（零匹配也合格），1 = 至少一处，N>1 = 至少 N 处。缺键 = 声明里没写 `require`（上游缺省 0），**不许写 null**——「没写」与「写了 0」在上游语义里等价，但前者是「作者没提要求」、后者是「作者明说零处也行」 |
| `/injectionTarget/priority` | integer | 可选 | 同一落点上多条声明的稳定次序（上游 `@Mixin(priority=…)`），数值越大越先应用；缺键 = 作者没写（上游缺省 1000），**不许写 null** |
| `/injectionTarget/slice` | object\<slice\> 或 null | 可选 | `@Slice` 窗口；null 表示模组没写 slice（按注解缺省取全方法范围），非 null 但含 `UNRECOGNIZED` 表示写了加载器不解释的 `@At`，调用方必须拒绝而不是当成没写 |

### slice —— `@Slice` 窗口

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/slice/from` | sliceAt 或 null | 必填 | 窗口起点；null 表示只写了 `to` |
| `/slice/to` | sliceAt 或 null | 必填 | 窗口终点；null 表示只写了 `from` |

两端都为 null 不合法（那就是没写 slice，用 `/injectionTarget/slice = null` 表示）。

### sliceAt —— 一个 `@At` 形态

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/sliceAt/kind` | enum(INVOKE, FIELD, NEW, INSTANTIATE, CONSTANT, JUMP, UNRECOGNIZED) | 必填 | 落点类型；`UNRECOGNIZED` 表示加载器不解释这个形态，调用方必须拒绝 |
| `/sliceAt/target` | string 或 null | 必填 | 落点成员；非 INVOKE/FIELD 可为 null，`UNRECOGNIZED` 时必须非空（保留原始写法供拒绝理由引用） |
| `/sliceAt/ordinal` | integer ≥ -1 | 必填 | 同名候选里取第几个；-1 表示注解没写 |
| `/sliceAt/args` | array\<string\> | 必填 | 额外参数（`CONSTANT` 的常量文本等），按声明顺序 |

### mixinClass —— Mixin 类

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/mixinClass/className` | string | 必填 | Mixin 类全限定名 |
| `/mixinClass/classEntry` | string | 必填 | Mixin 类在制品内的条目路径 |
| `/mixinClass/side` | enum(CLIENT, SERVER, BOTH) | 必填 | 该类生效的侧别：`client` 清单 → CLIENT、`server` 清单 → SERVER、`mixins` 清单 → BOTH，再与 `fabric.mod.json#/mixins` 对象形式的 `environment` 求交；没有单侧声明时为 BOTH。只约束这一类，不改变模组级 `/side` |
| `/mixinClass/injectionTargets` | array\<injectionTarget\> | 必填 | 按 targetClass、member、strategy 排序 |
| `/mixinClass/optional` | boolean | 可选 | `@Pseudo` 声明的可选目标：目标类缺失时允许跳过 |
| `/mixinClass/finalMembers` | array\<string\> | 可选 | `@Final` 标注的目标成员（name+descriptor，与 `shadowMembers` 同一种写法），按固定排序键排序。只承载声明；**它是成员级事实，不是类级**——把它当类级会让整类被抬到最高优先级，抢占顺序与上游相反而且一声不响。写在类上的 `@Final` 带码拒绝（`mixin-final-without-member`），不退化成类级声明 |
| `/mixinClass/priority` | int, ≥0 | 可选 | `@Mixin(priority)` 的声明值。**只承载声明，不折算默认值**：没声明就是空，默认 1000 属运行期语义（类级 > 配置 `mixinPriority` > 1000，由消费方一处实现）。写成带默认值的必填会让「模组声明 1000」与「加载器没读到」在数据上分不开；负值属非法声明，转换期拒绝 |
| `/mixinClass/shadowMembers` | array\<string\> | 可选 | `@Shadow` 声明的成员（name+descriptor），只承载声明；运行期语义属注入层 |
| `/mixinClass/origin` | origin | 必填 | 溯源，指向该 Mixin 在配置文件中的声明 |

### mixinConfig —— Mixin 配置文件

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/mixinConfig/configId` | string | 必填 | 配置标识；v1 内等于制品内路径 |
| `/mixinConfig/configEntry` | string | 必填 | 配置文件在制品内的条目路径 |
| `/mixinConfig/packageName` | string | 必填 | Mixin 包名 |
| `/mixinConfig/required` | boolean | 必填 | 配置自身的 required 声明（缺省 true；优先级：config.required > injectors.defaultRequire > true）。false 表示目标缺失时允许跳过 |
| `/mixinConfig/requiredCount` | integer | 可选 | 每条注入至少匹配多少处（`injectors.defaultRequire` 的计数形态，缺省取上游 `MixinConfig#defaultRequireValue` 的字面初值 0）。布尔只说「缺了要不要跳过」，计数说「匹配数够不够」；0 = 不做计数要求（任何匹配数含零都合格，永不因匹配数失败）；1 = 至少一处；>1 = 至少 N 处，强制点上线前以 `MIXIN_REQUIRE_COUNT_UNSUPPORTED` 拒绝；负数在解析注解时折成实际值、不许进中间表示。与 `required` 的分工：那个管「目标类不在就跳过配置」（缺席），这个管「目标类在但一处都没匹配算不算失败」（零匹配） |
| `/mixinConfig/priority` | integer | 可选 | Mixin 配置优先级（上游 `mixinPriority` 的两种写法之一，缺省 1000）。它决定多个 mixin 打同一个类时的先后；缺省不写时按 1000 解释，负数在构造器里拒绝。上游合法值域含 0（最低），所以「0」不许被当成「没写」。 |
| `/mixinConfig/mixinPriority` | integer | 可选 | 与 `priority` 同义的别名（上游配置键的两种写法）。两者同时出现时以 `priority` 为准。 |
| `/mixinConfig/ignoredKeys` | array\<string\> | 可选 | 已识别但对 v1 语义无影响的配置键，按字典序留痕 |
| `/mixinConfig/mixins` | array\<mixinClass\> | 必填 | 该配置下的 Mixin 类，按类名排序 |
| `/mixinConfig/origin` | origin | 必填 | 溯源，指向 `fabric.mod.json#/mixins/<i>` |

### dependency —— 依赖声明

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/dependency/modId` | string | 必填 | 被依赖的模组/模块标识 |
| `/dependency/kind` | enum(REQUIRED, RECOMMENDS, SUGGESTS, BREAKS, CONFLICTS) | 必填 | 依赖性质，由来源元数据的段名映射 |
| `/dependency/versionRange` | string?（可空） | 可选 | 版本范围原串；来源未给定时为 null |
| `/dependency/origin` | origin | 必填 | 溯源 |

### unmapped —— 无法转换的声明

| 字段路径 | 类型 | 必填/可选 | 说明 |
| --- | --- | --- | --- |
| `/unmapped/declaration` | string | 必填 | 被识别但未映射的声明名 |
| `/unmapped/pointer` | string | 必填 | 定位：`文件#指针` 或 `类#成员@注解` |
| `/unmapped/reason` | string | 必填 | 为什么无法映射（必须具体，不得是“不支持”这类空泛表述） |

## 3. 确定性规则（CLS-008）

1. **无时间戳、无绝对路径、无主机信息**。时间与路径让输出不可复现，也就无法审计。
2. **排序键固定**：entrypoints 按 `slot 序号 → className → methodName → origin`；mixins 按 `configId`，其内按
   `className`；injectionTargets 按 `targetClass → member → strategy`；dependencies 按 `modId → kind`；
   unmappedDeclarations 按 `declaration → pointer`。
3. **与遍历顺序无关**：转换器所有累积容器在汇总阶段统一排序，所以并行调度不会改变输出。

## 4. v1 能力边界（白名单）

转换器只认下列构造，其余一律记入 `unmappedDeclarations` 并导致拒绝加载：

- `fabric.mod.json` 的 `schemaVersion`（必须为 1）、`id`、`version`、`entrypoints`、`mixins`、
  `environment`、`depends/recommends/suggests/breaks/conflicts`。
- `mixins` 数组的两种写法都支持：字符串路径，以及 Fabric Loader 0.15+ 的对象形式
  `{"config": "<路径>", "environment": "*" | "client" | "server"}`。对象形式里的 `environment`
  只收窄该配置下各类的 `/mixinClass/side`，不改模组级 `/side`；同一路径多次声明时按并集合并。
  对象里其余键、以及无法判定的 `environment` 取值，都按未映射拒绝——这是加载器的能力缺口，不是模组缺陷。
- `environment` 是侧别声明：`"*"`（或缺省）→ `/side = BOTH`，`"client"` → `CLIENT`，`"server"` → `SERVER`；
  其余取值不是 Fabric 定义的侧别，仍按未映射拒绝。NeoForge 一侧的等价证据是 `@Mod` 注解的 `dist`
  （`CLIENT` / `DEDICATED_SERVER` → 单侧，`BOTH` 或不声明 → `BOTH`），`mods.toml` 没有侧别字段。
  侧别只是声明：兼容性是预检按宿主侧别判的，见 `docs/preflight-resolution.md`。
- 纯展示键 `name/description/authors/contributors/contact/license/icon`：映射为“无”，因为它们不携带行为语义。
- 入口点键 `main → INIT(onInitialize/()V)`、`client → CLIENT_INIT(onInitializeClient/()V)`、
  `server → SERVER_INIT(onInitializeServer/()V)`、`preLaunch → PRE_LAUNCH(onPreLaunch/()V)`。
- 入口点取值只能是字符串或字符串数组；带 adapter/对象形式的声明一律未映射。
- Mixin 配置键 `package`、`mixins`、`client`、`server`、`required`、`injectors`（只承载 `defaultRequire`）；
  `client` / `server` 两个类清单的单侧可见性落到 `/mixinClass/side`，不再当作无影响的清单合并；
  `compatibilityLevel`、`minVersion`、`refmap` 已识别但对语义无影响，记入 `ignoredKeys` 而不是拒绝；
  `plugin` 及其余键仍按未映射拒绝。
- Mixin 注解 `@Overwrite`、`@Inject`、`@Redirect`、`@ModifyArg`、`@ModifyVariable`、`@Accessor`、`@Invoker`。

明确不在 v1 范围内（因此不会假装支持）：

- `accessWidener`、`jars`、`languageAdapters`、`custom`、`metadata` 等元数据段；
- 依赖版本范围的语义判断与替代（v1 只做无损搬运）；
- `@Inject` 选择器缺少方法描述符时的目标推导（**拒绝而不是猜**）。

## 5. 拒绝规则

| 情形 | 归因 | 失败码 |
| --- | --- | --- |
| 制品缺少 `fabric.mod.json` 或不是合法 JSON | MOD_DEFECT | `NOT_A_FABRIC_MOD_ARTIFACT` / `MOD_METADATA_UNREADABLE` |
| `schemaVersion`/`id`/`version` 缺失或类型错误 | MOD_DEFECT | `MOD_METADATA_MISSING_FIELD` |
| 入口点类、Mixin 类、Mixin 配置在制品内不存在 | MOD_DEFECT | `ENTRYPOINT_CLASS_ABSENT` / `MIXIN_CLASS_ABSENT` / `MIXIN_CONFIG_ABSENT` |
| 存在任何 `unmappedDeclarations` | LOADER_DEFECT | `UNMAPPED_DECLARATIONS` |
| 注入目标无法在宿主插槽注册表中解析 | LOADER_DEFECT | 细粒度码（预检阶段，全部属 CLS-005 能力缺口）：`MIXIN_TARGET_MEMBER_MALFORMED` / `MIXIN_TARGET_SCOPE_UNSUPPORTED` / `MIXIN_TARGET_CLASS_UNRESOLVED` / `MIXIN_TARGET_SIGNATURE_MISMATCH` / `MIXIN_TARGET_MEMBER_UNRESOLVED` / `MIXIN_TARGET_INHERITED_UNSUPPORTED` |

## 6. 契约测试映射

| 规范条款 | 执行器 |
| --- | --- |
| 必填字段齐全、类型正确 | `ConverterContractTest#convertsMinimalFabricModToSchemaCompliantIr` + schema |
| 每个派生元素带溯源（CLS-007） | `ConverterContractTest#everyDerivedElementCarriesProvenance` |
| 输出确定性（CLS-008） | `ConverterContractTest#outputIsByteIdenticalAcrossRuns` |
| 不可完整转换即拒绝（CLS-006） | `ConverterContractTest#refusesWhenAnyDeclarationIsUnmapped` |
| 不猜测注入点 | `ConverterContractTest#refusesAmbiguousInjectionSelectorInsteadOfGuessing` |
| 字段表与 schema 不漂移 | `IrSpecDocTest#fieldTableMatchesSchemaBothWays` |
