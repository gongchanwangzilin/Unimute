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
| `~/.capy/work/host-jar/minecraft-1.20.1-mojmap.jar` | mojmap（NeoForge 制品 + 本仓库预检用） | 7436 | `7405e05cff41796b791ef8cc9c7313efb789a2ff94991ceebfd2ee29ee72e626` |
| `~/.capy/work/host-jar/minecraft-1.20.1-intermediary.jar` | intermediary（Fabric 制品） | 7436 | `4fb0fcfc47d545e7cea4204b42366ac7318c792709d24b5bc71ca4f8c15e60f3` |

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
- 字节码里声明的方法 `name + descriptor`（同样逐字改名与改描述符）。

代码段、注解、字段、调试信息一律不写进去，因为 `HostClassIndex` 只按
`SKIP_CODE|SKIP_DEBUG|SKIP_FRAMES` 读这三类事实，实测同一份客户端 jar 的 7436 个类全部进索引。
产物因此**不是可运行宿主 jar**，jar 内的 `META-INF/unimute-host-index.properties` 写明了源 jar 的文件名、
源 jar 的 SHA-256、命名空间与类/方法对照规模。

改名规则只有一条：**逐字查表，查不到就保留原名**。没有近似匹配、没有大小写猜测，也没有「类存在 ⇒ 成员存在」
这类推导。客户端 jar 里 13 个 intermediary 不给对照的类（`com/mojang/blaze3d/systems/RenderSystem`、
`net.minecraft.client.main.Main` 等）因此保留原名，它们的成员名在各命名空间里各按自己的映射走。

## 四、预检怎么接上

没有改任何调用方：`LoaderPipeline.loadAgainstHostJar(mods, hostJar)` 本来就是「宿主 jar 进、判决出」的入口，
现在把 `hostJar` 换成上面的索引 jar 即可。预检下游的三个消费者
（`JarInjectionTargetRegistry`、`SelectorResolver`、`TargetMethodInventory`）都吃同一个 `HostClassIndex`，
所以索引换成真实字节码后，类缺失判定、成员判定、选择器解析三处同时变成真实判断。

一份索引只对应一个命名空间：NeoForge 制品用 `-mojmap.jar`，Fabric 制品用 `-intermediary.jar`。
两个命名空间不能合并进一个 jar——详见边界第 2 条。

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
4. **继承只沿直接父类一层**：`JarInjectionTargetRegistry` 的既有口径。索引里有完整父类链（逐类 `superName`），
   但注册表只看一层，命不中时给 `MIXIN_TARGET_INHERITED_UNSUPPORTED`（balm 改后 9 条）。要放宽得改注册表，
   不在本轮范围。
5. **索引只来自客户端 jar**：modloader 与别的模组提供的类（`net.neoforged.*`、模组互相依赖的类）永远不在索引里。
   这类目标报 `MIXIN_TARGET_CLASS_UNRESOLVED` 是真实缺失，属于「模组依赖别的模组」的正常情形，
   不是索引缺项。
6. **不索引的条目**：`META-INF/` 下的一切与 `module-info.class`。客户端 jar 里没有 multi-release 变体；
   将来若要支持，必须先把「变体选择」写成显式规则，而不是在索引里猜。
7. **仓库内的接线范围**：本轮只新增了 `preflight/host` 下的索引构建与 `docs/host-index.md`，
   没有改 `LoaderPipeline`、转换器、契约与 `build.gradle`。索引 jar 由测试显式传给
   `loadAgainstHostJar`；`LoaderMain` 的宿主参数本来就可以直接指到这两份 jar。
