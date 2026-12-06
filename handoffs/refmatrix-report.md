# UNIM-136 — 引用面 → 提供方矩阵 + 不启动游戏的整组装载

## Outcome

两份交付都落盘，均只读字节、不跑 gradle/Node。

**1. 引用面矩阵**（`tools/refmatrix/refmatrix.py`，纯 Python，45 件 → 27103 条引用，20~40 秒）

```
referenced=27103 patch=4 shim=3324 absent=299 (vanilla=15624 corpus=7112 library=311 jdk=145 unresolved=284)
tree.sha=1cd1a0b68dab12f2856706e4593cf000f3a2b9ad
```

任务要求 `patch|shim|absent` 三档。三档会把 1.5 万条「原版 jar 里就有」的引用记成 `absent`，根因清单当场失效，
所以实际分七档：`patch`（`ForgeVanillaPatchTable` 逐行解析）／`shim`（我们产物字节，含继承链）／
`vanilla`（原版 1.20.1 jar）／`corpus`（同批另一件制品自己声明，如 fabric-api、JiJ 库）／
`library`（`libs/*.jar` + 版本清单里的启动库）／`jdk`／`unresolved`（名字没映射出来，**证不了缺席**，不进 `absent`）。

`absent=299` 的构成：已对上 `libs/forge-47.4.28-surface-*.tsv` 的补丁面成员 158、垫片类在但成员缺 66、
随库类缺成员 55、同批制品缺成员 12、原版类缺成员 2、类整个缺席 6。

**自我更正**：第一版按「类属于谁」判定提供方，把三个我们已有的 Forge 成员（`defineListAllowEmpty` ×2、`ModConfig.<init>` ×2）
错记成 `absent`；改成按成员声明归属后 `absent` 361→299、`shim` 2475→3324。

前 20 条 absent（件数 / 名字 / 证据）：

| 件 | 引用 | 证据 |
| --- | --- | --- |
| 9 | `CreativeModeTab#builder()LCreativeModeTab$Builder;` | forge-surface MEMBER_UNRESOLVED |
| 5 | `ForgeHooks#getBurnTime(ItemStack,RecipeType)` | 垫片类在、成员缺 |
| 5 | `Fluid#getFluidType()Lforge/fluids/FluidType;` | forge-surface |
| 5 | `KeyMapping#getKey()Lclass_3675$class_306;` | forge-surface |
| 5 | `KeyMapping#getKeyModifier()Lforge/client/settings/KeyModifier;` | forge-surface |
| 5 | `ModelManager#getModel(ResourceLocation)LBakedModel;` | forge-surface |
| 5 | `ItemProperties#register(Item,ResourceLocation,ItemPropertyFunction)` | forge-surface |
| 5 | `RegisterParticleProvidersEvent#registerSpriteSet(...)` | 垫片类在、成员缺 |
| 5 | `ItemBlockRenderTypes#setRenderLayer(Block,RenderType)` | forge-surface |
| 4 | `DataGenerator#addProvider(Z,DataProvider)` | forge-surface |
| 4 | `ItemTags#create(ResourceLocation)` | forge-surface |
| 4 | `LiquidBlock#getFluid()LFlowingFluid;` | forge-surface |
| 4 | `ModelEvent$BakingCompleted#getModelBakery()` | 垫片类在、成员缺 |
| 4 | `ModelEvent$BakingCompleted#getModels()` | 垫片类在、成员缺 |
| 4 | `DataGenerator#getPackOutput()LPackOutput;` | forge-surface |
| 4 | `CustomValue$CvArray#iterator()` | 垫片类在、成员缺 |
| 4 | `CustomValue$CvObject#iterator()` | 垫片类在、成员缺 |
| 4 | `BiomeGenerationSettingsBuilder#m_255419_` | 随库类缺成员 |
| 3 | `KeyMapping#<init>(...IKeyConflictContext,KeyModifier,...)` | forge-surface MEMBER_ADDED |
| 3 | `ShaderInstance#<init>(...ResourceLocation,...)` | forge-surface |

**2. 整组装载通道**（`tools/batchload/batchload.py`，`LoaderMain` 不带 `--run`：不装载类、不跑入口点、不建 world）

```
batch group=A artifacts=3  pass=2 refused=1 partial=0 topcodes=DEPENDENCY_MISSING:1
batch group=B artifacts=45 pass=37 refused=8 partial=0 topcodes=MOD_ID_DUPLICATE:8
```

B 组 8 条拒绝全是 `MOD_ID_DUPLICATE`：语料里 create / architectury / geckolib / Patchouli 各有 fabric+forge 两种制品，
同一模组 id 两个来源，按冲突类两边都停（detail 行给出两个来源与版本）。属「非我方问题」那一栏。
A 组 `true_power_of_maid` 缺 `sbr_core`（安装侧依赖缺席）。


## B′（去重后的发布组合）

`handoffs/batchload-B-dedup.txt`：按**制品自己声明的 mod id** 去重（`fabric.mod.json#id` 与
`mods.toml`/`neoforge.mods.toml` 的 `[[mods]]` 段，依赖块按段名排除）。

```
kept=41 dropped=4 ids=43 artifacts_in=45
batch group=Bprime artifacts=41 pass=41 refused=0 partial=0 topcodes=-
```

丢掉的 4 件（同 id 留 Forge 版，补丁面按 Forge 47.4.28 建）：`create-fabric-6.0.8.1`、`Patchouli-1.20.1-85-FABRIC`、
`architectury-9.2.14-fabric`、`geckolib-fabric-1.20.1-4.8.6`。B′ 才是发布包里该提供的组合，也是下一发真机该跑的那一组。

一枚值得记的细节：`render/oculus` 与 `render/embeddium` 都声明了 `rubidium`/`oculus` 这一对 id 之外的
`embeddium+rubidium` 多 id 形态（一个 jar 声明多个 mod 是上游合法形态），去重按「至少为它的某个 id 当代表」保留整件。

## PR

unimute#417（分支 `unim136/refmatrix-batchload`，head `161a6439bb1bd2e739b904e46bf5dbfc6ab3fce5`）。提交内容：`tools/refmatrix/**`、`tools/batchload/**`、
`handoffs/refmatrix*.tsv`、`handoffs/refmatrix-meta.txt`、`handoffs/batchload-*.txt`、`handoffs/batch-Bprime.list`、
`handoffs/refmatrix-report.md`。核对时 main sha `1cd1a0b68`，语料清单来源 `scripts/corpus-1201.tsv`（45 件）。

## Needs

1. 补丁面派活请按 `refmatrix-verdict.tsv` 的 `absent` 段（已按件数降序）走；`unresolved=284` 是**映射债**，
   不是补丁面工作量，别混进同一张派活单。

## Cost

约 45 分钟；两次 JVM（A 组 17 秒、B 组 56 秒，含 45 件重打包与 35773 个类的宿主索引），矩阵扫描 4 轮各 20~40 秒；
无 gradle / Node / 游戏启动，收尾本机零残留 java 进程。

## Lesson

`libs/maps/**` 的成员表**跨了多个 MC 版本**（`method_47307` 这种 1.20.5 的名字也在里面）。
把 mojmap/SRG 名字直接映到 intermediary 会映出「1.20.1 里没有的成员」，症状与「模组引用了不存在的成员」一模一样。
正确做法是先映射、再拿 1.20.1 类层级验一遍，验不过就退原名并记 `unresolved`——
这条与「同名是 identity 不是 absent」是同一个病根的两面：**映射结果不是结论，只有落在目标版本字节里的映射结果才是结论。**
