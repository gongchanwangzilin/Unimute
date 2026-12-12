# 垫片面闸门台账交接（L5 forge/client 线程 → UNIM-134）

**取数依据**：CI run `47655692250`，PR #384 head `deaa0dc37420bdf876bb5b94fe6532081def6afa`。
**那份合并树上的 main 是 `cf353d7bd`（`2026-12-06T13:13:04Z`，此后到 13:44 未前进）。**
合并树实测：`shim.surface missing=1557 extra=247 absent-class=2931 own-class=76`，
`table={absent-class=2943, deferred=540, fill=1257, keep=5, own-class=70}`。

我这一栏（`net/minecraftforge/client/**`）在这棵树上零红，棘轮四项（1557/1017/247/242）逐项相等。
下面两批不是我的路径，按你的要求不动表，只交清单。

## A. 26 条「表里没有这一行」——需要登记处置

| class | member | descriptor | disposition |
| --- | --- | --- | --- |
| net/minecraftforge/common/loot/LootTableIdCondition | LOOT_TABLE_ID | Lnet/minecraft/class_5342; | fill |
| net/minecraftforge/common/loot/LootTableIdCondition | builder | (Lnet/minecraft/class_2960;)Lnet/minecraftforge/common/loot/LootTableIdCondition$Builder; | fill |
| net/minecraftforge/common/loot/LootTableIdCondition | method_29325 | ()Lnet/minecraft/class_5342; | fill |
| net/minecraftforge/common/loot/LootTableIdCondition | test | (Lnet/minecraft/class_47;)Z | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | DEFAULTMANIFEST | Ljava/util/jar/Manifest; | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | \<init\> | (Lcpw/mods/jarhandling/SecureJar;Lnet/minecraftforge/forgespi/locating/IModProvider;Lnet/minecraftforge/forgespi/locating/ModFileFactory$ModFileInfoParser;)V | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | \<init\> | (Lcpw/mods/jarhandling/SecureJar;Lnet/minecraftforge/forgespi/locating/IModProvider;Lnet/minecraftforge/forgespi/locating/ModFileFactory$ModFileInfoParser;Ljava/lang/String;)V | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | compileContent | ()Lnet/minecraftforge/forgespi/language/ModFileScanData; | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | getAccessTransformer | ()Ljava/util/Optional; | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | getAccessTransformers | ()Ljava/util/List; | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | getCoreMods | ()Ljava/util/List; | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | getJarVersion | ()Lorg/apache/maven/artifact/versioning/ArtifactVersion; | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | identifyLanguage | ()V | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | identifyMods | ()Z | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | scanFile | (Ljava/util/function/Consumer;)V | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | setFileProperties | (Ljava/util/Map;)V | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | setFutureScanResult | (Ljava/util/concurrent/CompletableFuture;)V | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | setScanResult | (Lnet/minecraftforge/forgespi/language/ModFileScanData;Ljava/lang/Throwable;)V | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | toString | ()Ljava/lang/String; | fill |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | \<init\> | (Ljava/nio/file/Path;Ljava/util/List;)V | keep（EXTRA：这是我们自己的构造入口，上游没有这个重载） |
| net/minecraftforge/fml/loading/moddiscovery/ModClassScanner$Collector | — | — | own-class |
| net/minecraftforge/fml/loading/moddiscovery/ModClassScanner$Collector$1 | — | — | own-class |
| net/minecraftforge/fml/loading/moddiscovery/ModClassScanner$Collector$2 | — | — | own-class |
| net/minecraftforge/fml/loading/moddiscovery/ModClassScanner$Collector$3 | — | — | own-class |
| net/minecraftforge/fml/loading/moddiscovery/ModClassScanner$Collector$4 | — | — | own-class |
| net/minecraftforge/fml/loading/moddiscovery/ModClassScanner$Collector$5 | — | — | own-class |

## B. 30 条过期行——差异在当前树上已不存在，需要删行

行号是合并树 `handoffs/shim-surface-gaps.tsv` 的行号（那棵树上的表 = 我的这份 + main 侧两条类行）。

| class | member | descriptor | disposition |
| --- | --- | --- | --- |
| net/minecraftforge/fml/ModContainer | addConfig | (Lnet/minecraftforge/fml/config/ModConfig;)V | 删（第 1002 行，差异已不存在） |
| net/minecraftforge/fml/ModContainer | dispatchConfigEvent | (Lnet/minecraftforge/fml/config/IConfigEvent;)V | 删（第 1004 行） |
| net/minecraftforge/fml/ModList | forEachModContainer | (Ljava/util/function/BiConsumer;)V | 删（第 1017 行） |
| net/minecraftforge/fml/ModList | forEachModInOrder | (Ljava/util/function/Consumer;)V | 删（第 1019 行） |
| net/minecraftforge/fml/ModList | getAllScanData | ()Ljava/util/List; | 删（第 1020 行） |
| net/minecraftforge/fml/ModList | getModFiles | ()Ljava/util/List; | 删（第 1022 行） |
| net/minecraftforge/fml/ModList | size | ()I | 删（第 1025 行） |
| net/minecraftforge/fml/ModLoadingStage | getDeferredWorkQueue | ()Lnet/minecraftforge/fml/DeferredWorkQueue; | 删（第 1038 行） |
| net/minecraftforge/fml/loading/LoadingModList | getErrors | ()Ljava/util/List; | 删（第 1067 行） |
| net/minecraftforge/fml/loading/moddiscovery/ModFileInfo | getFile | ()Lnet/minecraftforge/fml/loading/moddiscovery/ModFile; | 删（第 1076 行） |
| net/minecraftforge/fml/loading/moddiscovery/ModFileInfo | \<init\> | (Ljava/util/List;)V | 删（第 1086 行） |
| net/minecraftforge/forgespi/language/IModFileInfo | getFile | ()Lnet/minecraftforge/forgespi/locating/IModFile; | 删（第 1089 行） |
| net/minecraftforge/common/ForgeHooks | onCropsGrowPost | (Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;)V | 删（第 665 行） |
| net/minecraftforge/common/ForgeHooks | onCropsGrowPre | (Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_2680;Z)Z | 删（第 666 行） |
| net/minecraftforge/common/ForgeHooks | onInteractEntity | (Lnet/minecraft/class_1657;Lnet/minecraft/class_1297;Lnet/minecraft/class_1268;)Lnet/minecraft/class_1269; | 删（第 674 行） |
| net/minecraftforge/common/ForgeHooks | onLeftClickBlock | (Lnet/minecraft/class_1657;Lnet/minecraft/class_2338;Lnet/minecraft/class_2350;)Lnet/minecraftforge/event/entity/player/PlayerInteractEvent$LeftClickBlock; | 删（第 679 行） |
| net/minecraftforge/common/ForgeHooks | onLeftClickBlock | (Lnet/minecraft/class_1657;Lnet/minecraft/class_2338;Lnet/minecraft/class_2350;Lnet/minecraft/class_2846$class_2847;)Lnet/minecraftforge/event/entity/player/PlayerInteractEvent$LeftClickBlock; | 删（第 680 行） |
| net/minecraftforge/common/ForgeHooks | onRightClickBlock | (Lnet/minecraft/class_1657;Lnet/minecraft/class_1268;Lnet/minecraft/class_2338;Lnet/minecraft/class_3965;)Lnet/minecraftforge/event/entity/player/PlayerInteractEvent$RightClickBlock; | 删（第 691 行） |
| net/minecraftforge/common/brewing/BrewingRecipe | — | — | 删（第 3501 行，类级行） |
| net/minecraftforge/common/brewing/BrewingRecipeRegistry | — | — | 删（第 3502 行） |
| net/minecraftforge/common/brewing/IBrewingRecipe | — | — | 删（第 3503 行） |
| net/minecraftforge/common/brewing/VanillaBrewingRecipe | — | — | 删（第 3504 行） |
| net/minecraftforge/common/data/SoundDefinition | — | — | 删（第 3564 行） |
| net/minecraftforge/common/data/SoundDefinition$Sound | — | — | 删（第 3565 行） |
| net/minecraftforge/common/data/SoundDefinition$SoundType | — | — | 删（第 3566 行） |
| net/minecraftforge/common/loot/LootTableIdCondition | — | — | 删（第 3584 行） |
| net/minecraftforge/fml/loading/EarlyLoadingException | — | — | 删（第 3858 行） |
| net/minecraftforge/fml/loading/EarlyLoadingException$ExceptionData | — | — | 删（第 3859 行） |
| net/minecraftforge/fml/loading/moddiscovery/ModFile | — | — | 删（第 3919 行） |
| net/minecraftforge/forgespi/language/ModFileScanData$ClassData | — | — | 删（第 3995 行） |

## C. 我不动表的理由（供你判断要不要并）

`handoffs/shim-surface-*.tsv` 与 `*-baseline.txt` 是生成物，你说过只有 UNIM-134 写。这两批行散布在
`fml/**`、`common/{brewing,data,loot,ForgeHooks}`、`forgespi/**`，是那几栏今天新加的代码与改名带来的，
我这边没有它们的 disposition 依据（`fill` 还是 `keep`、类级行是 `absent-class` 还是 `own-class` 要按它们的实际取舍判），
写错一条就是把别人的账记成我的。

## D. 一条方法学提醒

这次实测到的坑：**分支落后 main 时不要自己重算全局基线**。我先按「本分支改动」推算出 1556/1016，
实测是 1557/1017——差的 1 条来自 main 二十个提交同时改了 `fml/common` 的计数（`ModFile` 新增 15 条 MISSING、
`LootTableIdCondition` 4 条），两边叠在一起，只能以合并树上的 CI 实测为准。
另有：**PR 与 main 冲突时 GitHub 不产 run**（算不出 merge ref），三次「等 CI 等不到」都是它。

## C. 16 条我这栏自己的行（#385 的新格式下表里没有，需要登记 owner=l5）

取数依据换成了合并树 CI run `47664208629`，head `58c05081ca1e8c91ccbf3fca127fcbea7fad3384`，
合并树上的 main 是 `1cd1a0b68`（#385 之后）。这一版闸门口径已变：

```
垫片面没对齐：shim.surface missing=16 referenced=0 extra=0 gaps=16 unassigned=16
table={absent-class=2928, declared-gap=26, deferred=524, fill=1130, intentional=147, intentional-dual=1, keep=1, own-class=76}
```

16 条红**全部是本分支新增的成员**（`net/minecraftforge/client/model/generators/**` 里 1 条、
`ItemModelBuilder$OverrideBuilder` 3 条、`VariantBlockStateBuilder$PartialBlockstate` 12 条）。
它们 refs=0，我按「refs=0 只登记不实现」的口径处理，处置填 `fill`，owner 归 `l5`（本栏）。

| class | member | descriptor | disposition |
| --- | --- | --- | --- |
| net/minecraftforge/client/model/generators/BlockStateProvider$1 | method_10319 | (Lnet/minecraft/class_7403;)Ljava/util/concurrent/CompletableFuture; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/ItemModelBuilder$OverrideBuilder | end | ()Lnet/minecraftforge/client/model/generators/ItemModelBuilder; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/ItemModelBuilder$OverrideBuilder | model | (Lnet/minecraftforge/client/model/generators/ModelFile;)Lnet/minecraftforge/client/model/generators/ItemModelBuilder$OverrideBuilder; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/ItemModelBuilder$OverrideBuilder | predicate | (Lnet/minecraft/class_2960;F)Lnet/minecraftforge/client/model/generators/ItemModelBuilder$OverrideBuilder; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | with | (Lnet/minecraft/class_2769;Ljava/lang/Comparable;)Lnet/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | modelForState | ()Lnet/minecraftforge/client/model/generators/ConfiguredModel$Builder; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | addModels | ([Lnet/minecraftforge/client/model/generators/ConfiguredModel;)Lnet/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | setModels | ([Lnet/minecraftforge/client/model/generators/ConfiguredModel;)Lnet/minecraftforge/client/model/generators/VariantBlockStateBuilder; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | partialState | ()Lnet/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | equals | (Ljava/lang/Object;)Z | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | hashCode | ()I | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | getOwner | ()Lnet/minecraft/class_2248; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | getSetStates | ()Ljava/util/SortedMap; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | test | (Lnet/minecraft/class_2680;)Z | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | toString | ()Ljava/lang/String; | fill（owner=l5） |
| net/minecraftforge/client/model/generators/VariantBlockStateBuilder$PartialBlockstate | comparingByProperties | ()Ljava/util/Comparator; | fill（owner=l5） |

注：`override()` 返回类型那条与 `PartialBlockstate` 的构造器已在本分支实现或本就不是可见成员，不在红里；
本分支另外三条形状修正（`RenderTooltipEvent#graphics`/`getGraphics()`、`OverrideBuilder` 构造器 public）
在上表这一版里已经不再产生差异，说明它们确实按上游对齐了。
