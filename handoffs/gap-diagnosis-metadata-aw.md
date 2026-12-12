# 缺口诊断：`METADATA_KEY_UNSUPPORTED` 与 `ACCESS_WIDENER_UNSUPPORTED`

只读诊断。数据源：CI run **48958299930** / head **`1ece6617c5`** 的 `judge-reports` 产物
（`summary-batch.tsv`、`codes-batch.tsv`、`logs/<artifact>.jar.stdout|stderr`）。
`dist.jar=0a361f1b…`、`host=56b71336…`、`mappings=d725f882…`、corpus 45 件、`pass.batch=3/45`。

---

## ① `METADATA_KEY_UNSUPPORTED` — 一个码里塞了四类东西

batch 跑共 **238** 行（每个「制品 × 键」一条）。按声明名拆开：

| 声明名 | 条数 | 是什么 | 现在的处理 | 性质 |
| --- | --- | --- | --- | --- |
| `custom` | **161** | `fabric.mod.json` 的顶层 `custom` 对象——上游规范里的**自由格式**区（Mod Menu 徽章、`fabric-api:module-lifecycle` 之类都放这儿） | 不在 `known` 白名单 → 走 `unsupportedMetadataKey` → 记我方债 | **误判**：规范允许加载器忽略它，这不是我们欠的东西 |
| `entrypoints.<未定义插槽>` | 33 | `entrypoints` 里加载器不认识的插槽名：`modmenu` 8、`rei_client` 6、`jei_mod_plugin` 5、`emi` 5、`fabric-datagen` 4、`fabric-gametest` 3、`cardinal-components-entity` 2、`speedrunigt`/`shulkerboxtooltip`/`mezz_config_gui_plugin`/`jade` 各 1 | 已经按「插槽由加载器定义：这个钩子不会被调用（加载器能力缺口），制品照常装载」继续加载，但**借用了这个码** | 真能力缺口，但应该有自己的码（插槽族），不该混进「元数据键」 |
| `mixinConfig.injectors.maxShiftBy` | 22 | mixin 配置里的 `injectors.maxShiftBy`（滑动上限），我们只支持 `shift` | 记我方债 | 真缺口（mixin 配置键未映射） |
| `mixinConfig.overwrites` | 8 | mixin 配置的 `overwrites` 段 | 记我方债 | 真缺口 |
| `mixinConfig.refmap-unreadable` | 9 | 声明了 refmap 但我们读不动 | 记我方债 | 真缺口（与 `REFMAP_DECLARED_BUT_ABSENT` 相邻，需分清「没有」与「读不动」） |
| `[mods."sodium:options"]` | 1 | Forge/NeoForge `mods.toml` 的表键 | 记我方债 | 真缺口（TOML 侧未映射） |

**缺的是哪一步**：不是「少写一个解析器」，是**归类错了**。`custom` 占 68%，把它从「我方债」挪走后
19 件里的大部分会立刻回到 `gaps=0`，而这不需要实现任何新能力——只需要在转换器里承认「规范说这个键可以忽略」。

**要动的类**（都在 `convert/**`）：

- `src/main/java/dev/unimute/convert/FabricConverter.java`
  - `:305` 附近 `known` 白名单的装配处（`Set.of("schemaVersion","id","version","entrypoints","mixins","environment")`）——
    `custom` 加进去，并且**不是**简单加白名单就完：加进去等于沉默，应走 OBSERVATION 那一栏；
  - `:561` `unsupportedMetadataKey(declaration, pointer, detail)` —— 现在它一进来就 `metadataKeys.add(...)`，
    归谁（缺口 / 观测）由 `GapLedger.kindOf` 决定，所以「按规范可忽略」这一类需要一条独立的登记路径；
  - `:566` `rejectUnknownTopLevelKeys(known)` —— 顶层键的判决点；
  - `:761` 附近 `entrypoints.<slot>` 的产出点（未知插槽）。
- `src/main/java/dev/unimute/convert/GapLedger.java`：`:123` `split(unmapped, metadataKeys)`、`:263` `metadataKeys.contains(declaration)` 这一支——
  这是「元数据键 → 缺口码」的唯一映射点，插槽族要在这里分出去。
- `src/main/java/dev/unimute/convert/forge/ForgeConverter.java`：TOML 表键（`[mods."sodium:options"]`）走它自己的 unknown-key 路径。

**必须用真实制品复验的键**（一句话就能重算）：

- `custom`：`fabric-api-0.92.12+1.20.1.jar`（`fabric.mod.json#/custom`）、`botania`、`mixinextras`、`sodium-fabric` 等——
  batch 里 `custom` 命中 161 次，涉及 19 件中的绝大多数。
- `entrypoints.jei_mod_plugin`：`jei-1.20.1-fabric-15.75.0.243.jar`。
- `[mods."sodium:options"]`：`oculus-mc1.20.1-1.8.0.jar`（TOML 表键原文即此）。

> 注：`codes-batch.tsv` 是按码聚合的（每码一行），所以 170 / 238 这种条数只能从 `logs/*.stdout` 的
> `DEBT 放弃：METADATA_KEY_UNSUPPORTED …` 行重算；我这里按 batch 跑数出 **238 行**（含 `custom` 161），
> 与验收批给的 170 不同，差别应在「batch 与 single 各一份」和「按件去重」的口径上——两者都能重算，报告时写清用的是哪一份。

---

## ③ `ACCESS_WIDENER_UNSUPPORTED` — 100% 是 `transitive-` 前缀，缺的是**解析**不是应用

single 跑里正好 **2 件 / 828 条**，与验收批一致：

| 制品 | 条数 | 修饰符构成 |
| --- | --- | --- |
| `fabric-api-0.92.12+1.20.1.jar` | 574 | `transitive-accessible` 559 + `transitive-extendable` 15 |
| `architectury-9.2.14-fabric.jar` | 254 | `transitive-accessible` 252 + `transitive-mutable` 2 |

原文（一条，原样）：

```
DEBT 放弃：ACCESS_WIDENER_UNSUPPORTED 模组=fabric-command-api-v2 声明=accessWidener
  位置=fabric-command-api-v2.accesswidener#transitive-accessible	field	net/minecraft/class_2170$class_5364	field_25422	Z
  原因=…该 access widener 行使用了本加载器未实现的修饰符，语义不明，按能力缺口记账而不是猜
```

**是哪一类形态**：全部是 Fabric AW **v2 的 `transitive-` 前缀**叠在本加载器已支持的三种修饰符上
（`accessible` / `extendable` / `mutable`）。不是内部类写法（`class_2170$class_5364` 这类我们一直在正常处理），
也不是 `extendable`/`mutable` 本身缺，——**只缺前缀**。

**我们支持到哪 / 缺解析还是应用**：缺的是**解析**（modifier 词表只认三个词），应用侧没被触发过：

- `src/main/java/dev/unimute/convert/AccessWidenerFile.java:172` `modifierOf(String)` 只有
  `accessible|extendable|mutable` 三个 case；
- 同一个文件 `:94` 取修饰符、`:96` 落进「v2 的 `transitive-*` 与未来扩展：不猜语义，原样交给调用方记缺口」这一支——
  **这就是 828 条的唯一产出点**；
- `src/main/java/dev/unimute/ir/UmIr.java:62` `enum AccessModifier { ACCESSIBLE, EXTENDABLE, MUTABLE }` ——IR 里没有「传递」这一维，
  所以就算解析放行，语义也无处落；要么加三个 `TRANSITIVE_*` 常量，要么在修饰符记录上加 `boolean transitive`；
- `src/main/java/dev/unimute/convert/FabricConverter.java:691` 附近 `convertAccessWidener()` 是应用侧；
  它消费的是 `umIr.AccessModifier`，改完解析就能走通；
- `src/main/java/dev/unimute/convert/GapLedger.java:177` / `:191` ——`accessWidener.namespace=` 与
  `accessWidener` 两条 census 分支，`transitive-*` 放行后不会再落到这里。

**语义上要拍一件事**（不是我能替 `主` 定的）：`transitive-*` 的含义是「这个放宽也传递给依赖本模组的模组」。
我们是按制品把 AW 应用到共享宿主类上，如果实现成「等同非传递」，单件装载的结论不变，
但**依赖它的模组会少拿到放宽**——那是把「我们没实现」记成了「模组没要求」。
建议口径：解析层把 `transitive` 记进 IR，应用层按「全局生效」实现（等价于总是传递），
并在报告里写清这是**宽于上游**的近似（对我们自己的装载模型是安全的，因为模组之间的放宽本来就共享同一份宿主类）。
