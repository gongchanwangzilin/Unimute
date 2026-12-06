# 宿主索引：真实 Minecraft 1.20.1 客户端字节码

预检一直在对着**测试桩**解析注入目标：`RealArtifactTest` 自己合成一个只含
`net/minecraft/client/MinecraftClient` 的 jar 当宿主，于是任何真实模组的 `@Mixin` 目标类都不在宿主里，
一律落到 `MIXIN_TARGET_CLASS_UNRESOLVED`。这份文档记录把宿主换成**真实客户端字节码索引**之后的事实：
来源与校验和、产物怎么来、预检怎么接上、四件真实制品的改前/改后判决，以及仍然成立的边界。

## 一、来源与校验和

| 输入 | 位置 / 下载来源 | 规模 | SHA-256 |
| --- | --- | --- | --- |
| Minecraft 1.20.1 客户端 jar（只读） | 本机 `D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar`；与 Mojang 官方 `client.jar` 逐字节相同（SHA-1 `0c3ec587af28e5a785c0b4a7b8a30f9a8f78f838`，见 `https://piston-meta.mojang.com/v1/packages/b5489b3b37d583dd6d6e6c4b8db4e02784b01efb/1.20.1.json` 的 `downloads.client`） | 23.4 MB / 7436 个 class | `56b71336d2b4fdffd197f56595b0da93e32a946f78f382a299b8f4b92758bb0f` |
| Mojang 官方映射 1.20.1 | `https://piston-data.mojang.com/v1/objects/6c48521eed01fe2e8ecdadbd5ae348415f3c47da/client.txt` | 8.0 MB / 7436 个类 / 63477 个方法 | `67bfc33ef0c7103f002d6ac134f8eddd3d67e2ce45d266e83816d1a2e2c9b01d` |
| Fabric intermediary 1.20.1（Tiny v2） | `https://maven.fabricmc.net/net/fabricmc/intermediary/1.20.1/intermediary-1.20.1-v2.jar` | 509 KB / 7423 个类 / 35743 个方法 | `26b60a7dac40e19609cdf095f7124a79ea426d8a84344bc8883c7210f0294799` |

本机存放位置：映射在 `~/.capy/work/host-jar/maps/`，索引产物在 `~/.capy/work/host-jar/`。
**都不进仓库**（体量与许可），仓库里只有这份说明。

## 二、产物

| 产物 | 命名空间 | 类数 | SHA-256 |
| --- | --- | --- | --- |
| `~/.capy/work/host-jar/minecraft-1.20.1-mojmap.jar` | mojmap（NeoForge 制品 + 本仓库预检用） | 7436 | `ef5c1369d47e1984c0b1df5894f2e30f37e38e948ae091ddbe43d2304f30bfe7` |
| `~/.capy/work/host-jar/minecraft-1.20.1-intermediary.jar` | intermediary（Fabric 制品） | 7436 | `eef61d48ef2adead6811f73e9be3cfeef708a5bc88bd7a4a4ee634d3ee35f029` |

早先的 `~/.capy/work/l3/minecraft-1.20.1-{mojmap,intermediary}.jar`（`b94284da…` / `f1ffd856…`）是同一份输入的旧一代产物，
已不再使用：现行产物在 `~/.capy/work/host-jar/`，并且**属性与访问位为增量、查表语义未变**——`656d03a70` 起额外保留
`InnerClasses`/`NestHost`/`NestMembers`/`EnclosingMethod` 四项结构属性（旧产物里是 0），
`2c44a62b4` 起类级访问位按源字节码保留（此前一律写成 `ACC_PUBLIC`，800 个映射类里 292 类与真 jar 不一致，
现在 0 条）。这两项都只在这份 jar 被当**编译期 classpath** 时有意义，运行期查询不看它们；
引用本文件里的 sha 时必须是上表这两个。详见 `handoffs/l3-index-shapes.md` 形态 8。

索引里每类保留的事实是四样，不是三样：**类名、直接父类、直接接口、声明的方法与字段的
`name+descriptor`**。字段与接口是第十九轮加的，理由分别是渲染组的 `field_3649` / `field_40539`
这类字段级目标，以及 `Level#method_8314` 这种「成员声明在接口上」的常规形态——只走父类链会把它们
误判成「成员确实不存在」。

复现（两条命令，`JAVA_HOME` 用本机自带运行时即可）：

```bash
CP="build/classes/java/main:$(ls $HOME/.gradle/caches/modules-2/files-2.1/org.ow2.asm/asm/9.11.1/*/asm-9.11.1.jar)"
CLIENT="D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar"
MAPS="$HOME/.capy/work/host-jar/maps"
OUT="$HOME/.capy/work/host-jar"

java -cp "$CP" dev.unimute.preflight.host.HostIndexJarMain \
  "$CLIENT" mojmap "$MAPS/client-mappings-1.20.1.txt" "$OUT/minecraft-1.20.1-mojmap.jar"
java -cp "$CP" dev.unimute.preflight.host.HostIndexJarMain \
  "$CLIENT" intermediary "$MAPS/intermediary-1.20.1-v2.jar" "$OUT/minecraft-1.20.1-intermediary.jar"
```

产物确定性：同一份输入两次投影逐字节相同（有测试断言 sha256 相等），
所以上面的哈希可以当「验过哪一份索引」的标识用。

## 三、索引里有什么、没有什么

`HostIndexJarBuilder` 把客户端 jar **投影**成索引 jar：每个类只保留

- 类名（按选定命名空间改名），
- 直接父类（字节码 `superName`，逐字改名，不做推断），
- 直接接口（`interfaces`，同样逐字改名），
- 字节码里声明的方法与字段的 `name + descriptor`（同样逐字改名与改描述符）。

代码段、注解、调试信息一律不写进去，因为 `HostClassIndex` 只按
`SKIP_CODE|SKIP_DEBUG|SKIP_FRAMES` 读这四类事实，实测同一份客户端 jar 的 7436 个类全部进索引。
产物因此**不是可运行宿主 jar**，jar 内的 `META-INF/unimute-host-index.properties` 写明了源 jar 的文件名、
源 jar 的 SHA-256、命名空间与类/方法对照规模。

改名规则只有一条：**逐字查表，查不到就保留原名**。没有近似匹配、没有大小写猜测，也没有「类存在 ⇒ 成员存在」
这类推导。客户端 jar 里 13 个 intermediary 不给对照的类（`com/mojang/blaze3d/systems/RenderSystem`、
`net.minecraft.client.main.Main` 等）因此保留原名，它们的成员名在各命名空间里各按自己的映射走。

## 四、预检怎么接上（含命名空间投影）

`LoaderPipeline.loadAgainstHostJar(mods, hostJar)` 本来就是「宿主 jar 进、判决出」的入口，把 `hostJar`
换成上面的索引 jar 即可。预检下游的三个消费者（`JarInjectionTargetRegistry`、`SelectorResolver`、
`TargetMethodInventory`）都吃同一个 `HostClassIndex`，所以索引换成真实字节码后，类缺失判定、成员判定、
选择器解析三处同时变成真实判断。

**投影接在生产入口上**：`JarInjectionTargetRegistry.fromHostJarWithProjection(hostJar, mojmap, intermediary)`
把 `HostMemberProjection` 装进注册表，`resolve` 在走原有判据之前先尝试「把目标翻译成宿主索引的坐标」。
不带投影时行为与投影出现之前逐字相同；投影也**不会**把「确实不存在」变成「通过」——
`JarInjectionTargetProjectionTest` 两半都钉住了（同一份索引，不带投影拒绝、带投影通过）。

一份索引只对应一个命名空间：NeoForge 制品用 `-mojmap.jar`，Fabric 制品用 `-intermediary.jar`。
两个命名空间不能合并进一个 jar——详见边界第 2 条。

### 成员级双向投影（`HostMemberProjection`）

两套映射文档都来自同一套混淆坐标，按 `混淆owner|混淆名|混淆描述符` 联结后得到两条反向的表：
`mojmap → intermediary` 与 `intermediary → mojmap`，各 68 666 条；一侧有另一侧没有的 27 946 条
**不编造**，直接跳过并计数。

解析失败给五类码，因为修法各不相同：`MEMBER_MALFORMED`、`CLASS_MAPPED_BUT_NOT_INDEXED`（索引缺口）、
`CLASS_NOT_MAPPED_AND_NOT_INDEXED`（非宿主提供的类）、`MEMBER_NOT_MAPPED`、`MEMBER_NOT_IN_CLASS`
（版本差或目标写错），外加 `MEMBER_NAME_AMBIGUOUS`（只有名字且宿主里有多个同名成员）。

**只有名字的引用**（`Lnet/minecraft/class_761;method_22714`、`field_4098`、`<init>`）不是畸形：
描述符按宿主父类型链上的**唯一**候选补出来，并标 `REFERENCE_SHAPE_INCOMPLETE`——要补的是加载器自己的写法。
多候选时拒绝并列全候选，绝不按名字猜参数形态。

### 解析率（渲染组 156 条，`HostIndexCoverageMain` 一条命令重算）

| 栏 | 条数 | 含义 |
| --- | --- | --- |
| `RESOLVED_BY_HOST` | **135** | 宿主索引（客户端 jar + libraries）里就有 |
| `PROVIDED_BY_ARTIFACT` | 16 | 不在宿主索引，但确实在参评制品自己的 jar 里（逐条按条目名核对） |
| `PROVIDED_BY_PLATFORM` | 3 | `java.*` 运行时镜像提供 |
| `UNATTRIBUTED` | 2 | 谁也不认领（iris 依赖的 indium、Fabric API 的 indigo），是真缺口 |

分子与分母同源：分母是清单行数，分子是逐行判定。宿主能提供的 135 条里，成员级 **135/135** 全部解析。

复现（`JAVA_HOME` 用本机自带运行时，libraries 取`1.20.1.json` 的 `libraries[].downloads.artifact`）：

```bash
java -cp "build/classes/java/main:<asm>:<jackson>" dev.unimute.preflight.host.HostIndexCoverageMain \
  --targets ~/.capy/drive/captain-ynsw0w/handoffs/r13-render-targets/render_targets.csv \
  --client-index ~/.capy/work/l3/minecraft-1.20.1-mojmap.jar \
  --version-json ~/.capy/work/host-jar/maps/1.20.1.json \
  --meta-libraries D:/Minecraft/meta/libraries \
  --mojmap ~/.capy/work/host-jar/maps/client-mappings-1.20.1.txt \
  --intermediary ~/.capy/work/host-jar/maps/intermediary-1.20.1-v2.jar \
  --artifact-sodium <sodium jar> --artifact-iris <iris jar> \
  --report ~/.capy/work/l3/coverage.tsv
```

## 五、四件真实制品的改前/改后

语料：`~/.capy/work/round4/mods/` 下的真实下载件（Modrinth 官方 CDN，游戏版本 1.21.1，清单见
`docs/real-mod-corpus.md`）。「改前」= 宿主 jar 用 `RealArtifactTest` 的测试桩（只有一个合成类）；
「改后」= 宿主 jar 换成第一节那份 1.20.1 索引。判定口径：`LoaderPipeline.loadAgainstHostJar` 的
`REFUSED` 顶层码 + 内层 `MIXIN_TARGET_*` 解析码计数。

| 制品 | 改前（宿主 = 测试桩） | 改后（宿主 = 真实 1.20.1 索引） | 类缺失 |
| --- | --- | --- | --- |
| `Jade-1.21.1-NeoForge-15.10.6.jar` | `MIXIN_REQUIRED_TARGET_UNRESOLVED`×8；内层 `MIXIN_TARGET_CLASS_UNRESOLVED`×4、`MEMBER_MALFORMED`×4 | `MIXIN_REQUIRED_TARGET_UNRESOLVED`×8；内层 `CLASS_UNRESOLVED`×1（仅 `net.neoforged...`）、`INHERITED_UNSUPPORTED`×2、`MEMBER_UNRESOLVED`×1、`MEMBER_MALFORMED`×4 | 4 → 1，且剩下的不是 vanilla 类 |
| `balm-neoforge-1.21.1-21.0.67.jar` | `MIXIN_REQUIRED_TARGET_UNRESOLVED`×31；内层 `CLASS_UNRESOLVED`×28、`MEMBER_MALFORMED`×3 | `MIXIN_REQUIRED_TARGET_UNRESOLVED`×26；内层 `INHERITED_UNSUPPORTED`×9、`MEMBER_UNRESOLVED`×12、`SIGNATURE_MISMATCH`×2、`MEMBER_MALFORMED`×3 | 28 → 0 |
| `ferritecore-7.0.3-fabric.jar` | `UNMAPPED_DECLARATIONS`×1（转换阶段就拒，未到预检） | 同左，逐字不变 | 0 → 0 |
| `curios-neoforge-9.6.1+1.21.1.jar` | `UNMAPPED_DECLARATIONS`×1（转换阶段就拒，未到预检） | 同左，逐字不变 | 0 → 0 |

Jade 与 balm 的 vanilla 类缺失全部归零：Jade 改前缺 `AbstractFurnaceBlockEntity`、`Entity`、
`Font`、`SessionSearchTrees` 等真实类，改后只剩 `net.neoforged.neoforge.common.loot.CanItemPerformAbility`
——那是 NeoForge 提供的类，不在客户端 jar 里，属于真实缺失（它由 modloader 制品提供，不该从 vanilla 索引里找）。
balm 改前缺 28 个真实类（`ChunkMap`、`AbstractContainerScreen`、`ModelBakery`、`KeyMapping` 等），改后一个不缺。

ferritecore 与 curios 的拒绝发生在**转换阶段**，与宿主索引无关：ferritecore 的 mixin 配置里出现 v1 未映射的
`plugin` 键（`mixinConfig.plugin`），curios 的 `neoforge.mods.toml` 里有 `[modproperties.curios]` 表。
这两处属于转换器能力缺口，本轮没有动 `dev.unimute.convert`。Fabric 侧索引的正确性另有直接断言：
`net.minecraft.class_245` / `class_265` / `class_777`（ferritecore accessor 的目标）在 intermediary 索引里
带真实父类与方法表。

用例（`./gradlew test --tests 'dev.unimute.preflight.host.*'`，3 + 7 个用例全绿）：

- `RealHostIndexTest.realClientJarIsIndexedInBothNamespaces`
- `RealHostIndexTest.unmappedClassesAreWhyOneIndexServesOneNamespace`
- `RealHostIndexTest.realHostIndexClearsClassUnresolvedForRealArtifacts`
- `HostIndexJarBuilderTest.*`（固定样本：两种映射文档解析、投影、确定性与坏文档拒绝，无需客户端 jar）

## 六、边界

1. **版本口径**：宿主是 1.20.1，语料是 1.21.1 制品。类名两版大体一致，但 1.21.1 新增的成员在 1.20.1 不存在，
   例如 Jade 的 `AbstractFurnaceBlockEntityAccess#getCookingProgress()I`：改后它被真实判为
   `MIXIN_TARGET_MEMBER_UNRESOLVED`（类存在、成员不存在），而不是类缺失。这是版本差，不是索引缺陷；
   要让这类目标真正解析，需要对应版本的客户端 jar 与映射，索引代码本身不用改。
2. **一份索引一个命名空间**：客户端 jar 里 13 个类 intermediary 不给对照，它们的类名在两个命名空间里相同，
   而方法名与描述符不同（`RenderSystem` 一边 23 条方法带 mojmap 类型、另一边 23 条带 `class_XXXX` 类型）。
   把两套硬合成一个 jar，只能靠「谁先写谁算」或求方法集并集：前者静默偏袒一边，后者凭空多出一批谁也不声明的
   方法。所以 `HostIndexJarBuilder` 一次只投影一个命名空间，宿主进程本来也只活在一个命名空间里。
3. **只覆盖方法**：v1 的注入目标只有方法级（`@Inject` / `@Invoker` / `@Accessor` 方法语义）。`@Accessor` 指向字段时，
   注册表只能回答「这个方法不存在」，落在 `MIXIN_TARGET_MEMBER_UNRESOLVED`——balm 改后 12 条就是这类。
   索引里确实没有字段表，这是已声明的能力边界，不是索引漏读。
4. **继承链含接口且传递**：`JarInjectionTargetRegistry` 走「类 → 全部直接接口 → 父类的全部接口 ……
   → `java.lang.Object`」，命中时把真实声明者带出去。只走直接父类会把接口 `default` 方法判成
   「成员确实不存在」——那是假缺口。**措辞边界**：链上有类型不在索引里时给
   `MIXIN_TARGET_INHERITED_UNSUPPORTED` 并列出未索引类型；只有整条链都探过仍不存在才用
   `MIXIN_TARGET_MEMBER_UNRESOLVED` 的「确实不存在」，detail 里带探过的类型数与前若干个类型名。
5. **宿主索引只来自客户端 jar + libraries**：modloader 提供的类（`net.neoforged.*`）不在索引里，报
   `MIXIN_TARGET_CLASS_UNRESOLVED` 是真实情形。**别的模组提供的类**属于另一回事——那不是宿主该回答的问题，
   而是「本次加载集里有没有这个制品」，见下一节：把它们并进索引时必须标成 `SourceKind.ARTIFACT`，不许冒充宿主。
6. **不索引的条目**：`META-INF/` 下的一切与 `module-info.class`。客户端 jar 里没有 multi-release 变体；
   将来若要支持，必须先把「变体选择」写成显式规则，而不是在索引里猜。
7. **仓库内的接线范围**：本轮只新增了 `preflight/host` 下的索引构建与 `docs/host-index.md`，
   没有改 `LoaderPipeline`、转换器、契约与 `build.gradle`。索引 jar 由测试显式传给
   `loadAgainstHostJar`；`LoaderMain` 的宿主参数本来就可以直接指到这两份 jar。

## 七、参评集里其它制品的类（跨模组注入）

iris 注 sodium、indium 注 sodium 是渲染组最常见的跨模组注入，这些目标类**永远不在宿主 jar 里**：
靠宿主索引解不到，也不该算宿主缺陷。所以索引支持第二类源：

| 源 | 构造 | 归类 |
| --- | --- | --- |
| 宿主 | `IndexSource.host(jar)` | `SourceKind.HOST` |
| 参评集里的制品 | `IndexSource.artifact(modId, jar)` | `SourceKind.ARTIFACT` |

四条规矩，都在 `HostClassIndex.ofSources` 里：

1. **标签由调用方给**，不从文件名猜。「`sodium-fabric-0.5.13.jar` 属于模组 `sodium`」是调用方的知识。
2. **宿主优先**。同一个类在宿主与制品里都有且事实一致时，归类记 `HOST`——「宿主提供了它」是更强的事实。
3. **同名冲突显式拒绝**。字节码事实不一致就抛 `ConflictingClassException` 并写出两个来源；绝不「先到者胜」。
4. **内嵌 jar 递归进去**。Fabric 的 bundle（例如 `fabric-api`）把子模块放在 `META-INF/jars/*.jar`，
   类不在外层条目上。最多递归 `4` 层，超过就抛，不猜「大概在第一层」。

报表侧对应五栏归因（`HostIndexCoverageMain`）：`RESOLVED_BY_HOST`、`RESOLVED_BY_OWN_ARTIFACT`、
`RESOLVED_BY_OTHER_ARTIFACT`、`PROVIDED_BY_PLATFORM`、`UNATTRIBUTED`。把「制品」拆成自己与别人两栏，
是因为「别人的制品没进参评集」和「目标是模组自己的类」是两件完全不同的事。

渲染组 156 条实测（sodium + iris + indium + fabric-api 四件当参评集）：

```
targets=156
class.level.resolved=135/156
member.level.resolved=152/156
attribution.RESOLVED_BY_HOST=135
attribution.RESOLVED_BY_OWN_ARTIFACT=0
attribution.RESOLVED_BY_OTHER_ARTIFACT=18
attribution.PROVIDED_BY_PLATFORM=3
attribution.UNATTRIBUTED=0
```

剩下 4 条：3 条是 JDK 类（`CompletableFuture`、`Iterable`、`Map`），报表判成 `TARGET_ON_PLATFORM_TYPE`——
模组想改的是调用点而不是 JDK 类本身，**不是加载器的解析失败**，L4 记 `TARGET_NOT_INJECTABLE_PLATFORM` 即可。
1 条 `MultiBufferSource$BufferSource#getBuffer` 是两侧映射的联结表缺口（`MEMBER_NOT_MAPPED`），
该成员在真 jar 里确实存在，不是索引缺口。

## 八、联结表缺口有多大（先量再修）

`projection.unjoined` 是两侧映射对不上的成员数（1.20.1 上是 27946）。这个数字本身不是决策依据：
没人引用的缺口修它纯属浪费。所以有 `HostUnjoinedExposureMain` 专门量曝光量：

```bash
java -cp "<classes;asm;jackson>" dev.unimute.preflight.host.HostUnjoinedExposureMain \
  --skeleton-jar <mojmap 索引 jar> --mojmap <client.txt> --intermediary <tiny jar> \
  --corpus-dir <语料目录>（可重复） --report <tsv>
```

口径与两个必须一起看的坑：

1. **按命名空间分栏**。Fabric 制品引用 intermediary 名（`method_1234`），Forge / NeoForge 制品引用
   **SRG 名**（`m_126645_`）。本联结表只覆盖 mojmap ↔ intermediary，SRG 引用不在适用范围里——
   把两者混起来算缺口，数字会虚高几千条（实测 SRG 引用 14362 条），据此改联结键就是照假缺口动刀。
2. **版本要对齐**。intermediary 名跨版本稳定，但 1.21.1 制品引用的成员在 1.20.1 映射里可能压根没有，
   那会落在 `MEMBER_NOT_MAPPED` 而其实是版本差。

实测（1.20.1 语料 37 件 / 36124 个 class / 14296 条 intermediary 引用）：

| 项 | 条数 |
| --- | --- |
| 引用被正常解析 `RESOLVED` | 8090 |
| 所属类不是可映射的 MC 类 `CLASS_NOT_MAPPED_AND_NOT_INDEXED` | 6201 |
| **落进 unjoined 的 `MEMBER_NOT_MAPPED`** | **0** |
| `MEMBER_MALFORMED` | 5 |

掺进 1.21.1 的 45 件之后 `MEMBER_NOT_MAPPED` 变成 126——那是版本差，不是联结缺陷。

**结论：27946 条在 1.20.1 语料上一条都没被引到，联结键不需要重做。** 只按实际撞上的那几条修
（目前已知一条：`MultiBufferSource$BufferSource#getBuffer`）。

已知测量盲区，写清楚免得下次误读：只统计 `method_*` / `field_*` 形态的引用。Mixin 注解里
直接写 mojmap 名（`getBuffer(...)`）的目标不进分母——正好那条失败的行就是这种形态。
