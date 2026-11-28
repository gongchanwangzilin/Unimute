# 四层增量基线：45 件真实制品整体装载（基线 `cb15675`，2026-11-29）

**真实模组语料**：下面主表的 45 件全部是从 Modrinth 官方 CDN 下载的**真实**模组制品——8 件 1.21.1
（`~/.capy/work/r12/audit/corpus`）+ 37 件 1.20.1（`~/.capy/work/r13/corpus/{overall,render,create,maid}`），
与第十三轮审查 `AUDIT-r13-45.md` 的那一批完全相同（那一份在基线 `960244d` 上测得 2/45）。
每件的 SHA-256 由本机现场计算、写在逐件表里；下载直链与 Modrinth 公布的 SHA-512 对账记录在各目录的
`manifest.json` 里。附表另跑了一批：`docs/real-mod-corpus.md` 登记的三加载器各 15 件（1.21.1）。
输入不是构造出来的 fixture，所以下面的数是实测，不是按代码推演；它们也不是「拒绝率」——样本是按下载量
点名的公开模组，不代表全网分布。

基线：`round19/integration` 的 `cb15675`。驱动是仓库里已有的那条路径
`RuntimeKernel.run(List.of(jar), host, 2)`（与 `host/RealArtifactTraceTest` 相同），宿主 jar 也照抄该测试的形态——
只有一个合成的 `MinecraftClient` 测试桩类。新增的只有 `tools/measure/ArtifactBaselineMain.java`：
逐件跑一次，把阶段序列、码与理由打成一行 JSON。判决逻辑一行没动。

## 一、结论

45 件里 **11 件放行、34 件被拒**。四层分布：

| 层 | 进入 | 放行 | 拒绝 | 卡住的码 |
| --- | --- | --- | --- | --- |
| 读取层（`SourceJar.open`：容器、条目卫生、配额） | 45 | 40 | 5 | `ARTIFACT_ARCHIVE_LIMIT_EXCEEDED` ×5 |
| 元数据层（加载器元数据的发现、解析、入口点身份） | 40 | 38 | 2 | `FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE` ×1、`MULTI_MOD_ARTIFACT_UNSUPPORTED` ×1 |
| 转换层（声明 → UMIR） | 38 | 14 | 24 | `UNMAPPED_DECLARATIONS` ×24（135 条声明） |
| 注入层（`PREFLIGHT` 目标解析 + `PLAN`/`REGISTER`/`INIT`/`TICK`） | 14 | 11 | 3 | `MIXIN_REQUIRED_TARGET_UNRESOLVED` ×2、`ENTRYPOINT_ARGUMENT_UNSUPPORTED` ×1 |

**离注入层还差 31 件**（5 + 2 + 24）。进了注入层的 14 件里 11 件走到 `SHUTDOWN`，但**其中 9 件的静态计划是空的，
因为它们声明的 Mixin 配置放在 `MANIFEST.MF` 里、转换器根本不读**（第五节）。也就是说：
面值 11/45 = 24.4%，真正"读了它全部声明还放行"的只有 2 件（4.4%），和上一基线的 2 件是同一批。

## 二、与上一基线（`960244d`）的增量

同一批 45 件、同一套阶段划分，上一份审查用的是生产入口 `LoaderMain`，这次用 `RuntimeKernel`
（同一装配层的两条出口），所以逐桶可比：

| 层 / 桶 | `960244d` | `cb15675` | 变化 |
| --- | --- | --- | --- |
| 读取层：条目配额 | 5 | 5 | 不动。上限仍是 5000 条目（`SourceJar.MAX_ENTRY_COUNT`），五个大包一件都没救回来 |
| 元数据层：`SOURCE_LOADER_UNSUPPORTED`（Forge 无转换器） | 18 | 0 | 消失：L7 的 Forge 转换器接上了 |
| 元数据层：其他 | 1（`MOD_METADATA_INVALID`） | 2 | appleskin 的 `mixins` 对象形式已能解析；新增两件是构造器不唯一与多模组 jar |
| 转换层：`UNMAPPED_DECLARATIONS` | 19 | 24 | **变多**：原来在元数据层被"没有 Forge 转换器"挡住的 Forge 制品，现在走到转换层才被挡住 |
| 注入层：拒绝 | 0 | 3 | 首次有制品真的走到注入层并被判（2 件注入目标解析不出、1 件入口点参数不支持） |
| 注入层：放行 | 2 | 11 | 面值 +9，但其中 9 件是"Mixin 配置没被读"的空计划（第五节） |

一句话：**L7 把 18 件 Forge 制品从"门都进不来"推进了流程，其中 9 件走到 `SHUTDOWN`；
读取层的 5 件纹丝没动，转换层的条数从 19 件涨到 24 件——不是退步，是那 18 件换了地方排队。**

## 三、逐件结果（45 件）

按语料分组（`corpus` = 第十二轮审查那 8 件 1.21.1；其余为第十三轮 1.20.1 语料），组内按制品名排序。
「停在哪层」= 该件最后停住的层；放行的算进注入层。

| 制品 | SHA-256（前 16 位） | 分组 | 停在哪层 | 结果码 | 理由 |
| --- | --- | --- | --- | --- | --- |
| `ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar` | `c83919bbb24e6aeb` | corpus | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 3 条，首条 [[dependencies.forgeconfigapiport]].type @ META-INF/mods.toml#line 21 |
| `Jade-1.21.1-NeoForge-15.10.6.jar` | `276f1f65a20d04f5` | corpus | 注入层 | `MIXIN_REQUIRED_TARGET_UNRESOLVED` | 8 条注入目标无法解析（宿主索引只有 1 个类）：宿主字节码索引中不存在类 net.minecraft.world.level.block.entity.AbstractFurnaceBlo |
| `appleskin-neoforge-mc1.21-3.0.9.jar` | `38b48dd6231341c9` | corpus | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 1 条，首条 [[dependencies.appleskin]].side @ META-INF/neoforge.mods.toml#line 21 |
| `balm-neoforge-1.21.1-21.0.67.jar` | `eaae887582a67a02` | corpus | 注入层 | `MIXIN_REQUIRED_TARGET_UNRESOLVED` | 31 条注入目标无法解析（宿主索引只有 1 个类）：宿主字节码索引中不存在类 net.minecraft.server.level.ChunkMap，注入目标 getEntityMap()Li |
| `cloth-config-15.0.140-neoforge.jar` | `65e722e0d98431a0` | corpus | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `curios-neoforge-9.6.1%2B1.21.1.jar` | `84188457b9ef22e7` | corpus | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 1 条，首条 [modproperties.curios] @ META-INF/neoforge.mods.toml#lines 30-31 |
| `ferritecore-7.0.3-fabric.jar` | `98c3ab1d5aab8f14` | corpus | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 10 条，首条 mixinConfig.plugin (ferritecore.blockstatecache.mixin.json) @ ferritecore.blockstatecache.mixin.json#/plugin |
| `jei-1.21.1-neoforge-19.76.1.483.jar` | `84d497eb971c0cc2` | corpus | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 4 条，首条 [[dependencies.jei]].ordering @ META-INF/neoforge.mods.toml#line 61 |
| `BadOptimizations-3.0.1-1.20.1.jar` | `7df548380c3ee251` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 9 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `FarmersDelight-1.20.1-1.3.4.jar` | `34f03eb671ea1ca5` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `Jade-1.20.1-Forge-11.13.3.jar` | `a632c77975e5aedf` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `Patchouli-1.20.1-85-FORGE.jar` | `05f7b5d52f6b8f0f` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `Placebo-1.20.1-8.6.3.jar` | `1cdf906cfbcbb5e5` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `appleskin-fabric-mc1.20.1-2.5.2.jar` | `821241285f534fd0` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 4 条，首条 jars @ fabric.mod.json#/jars |
| `architectury-9.2.14-forge.jar` | `218b471d0b8a1f6c` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `balm-forge-1.20.1-7.3.44.jar` | `c9dc421214fa3ecc` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `cloth-config-11.1.136-forge.jar` | `1e895e85cf5b1e19` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `continuity-3.0.0+1.20.1.forge.jar` | `855ee87de79b0e16` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 3 条，首条 custom @ fabric.mod.json#/custom |
| `curios-forge-5.14.1+1.20.1.jar` | `1e817919a35b37cf` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 1 条，首条 [modproperties.curios] @ META-INF/mods.toml#lines 28-29 |
| `entityculling-forge-1.12.2-mc1.20.1.jar` | `d82f6350b6e4b5ac` | overall | 元数据层 | `FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE` | @Mod 类 dev.tr7zw.entityculling.EntityCullingBootstrap 有 2 个 public 构造器（实测全部构造器：[public <init>()V, public <init>(Lnet/minecraftforg |
| `fabric-api-0.92.12+1.20.1.jar` | `4197ff4fbdac13cf` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 2 条，首条 jars @ fabric.mod.json#/jars |
| `geckolib-forge-1.20.1-4.8.6.jar` | `6a7b96faf47ff6f9` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `indium-1.0.36+mc1.20.1.jar` | `8434d0abc8826e25` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 3 条，首条 custom @ fabric.mod.json#/custom |
| `jei-1.20.1-fabric-15.75.0.243.jar` | `9d79d7934ded453c` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 7 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `journeymap-forge-1.20.1-6.0.8.jar` | `8339f7215bfb7de4` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `krypton-0.2.3.jar` | `69ad1810206ce121` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 6 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `lithium-fabric-mc1.20.1-0.11.4.jar` | `76133efe92aea907` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 19 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `modernfix-forge-5.28.9+mc1.20.1.jar` | `2f328aac0c3f1610` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 1 条，首条 [[dependencies.modernfix]].side @ META-INF/mods.toml#line 62 |
| `modmenu-7.2.2.jar` | `a041b0f0305ffa5e` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 3 条，首条 custom @ fabric.mod.json#/custom |
| `sodium-extra-0.5.9+mc1.20.1.jar` | `5cae656838b595e2` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 6 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `supplementaries-1.20-3.1.45-fabric.jar` | `ecd78649a5fc538d` | overall | 读取层 | `ARTIFACT_ARCHIVE_LIMIT_EXCEEDED` | 中央目录条目数 5902 超过上限 5000，拒绝按整包展开 |
| `trinkets-3.7.2.jar` | `a6f11a4206c1285c` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 11 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `waystones-forge-1.20.1-14.1.21.jar` | `fd6fe3c645328ea7` | overall | 注入层 | `—` | 无 Mixin 声明被读到，静态计划为空（registry=0） |
| `xaerominimap-forge-1.20.1-26.6.0.jar` | `9b39cd06094d7631` | overall | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 1 条，首条 [[dependencies.xaerobetterpvp]] @ META-INF/mods.toml#line 38 |
| `embeddium-0.3.31+mc1.20.1.jar` | `eed3d1325f2acc2f` | render | 元数据层 | `MULTI_MOD_ARTIFACT_UNSUPPORTED` | 存在 2 个 [[mods]] 表（起始行 [4, 15]）：Forge 允许一个 jar 声明多个模组，UMIR v1 的转换一次只表达一个身份，拆开或合并都会改变这些模组被识别的方式——这是我们的表达能力缺口，不是制品缺陷（证据位置：[META-INF/m |
| `iris-1.7.6+mc1.20.1.jar` | `9eb15e563e0c9ae6` | render | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 23 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `oculus-mc1.20.1-1.8.0.jar` | `0945df0cba0f62b3` | render | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 3 条，首条 [[dependencies.oculus]].side @ META-INF/mods.toml#line 35 |
| `sodium-fabric-0.5.13+mc1.20.1.jar` | `688c26029ce69f0b` | render | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 6 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `Steam_Rails-1.7.3+forge-mc1.20.1.jar` | `0e98b72472ff7846` | create | 读取层 | `ARTIFACT_ARCHIVE_LIMIT_EXCEEDED` | 中央目录条目数 24524 超过上限 5000，拒绝按整包展开 |
| `create-1.20.1-6.0.8.jar` | `6fbb910c367dbce8` | create | 读取层 | `ARTIFACT_ARCHIVE_LIMIT_EXCEEDED` | 中央目录条目数 12338 超过上限 5000，拒绝按整包展开 |
| `create-fabric-6.0.8.1+build.1744-mc1.20.1.jar` | `a613603fb08d967c` | create | 读取层 | `ARTIFACT_ARCHIVE_LIMIT_EXCEEDED` | 中央目录条目数 13334 超过上限 5000，拒绝按整包展开 |
| `createaddition-fabric+1.20.1-1.3.4.jar` | `619a285af56bca4f` | create | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 6 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `True_POWER_of_Maid-1.20.1-1.2.3.jar` | `c8dc7e041f270c0b` | maid | 注入层 | `ENTRYPOINT_ARGUMENT_UNSUPPORTED` | 模组 true_power_of_maid 的入口点 net.mrqx.slashblade.maidpower.TruePowerOfMaid#<init>(Lnet/minecraftforge/fml/javafmlmod/FMLJavaModLoadi |
| `solmaid-1.1.1-1.20.1.jar` | `c18ab0f98595c8a5` | maid | 转换层 | `UNMAPPED_DECLARATIONS` | 未映射 2 条，首条 [[dependencies.solmaid]].ordering @ META-INF/mods.toml#line 40 |
| `touhoulittlemaid-1.5.3-forge+mc1.20.1.jar` | `8c341567e57aa3c0` | maid | 读取层 | `ARTIFACT_ARCHIVE_LIMIT_EXCEEDED` | 中央目录条目数 5124 超过上限 5000，拒绝按整包展开 |

放行的 11 件都走完了 9 个阶段（`DISCOVER → CONVERT → PREFLIGHT → PLAN → REGISTER → INIT → TICK ×2 → SHUTDOWN`），
`registry` 全是 0。

## 四、转换层差什么

24 件被 `UNMAPPED_DECLARATIONS` 拒掉，合计 **135 条**未映射声明（拒绝记录只带首条，完整清单取自转换器返回的审计 UMIR）。

| 条数 | 簇 |
| --- | --- |
| 38 | Mixin 方法级注解（`WrapOperation` 7、`ModifyConstant` 5、`ModifyReturnValue`、`WrapMethod` 等） |
| 29 | `fabric.mod.json` 顶层元数据键：`jars` 10、`accessWidener` 9、`custom` 9、其余单件 |
| 21 | Mixin 配置键不在白名单（`plugin`、`injectors.maxShiftBy` 一类） |
| 14 | 未定义的入口点键：`entrypoints.modmenu` 5、`entrypoints.rei_client` 3、其余 |
| 8 | Mixin 类级注解（`Intrinsic`、`Pseudo`、`Dynamic`、`Coerce`） |
| 5 | Forge 侧只承接数组表 `[[mods]]/[[mixins]]/[[dependencies.<modid>]]`，`[modproperties.*]`/`[[accessTransformers]]` 不做形式推断 |
| 4 | 依赖块 `side = "CLIENT"`：UMIR 的 dependency 没有 side 槽位 |
| 4 | 依赖块 `ordering = "AFTER"`：UMIR 没有顺序槽位 |
| 2 | 依赖块 `type = "required"`：NeoForge 枚举与 Forge 的 `mandatory` 布尔是两种方言 |
| 4 | 其余：`injectors` 逐注解覆盖、版本范围写成子句数组（2）、选择器缺描述符（1）、跨模组依赖块（1） |

条数最大的 4 件是 `iris 1.7.6`（23）、`lithium 0.11.4`（19）、`trinkets 3.7.2`（11）、`ferritecore 7.0.3`（10）。
优化/渲染类（iris、lithium、sodium、sodium-extra、BadOptimizations、krypton、ferritecore）占了这 135 条的
大半，与上一份审查的判断一致：**缺口集中在 Mixin 注解族与 Fabric 元数据键**。

有 10 件的未映射条目 ≤ 3 条，补一两个键就能推进注入层：
`fabric-api`（2）、`curios-neoforge`/`curios-forge`/`modernfix-forge`/`xaerominimap-forge`（各 1）、
`appleskin-neoforge`（1）、`solmaid`（2）、`indium`（3）、`oculus`（3）、`modmenu`（3）。
其中 `side`/`ordering`/`type` 要落进 UMIR 的 dependency，属于加槽位的契约改动，不是转换器单方面能定的。

## 五、11 件「通过」里有 9 件是空计划

把 11 件放行件的 jar 打开看它们怎么声明 Mixin：

| 制品 | `MANIFEST.MF` 有 `MixinConfigs` | jar 内 `*.mixins.json` | 我们的计划 |
| --- | --- | --- | --- |
| `FarmersDelight-1.20.1-1.3.4.jar` | 有 | 1 | 空（`registry=0`） |
| `Jade-1.20.1-Forge-11.13.3.jar` | 有 | 1 | 空 |
| `Patchouli-1.20.1-85-FORGE.jar` | 有 | 1 | 空 |
| `Placebo-1.20.1-8.6.3.jar` | 有 | 1 | 空 |
| `architectury-9.2.14-forge.jar` | 有 | 2 | 空 |
| `balm-forge-1.20.1-7.3.44.jar` | 有 | 1 | 空 |
| `geckolib-forge-1.20.1-4.8.6.jar` | 有 | 1 | 空 |
| `journeymap-forge-1.20.1-6.0.8.jar` | 有 | 2 | 空 |
| `waystones-forge-1.20.1-14.1.21.jar` | 有 | 1 | 空 |
| `cloth-config-11.1.136-forge.jar` | 无 | 0 | 空（本来就没有） |
| `cloth-config-15.0.140-neoforge.jar` | 无 | 0 | 空（本来就没有） |

Forge 1.20.1/1.21.1 把 Mixin 声明放在 `MANIFEST.MF` 的 `MixinConfigs` 里是主流形态，而我们的转换器只读
`META-INF/mods.toml`/`neoforge.mods.toml` 的 `[[mixins]]`（全仓库搜不到 `MixinConfigs` 的读取点）。
后果是：这 9 件的注入声明被**静默丢弃**，然后"没有注入"就被判成"放行"。这不是支持，是没看。
它们能出现在 PASS 列，纯粹因为我们的读取范围比真实加载器窄。

## 六、误杀与归因问题

### 6.1 误杀（合法声明被判成模组缺陷）

| 语料 | 件数 | 码 | 我们的判据 | 公开规范 |
| --- | --- | --- | --- | --- |
| 主表 | 1 | `FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE`（entityculling-forge 1.20.1） | `@Mod` 类必须有「唯一可判定」的构造器 | Forge 1.21.1 官方支持给构造器加一个可选的 `FMLJavaModLoadingContext` 参数，无参与带参两个构造器并存完全合法 |
| 附表 | 3 | 同上（entityculling / notenoughanimations / skinlayers3d 的 1.21.1 版） | 同上 | 同上 |
| 附表 | 2 | `ENTRYPOINT_CLASS_ABSENT` | `FabricConverter.java:335` 用 `className.replace('.', '/') + ".class"` 找类，把 `类::方法` 的 `::方法` 一起当成路径 | Fabric 入口点允许 `类名` 与 `类名::方法名`；这两件声明的类在 jar 里都在 |
| 附表 | 3 | `DEPENDENCY_METADATA_INVALID` | NeoForge `[[dependencies]]` 必须写 `type` | `type` 默认 `"required"`，省略合法（NeoForge 官方 mod files 字段表） |
| 附表 | 2 | `NEOFORGE_MOD_METADATA_INVALID` / `FORGE_MOD_METADATA_INVALID` | 字段值必须是「v1 承接的字符串字面量」 | `provides = ["indium"]`、`accessTransformers = [...]` 是合法 TOML 内联数组 |

主表里只有 1 件误杀，是因为 1.20.1 的 Forge 制品很少写 `type`、也很少用双构造器；
附表那 9 件说明这些判据在新版本模组上会集中爆发。**两条最该先修的是 `类::方法` 入口点路径
（纯 bug，两行代码）与 `type` 缺省语义（三条声明一条规则）。**

### 6.2 归因问题：注入层的「模组缺陷」其实是我们的宿主索引

主表里 Jade、balm 停在了注入层，理由长这样：

```
MIXIN_REQUIRED_TARGET_UNRESOLVED  MOD_DEFECT  CLS-005
宿主字节码索引中不存在类 net.minecraft.server.level.ChunkMap（索引共 1 个类），
注入目标 getEntityMap()Lit/unimi/dsi/fastutil/ints/Int2ObjectMap; 无法解析
……
（具体解析码 MIXIN_TARGET_CLASS_UNRESOLVED）
```

两句事实写在同一行：①「索引共 1 个类」——宿主就是那个测试桩；② 明细承认具体解析码是
`MIXIN_TARGET_CLASS_UNRESOLVED`，那是 `CapabilityGapCodes` 登记在册的能力缺口，但汇总码
`MIXIN_REQUIRED_TARGET_UNRESOLVED` 的 kind 落成了 `MOD_DEFECT`，把缺口记到了模组头上。
只要注入层还挂桩宿主，这一层对所有带 Mixin 的真实制品都会给出同一个结论——**它现在测的不是我们的注入能力，
是我们的宿主索引有多空。**

## 七、与「可玩」的距离

| 口径 | 数 | 说明 |
| --- | --- | --- |
| 面值 PASS | 11 / 45 = 24.4% | 目标 ≥ 50%（≥ 23 件），还差 12 件 |
| 去掉空计划的 PASS | 2 / 45 = 4.4% | 与上一基线持平；这 2 件都没有 Mixin |
| 到达注入层的 | 14 / 45 | 其中 0 件真正解析并冻结过一条注入 |

要把面值推到 50%，最短的路径不是继续加转换能力，而是先做两件「让数字不说谎」的事：
① 读 `MANIFEST.MF` 的 `MixinConfigs`（否则 9 件假通过永远在 PASS 列，注入层的真实水位被掩盖）；
② 把真宿主索引接进生产路径（否则任何带 Mixin 的制品到了注入层都必然停住）。
这两件做完，面值会先**下降**，然后才开始反映真实能力——先跌后涨是正常的，别把它读成退步。

## 八、复现

```bash
# 0) 语料已在本机：r12/audit/corpus（8）+ r13/corpus/{overall,render,create,maid}（37）= 45 件
# 构建按 crew 规则串行：先抢共享锁再 clean check（本机 16 GB，直接 ./gradlew 会 native OOM）
bash ~/.capy/work/unimute-build.sh "$PWD"
export JAVA_HOME='D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d'
./gradlew compileTestJava        # 测量脚本需要测试支撑类（ModJarBuilder）

# 1) 编译测量脚本（只依赖主类 + 测试支撑类 + jackson + asm）
javac -encoding UTF-8 -cp "build/classes/java/main;build/classes/java/test;<jackson-databind>;<asm>" \
      -d ~/.capy/work/round20/harness tools/measure/ArtifactBaselineMain.java

# 2) 逐组跑（每组一个 JVM：create 那 41 MB / 12338 条目的包会把默认堆吃满）
for g in "r12/audit/corpus" "r13/corpus/overall" "r13/corpus/render" "r13/corpus/create" "r13/corpus/maid"; do
  java -Xmx2g -Dfile.encoding=UTF-8 -cp "~/.capy/work/round20/harness;<类路径>" \
       ArtifactBaselineMain ~/.capy/work/round20/hostout ~/.capy/work/"$g" \
       >> ~/.capy/work/round20/audit45.jsonl
done
```

同一批输入连跑两次，45 行 JSON 逐字节相同（已验证，见附录 C）。

## 九、边界

1. **不启动 Minecraft**：宿主是一个合成桩类，本表测的是「读取 + 转换 + 预检 + 计划」，不是运行时行为。
2. **每件单独装载**：45 件是一次一件跑的内核调用，不是「45 件同时装」。依赖/冲突组合装载不在本表范围。
3. **语料混杂两个版本**：8 件 1.21.1 + 37 件 1.20.1（沿用上一份审查的口径）。层级结论与版本无关，
   但将来用真宿主索引做注入层测量时版本必须对齐——拿 1.20.1 的索引去解 1.21.1 的目标，结论会是假的。
4. **基准分支在测量时是红的**：`cb15675` 上 `./gradlew check` 571 项测试 9 项失败——3 项与语料无关的断言过期
   （`ClauseCoverageTest` 引用了两个已被改名/删除的测试方法；`ConverterContractTest#refusesAmbiguousInjectionSelectorInsteadOfGuessing`
   期望拒绝却已放行；`ProductionPathCodesTest#selectorWithoutParenthesisIsInterceptedBeforePreflight` 期望的码已过期），
   6 项依赖本机 `~/.capy/work/r13` 与 `round4` 语料。本表没有改任何断言、契约或产品代码。
5. **「放行」不等于「能玩」**：见第五节，9 件放行的 Mixin 配置从未被读。

## 附录 A：`docs/real-mod-corpus.md` 登记的 45 件（1.21.1）同法测量

**真实模组语料**：这 45 件是第四轮登记的取样表（三加载器各 15 件，1.21.1），按同一脚本、同一宿主测得。
它与主表不是同一批制品，列在这里是为了看「换成新版本模组后，四层的形状会不会变」。

| 层 | 进入 | 放行 | 拒绝 | 卡住的码 |
| --- | --- | --- | --- | --- |
| 读取层 | 45 | 45 | 0 | — |
| 元数据层 | 45 | 33 | 12 | `DEPENDENCY_METADATA_INVALID` ×3、`FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE` ×3、`ENTRYPOINT_CLASS_ABSENT` ×2、`MOD_METADATA_AMBIGUOUS` ×1、`FORGE_MOD_METADATA_INVALID` ×1、`NEOFORGE_MOD_METADATA_INVALID` ×1、`MULTI_MOD_ARTIFACT_UNSUPPORTED` ×1 |
| 转换层 | 33 | 3 | 30 | `UNMAPPED_DECLARATIONS` ×30（393 条） |
| 注入层 | 3 | 3 | 0 | — |

3/45 = 6.7%。393 条未映射里 Mixin 注解族占 243 条（方法级 203、类级 26、字段级 14），
Mixin 配置键 63 条，Fabric 元数据键 36 条。放行的 3 件里 `xaeroworldmap-forge` 同样带着
`MANIFEST.MF` 的 2 个 `MixinConfigs` 空计划通过——与主表第五节是同一个问题。

按加载器分组、组内按制品名排序。

| 制品 | SHA-256（前 16 位） | 加载器 | 结果码 | 理由 |
| --- | --- | --- | --- | --- |
| `ImmediatelyFast-NeoForge-1.6.15+1.21.1.jar` | `7d7b1d7b9f71d530` | neoforge | `DEPENDENCY_METADATA_INVALID` | [[dependencies.immediatelyfast]] #1 @ META-INF/neoforge.mods.toml#lines 21-24: 块内缺少 type（NeoForge 要求 required/optional/incompatibl |
| `architectury-13.0.12-neoforge.jar` | `aa558d884c9d3539` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 2 条，首条 mixinConfig.injectors.maxShiftBy (architectury-common.mixins.json) @ architectury-common.mixins.json#/injectors/maxShiftBy |
| `cloth-config-15.0.140-neoforge.jar` | `65e722e0d98431a0` | neoforge | `—` | 无 Mixin 声明，静态计划为空（registry=0） |
| `entity_model_features-3.3.12-1.21-neoforge.jar` | `3ba0bf7b48766092` | neoforge | `DEPENDENCY_METADATA_INVALID` | [[dependencies.entity_model_features]] #1 @ META-INF/neoforge.mods.toml#lines 18-23: 块内缺少 type（NeoForge 要求 required/optional/incom |
| `entity_texture_features-7.2.7-1.21-neoforge.jar` | `6e4b1870d59ef6e3` | neoforge | `DEPENDENCY_METADATA_INVALID` | [[dependencies.entity_texture_features]] #1 @ META-INF/neoforge.mods.toml#lines 34-39: 块内缺少 type（NeoForge 要求 required/optional/inc |
| `entityculling-neoforge-1.12.2-mc1.21.1.jar` | `9b4cf7678e8d3e5e` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 12 条，首条 Generated @ dev/tr7zw/entityculling/mixin/CullableMixin.class#dev.tr7zw.entityculling.mixin.CullableMixin#getEc$BoundingBox()Lnet/minecraft/world/phys/AABB;@Generated |
| `ferritecore-7.0.3-neoforge.jar` | `d87ea28262715ebf` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 10 条，首条 injection-selector-without-descriptor @ malte0811/ferritecore/mixin/modelsides/SimpleBakedModelMixin.class#malte0811.ferritecore.mixin.modelsides.SimpleBakedModelMixin#minimizeFaceLists(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V@Inject |
| `iris-neoforge-1.8.14-beta.1+mc1.21.1.jar` | `60d5f8bf52f25e99` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 44 条，首条 Dynamic @ net/irisshaders/iris/mixin/texture/pbr/MixinSpriteContents.class#net.irisshaders.iris.mixin.texture.pbr.MixinSpriteContents#iris$onTailMarkActive(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V@Dynamic |
| `lithium-neoforge-0.15.4+mc1.21.1.jar` | `488f33216030c1cb` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 22 条，首条 Coerce @ net/caffeinemc/mods/lithium/mixin/collections/block_entity_tickers/LevelChunkMixin.class#net.caffeinemc.mods.lithium.mixin.collections.block_entity_tickers.LevelChunkMixin#createFastUtilMap(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/chunk/UpgradeData;Lnet/minecraft/world/ticks/LevelChunkTicks;Lnet/minecraft/world/ticks/LevelChunkTicks;J[Lnet/minecraft/world/level/chunk/LevelChunkSection;Lnet/minecraft/world/level/chunk/LevelChunk$PostLoadProcessor;Lnet/minecraft/world/level/levelgen/blending/BlendingData;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V@Coerce |
| `sodium-extra-neoforge-0.9.6-beta.1+mc1.21.1.jar` | `9d34dc007df4fb49` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 37 条，首条 Coerce @ me/flashyreese/mods/sodiumextra/mixin/render/block/entity/MixinBeaconRenderer.class#me.flashyreese.mods.sodiumextra.mixin.render.block.entity.MixinBeaconRenderer#modifyMaxY(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;FJIIILcom/llamalad7/mixinextras/injector/wrapoperation/Operation;Lnet/minecraft/world/level/block/entity/BeaconBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V@Coerce |
| `sodium-neoforge-0.8.14-beta.2+mc1.21.1.jar` | `8d0ab05f32963073` | neoforge | `NEOFORGE_MOD_METADATA_INVALID` | META-INF/neoforge.mods.toml 第 21 行（[[mods]] 块内）的字段 provides 取值无法读取：取值 ["indium"] 不是 v1 承接的字符串字面量（内联数组、内联表与 TOML 日期时间不做形式推断） |
| `veinminer-neoforge-2.14.0+1.21.1.jar` | `bdf08006c0488fca` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 2 条，首条 [[accessTransformers]] @ META-INF/neoforge.mods.toml#lines 31-32 |
| `xaerominimap-neoforge-1.21.1-26.6.0.jar` | `d3398221b2262abf` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 6 条，首条 ModifyReturnValue @ xaero/common/mixin/MixinNeoforgeToggleKeyMapping.class#xaero.common.mixin.MixinNeoforgeToggleKeyMapping#onIsDown(Z)Z@ModifyReturnValue |
| `xaeroworldmap-neoforge-1.21.1-1.47.0.jar` | `6a42b6f01bd96b49` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 2 条，首条 mixinConfig.plugin (xaeroworldmap.mixins.json) @ xaeroworldmap.mixins.json#/plugin |
| `yet_another_config_lib_v3-3.8.2+1.21.1-neoforge.jar` | `b5c30321b46cfaa5` | neoforge | `UNMAPPED_DECLARATIONS` | 未映射 5 条，首条 ApiStatus$Internal @ dev/isxander/yacl3/mixin/OptionInstanceAccessor.class#dev.isxander.yacl3.mixin.OptionInstanceAccessor.class |
| `ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar` | `c83919bbb24e6aeb` | forge | `UNMAPPED_DECLARATIONS` | 未映射 3 条，首条 [[dependencies.forgeconfigapiport]].type @ META-INF/mods.toml#line 21 |
| `ImmediatelyFast-Forge-1.6.15+1.21.1.jar` | `052e6e35f4110220` | forge | `UNMAPPED_DECLARATIONS` | 未映射 2 条，首条 [[dependencies.immediatelyfast]].side @ META-INF/mods.toml#line 21 |
| `cloth-config-15.0.140-forge.jar` | `e71318810542b243` | forge | `—` | 无 Mixin 声明，静态计划为空（registry=0） |
| `collective-1.21.1-8.88.jar` | `4db27de0aca60504` | forge | `MOD_METADATA_AMBIGUOUS` | 制品同时包含 fabric.mod.json 与 META-INF/neoforge.mods.toml：两条转换路径都会把对方的声明当成不存在，无法在不猜测的前提下决定来源加载器 |
| `dynamic-fps-3.11.4+minecraft-1.21.0-forge.jar` | `ab83d617faab2f72` | forge | `UNMAPPED_DECLARATIONS` | 未映射 26 条，首条 Final @ dynamic_fps/impl/mixin/LoadingOverlayMixin.class#dynamic_fps.impl.mixin.LoadingOverlayMixin#reload |
| `entity_model_features-3.3.12-1.21-forge.jar` | `6aca4d48517dfb71` | forge | `UNMAPPED_DECLARATIONS` | 未映射 4 条，首条 [[dependencies.entity_model_features]].side @ META-INF/mods.toml#line 23 |
| `entity_texture_features-7.2.7-1.21-forge.jar` | `e99f09c24bb39d17` | forge | `UNMAPPED_DECLARATIONS` | 未映射 3 条，首条 [[dependencies.entity_texture_features]].side @ META-INF/mods.toml#line 28 |
| `entityculling-forge-1.12.2-mc1.21.1.jar` | `f6050ffcb85c5a8e` | forge | `FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE` | @Mod 类 dev.tr7zw.entityculling.EntityCullingBootstrap 有 2 个 public 构造器（实测全部构造器：[public <init>()V, public <init>(Lnet/minecraftforg |
| `geckolib-forge-1.21.1-4.9.5.jar` | `3d5aa33364af1699` | forge | `FORGE_MOD_METADATA_INVALID` | META-INF/mods.toml 第 17 行（[[mods]] 块内）的字段 accessTransformers 取值无法读取：取值 ["META-INF/accesstransformer.cfg"] 不是 v1 承接的字符串字面量（内联数组、内联表 |
| `jei-1.21.1-forge-19.76.1.483.jar` | `93723c3775790aaf` | forge | `UNMAPPED_DECLARATIONS` | 未映射 4 条，首条 [[dependencies.jei]].ordering @ META-INF/mods.toml#line 59 |
| `notenoughanimations-forge-1.12.7-mc1.21.1.jar` | `a15cf001f9a8df62` | forge | `FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE` | @Mod 类 dev.tr7zw.notenoughanimations.NEABootstrap 有 2 个 public 构造器（实测全部构造器：[public <init>()V, public <init>(Lnet/minecraftforge/fm |
| `skinlayers3d-forge-1.11.4-mc1.21.1.jar` | `6798aeccd23db143` | forge | `FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE` | @Mod 类 dev.tr7zw.skinlayers.SkinLayersBootstrap 有 2 个 public 构造器（实测全部构造器：[public <init>()V, public <init>(Lnet/minecraftforge/fml/ |
| `voicechat-forge-1.21.1-2.6.27.jar` | `15583aeed043bf43` | forge | `MULTI_MOD_ARTIFACT_UNSUPPORTED` | 存在 2 个 [[mods]] 表（起始行 [5, 15]）：Forge 允许一个 jar 声明多个模组，UMIR v1 的转换一次只表达一个身份，拆开或合并都会改变这些模组被识别的方式——这是我们的表达能力缺口，不是制品缺陷（证据位置：[META-INF/m |
| `xaerominimap-forge-1.21.1-26.6.0.jar` | `bda77e0087508698` | forge | `UNMAPPED_DECLARATIONS` | 未映射 1 条，首条 [[dependencies.xaerobetterpvp]] @ META-INF/mods.toml#line 38 |
| `xaeroworldmap-forge-1.21.1-1.47.0.jar` | `ac9a24d45051bd6c` | forge | `—` | 无 Mixin 声明，静态计划为空（registry=0） |
| `ImmediatelyFast-Fabric-1.6.15+1.21.1.jar` | `9c391f0864caf908` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 24 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `architectury-13.0.12-fabric.jar` | `6caac47b3cdae0bc` | fabric | `ENTRYPOINT_CLASS_ABSENT` | 入口点类 dev.architectury.init.fabric.ArchitecturyClient::init 在制品中不存在（dev/architectury/init/fabric/ArchitecturyClient::init.class） |
| `cloth-config-15.0.140-fabric.jar` | `33894e95da3af590` | fabric | `ENTRYPOINT_CLASS_ABSENT` | 入口点类 me.shedaniel.autoconfig.example.ExampleInits::exampleCommonInit 在制品中不存在（me/shedaniel/autoconfig/example/ExampleInits::example |
| `entity_texture_features-7.2.7-1.21-fabric.jar` | `c03bfc500223543f` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 20 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `entityculling-fabric-1.12.2-mc1.21.1.jar` | `6fb781713b49dfea` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 13 条，首条 custom @ fabric.mod.json#/custom |
| `fabric-api-0.116.18+1.21.1.jar` | `1cb46442dda6d3be` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 2 条，首条 jars @ fabric.mod.json#/jars |
| `fabric-language-kotlin-1.14.2+kotlin.2.4.21.jar` | `fbdbf5286ab9d65f` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 2 条，首条 jars @ fabric.mod.json#/jars |
| `ferritecore-7.0.3-fabric.jar` | `98c3ab1d5aab8f14` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 10 条，首条 mixinConfig.plugin (ferritecore.blockstatecache.mixin.json) @ ferritecore.blockstatecache.mixin.json#/plugin |
| `iris-fabric-1.8.14-beta.1+mc1.21.1.jar` | `0ceb694040b4628b` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 41 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `lithium-fabric-0.15.4+mc1.21.1.jar` | `92329d98c57f5a22` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 23 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `modmenu-11.0.5.jar` | `afa55fe4e7c48560` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 3 条，首条 custom @ fabric.mod.json#/custom |
| `sodium-extra-fabric-0.9.6-beta.1+mc1.21.1.jar` | `cb11794fac82a0de` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 34 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `sodium-fabric-0.8.14-beta.2+mc1.21.1.jar` | `16f150585f324b59` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 24 条，首条 accessWidener @ fabric.mod.json#/accessWidener |
| `xaerominimap-fabric-1.21.1-26.6.0.jar` | `86bdc4282a73ed55` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 7 条，首条 jars @ fabric.mod.json#/jars |
| `yet_another_config_lib_v3-3.8.2+1.21.1-fabric.jar` | `6ab420b7d1326fc9` | fabric | `UNMAPPED_DECLARATIONS` | 未映射 5 条，首条 accessWidener @ fabric.mod.json#/accessWidener |

## 附录 B：1.21.1 语料下载直链

与 `docs/real-mod-corpus.md` 登记的一致，按附录 A 的顺序重列，便于逐件核对文件与哈希。

- `ImmediatelyFast-NeoForge-1.6.15+1.21.1.jar` — https://cdn.modrinth.com/data/5ZwdcRci/versions/EJzmEPZV/ImmediatelyFast-NeoForge-1.6.15%2B1.21.1.jar
- `architectury-13.0.12-neoforge.jar` — https://cdn.modrinth.com/data/lhGA9TYQ/versions/xGfBrBzj/architectury-13.0.12-neoforge.jar
- `cloth-config-15.0.140-neoforge.jar` — https://cdn.modrinth.com/data/9s6osm5g/versions/izKINKFg/cloth-config-15.0.140-neoforge.jar
- `entity_model_features-3.3.12-1.21-neoforge.jar` — https://cdn.modrinth.com/data/4I1XuqiY/versions/197m3VoU/entity_model_features-3.3.12-1.21-neoforge.jar
- `entity_texture_features-7.2.7-1.21-neoforge.jar` — https://cdn.modrinth.com/data/BVzZfTc1/versions/1DVPB3a4/entity_texture_features-7.2.7-1.21-neoforge.jar
- `entityculling-neoforge-1.12.2-mc1.21.1.jar` — https://cdn.modrinth.com/data/NNAgCjsB/versions/8uamSG2K/entityculling-neoforge-1.12.2-mc1.21.1.jar
- `ferritecore-7.0.3-neoforge.jar` — https://cdn.modrinth.com/data/uXXizFIs/versions/x7kQWVju/ferritecore-7.0.3-neoforge.jar
- `iris-neoforge-1.8.14-beta.1+mc1.21.1.jar` — https://cdn.modrinth.com/data/YL57xq9U/versions/KduFYu4t/iris-neoforge-1.8.14-beta.1%2Bmc1.21.1.jar
- `lithium-neoforge-0.15.4+mc1.21.1.jar` — https://cdn.modrinth.com/data/gvQqBUqZ/versions/DDUrRVCA/lithium-neoforge-0.15.4%2Bmc1.21.1.jar
- `sodium-extra-neoforge-0.9.6-beta.1+mc1.21.1.jar` — https://cdn.modrinth.com/data/PtjYWJkn/versions/lNarSEh0/sodium-extra-neoforge-0.9.6-beta.1%2Bmc1.21.1.jar
- `sodium-neoforge-0.8.14-beta.2+mc1.21.1.jar` — https://cdn.modrinth.com/data/AANobbMI/versions/bTgVRS6I/sodium-neoforge-0.8.14-beta.2%2Bmc1.21.1.jar
- `veinminer-neoforge-2.14.0+1.21.1.jar` — https://cdn.modrinth.com/data/OhduvhIc/versions/KXXinkMl/veinminer-neoforge-2.14.0%2B1.21.1.jar
- `xaerominimap-neoforge-1.21.1-26.6.0.jar` — https://cdn.modrinth.com/data/1bokaNcj/versions/irjR7dHk/xaerominimap-neoforge-1.21.1-26.6.0.jar
- `xaeroworldmap-neoforge-1.21.1-1.47.0.jar` — https://cdn.modrinth.com/data/NcUtCpym/versions/SnQ4SoDe/xaeroworldmap-neoforge-1.21.1-1.47.0.jar
- `yet_another_config_lib_v3-3.8.2+1.21.1-neoforge.jar` — https://cdn.modrinth.com/data/1eAoo2KR/versions/7TVdVtxF/yet_another_config_lib_v3-3.8.2%2B1.21.1-neoforge.jar
- `ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar` — https://cdn.modrinth.com/data/ohNO6lps/versions/uz2Elwpw/ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar
- `ImmediatelyFast-Forge-1.6.15+1.21.1.jar` — https://cdn.modrinth.com/data/5ZwdcRci/versions/WwLdDmNa/ImmediatelyFast-Forge-1.6.15%2B1.21.1.jar
- `cloth-config-15.0.140-forge.jar` — https://cdn.modrinth.com/data/9s6osm5g/versions/XMYFN6Zc/cloth-config-15.0.140-forge.jar
- `collective-1.21.1-8.88.jar` — https://cdn.modrinth.com/data/e0M1UDsY/versions/MOZ0Ulou/collective-1.21.1-8.88.jar
- `dynamic-fps-3.11.4+minecraft-1.21.0-forge.jar` — https://cdn.modrinth.com/data/LQ3K71Q1/versions/ImqRkFSf/dynamic-fps-3.11.4%2Bminecraft-1.21.0-forge.jar
- `entity_model_features-3.3.12-1.21-forge.jar` — https://cdn.modrinth.com/data/4I1XuqiY/versions/MhkC67xn/entity_model_features-3.3.12-1.21-forge.jar
- `entity_texture_features-7.2.7-1.21-forge.jar` — https://cdn.modrinth.com/data/BVzZfTc1/versions/UBs5bX42/entity_texture_features-7.2.7-1.21-forge.jar
- `entityculling-forge-1.12.2-mc1.21.1.jar` — https://cdn.modrinth.com/data/NNAgCjsB/versions/OVcrvAda/entityculling-forge-1.12.2-mc1.21.1.jar
- `geckolib-forge-1.21.1-4.9.5.jar` — https://cdn.modrinth.com/data/8BmcQJ2H/versions/4aL0ZhTR/geckolib-forge-1.21.1-4.9.5.jar
- `jei-1.21.1-forge-19.76.1.483.jar` — https://cdn.modrinth.com/data/u6dRKJwZ/versions/pVWhnCgS/jei-1.21.1-forge-19.76.1.483.jar
- `notenoughanimations-forge-1.12.7-mc1.21.1.jar` — https://cdn.modrinth.com/data/MPCX6s5C/versions/IzLYaaDA/notenoughanimations-forge-1.12.7-mc1.21.1.jar
- `skinlayers3d-forge-1.11.4-mc1.21.1.jar` — https://cdn.modrinth.com/data/zV5r3pPn/versions/iy1HJPtp/skinlayers3d-forge-1.11.4-mc1.21.1.jar
- `voicechat-forge-1.21.1-2.6.27.jar` — https://cdn.modrinth.com/data/9eGKb6K1/versions/GJpYKdHk/voicechat-forge-1.21.1-2.6.27.jar
- `xaerominimap-forge-1.21.1-26.6.0.jar` — https://cdn.modrinth.com/data/1bokaNcj/versions/T0KItvO6/xaerominimap-forge-1.21.1-26.6.0.jar
- `xaeroworldmap-forge-1.21.1-1.47.0.jar` — https://cdn.modrinth.com/data/NcUtCpym/versions/AhZBnxuY/xaeroworldmap-forge-1.21.1-1.47.0.jar
- `ImmediatelyFast-Fabric-1.6.15+1.21.1.jar` — https://cdn.modrinth.com/data/5ZwdcRci/versions/aLnBqxFW/ImmediatelyFast-Fabric-1.6.15%2B1.21.1.jar
- `architectury-13.0.12-fabric.jar` — https://cdn.modrinth.com/data/lhGA9TYQ/versions/WklfM1A0/architectury-13.0.12-fabric.jar
- `cloth-config-15.0.140-fabric.jar` — https://cdn.modrinth.com/data/9s6osm5g/versions/HpMb5wGb/cloth-config-15.0.140-fabric.jar
- `entity_texture_features-7.2.7-1.21-fabric.jar` — https://cdn.modrinth.com/data/BVzZfTc1/versions/AMUABkxD/entity_texture_features-7.2.7-1.21-fabric.jar
- `entityculling-fabric-1.12.2-mc1.21.1.jar` — https://cdn.modrinth.com/data/NNAgCjsB/versions/sbniofKw/entityculling-fabric-1.12.2-mc1.21.1.jar
- `fabric-api-0.116.18+1.21.1.jar` — https://cdn.modrinth.com/data/P7dR8mSH/versions/5SwzqWUu/fabric-api-0.116.18%2B1.21.1.jar
- `fabric-language-kotlin-1.14.2+kotlin.2.4.21.jar` — https://cdn.modrinth.com/data/Ha28R6CL/versions/SKW1BTL3/fabric-language-kotlin-1.14.2%2Bkotlin.2.4.21.jar
- `ferritecore-7.0.3-fabric.jar` — https://cdn.modrinth.com/data/uXXizFIs/versions/sOzRw3CG/ferritecore-7.0.3-fabric.jar
- `iris-fabric-1.8.14-beta.1+mc1.21.1.jar` — https://cdn.modrinth.com/data/YL57xq9U/versions/bAo1Qhte/iris-fabric-1.8.14-beta.1%2Bmc1.21.1.jar
- `lithium-fabric-0.15.4+mc1.21.1.jar` — https://cdn.modrinth.com/data/gvQqBUqZ/versions/N08Z8wog/lithium-fabric-0.15.4%2Bmc1.21.1.jar
- `modmenu-11.0.5.jar` — https://cdn.modrinth.com/data/mOgUt4GM/versions/6lgOkclV/modmenu-11.0.5.jar
- `sodium-extra-fabric-0.9.6-beta.1+mc1.21.1.jar` — https://cdn.modrinth.com/data/PtjYWJkn/versions/F1bh5wGE/sodium-extra-fabric-0.9.6-beta.1%2Bmc1.21.1.jar
- `sodium-fabric-0.8.14-beta.2+mc1.21.1.jar` — https://cdn.modrinth.com/data/AANobbMI/versions/S7r4WOXY/sodium-fabric-0.8.14-beta.2%2Bmc1.21.1.jar
- `xaerominimap-fabric-1.21.1-26.6.0.jar` — https://cdn.modrinth.com/data/1bokaNcj/versions/W4dcLcUs/xaerominimap-fabric-1.21.1-26.6.0.jar
- `yet_another_config_lib_v3-3.8.2+1.21.1-fabric.jar` — https://cdn.modrinth.com/data/1eAoo2KR/versions/o3cDn8Vp/yet_another_config_lib_v3-3.8.2%2B1.21.1-fabric.jar

## 附录 C：确定性

同一批 45 件（主表）连跑两次，`audit45.jsonl` 与重跑结果逐字节相同（`diff` 无输出）；
1.21.1 那批同样逐字节相同。
