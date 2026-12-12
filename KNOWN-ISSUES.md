# 已知缺口（0.1.0）

这份清单是**发行件当前真实的边界**，不是免责声明。每一条都写了它挡在哪、影响谁、证据在哪。

## 一、会让游戏起不来的（最高优先，下一批必修）

### 1. 渲染路径的接口方法未落到实现类（发行基线 `e77400e1` 上必现）

用自己的类加载器启动 1.20.1 能走到**世界生成、存档与玩家进档**，随后在渲染初始化崩：

```
java.lang.AbstractMethodError: Receiver class net.minecraft.class_1059 does not define or
inherit an implementation of the resolved method 'abstract void method_4622()'
of interface net.minecraft.class_1061
  at class_1060.method_4622 <- class_310.method_1574 <- net.minecraft.client.main.Main.main
```

成因已定位：映射表里有 `fux(class_1061).e()V → method_4622` 这一行，但**没有** `fuu(class_1059).e()V` 这一行——接口名必须被传播到实现类上。修复在下一批次。

### 2. 方块注册期的成员名不一致（整合树头 `2b1ad550` 上必现，发行基线不含）

```
java.lang.NoSuchMethodError: 'com.mojang.serialization.Codec net.minecraft.class_2680.a(
    com.mojang.serialization.Codec, java.util.function.Function)'
  at class_2680.<clinit> <- class_2689.method_28484 <- class_2248.<init> <- class_2246.<clinit>
```

崩在方块注册期，**比第 1 条更早**。成因方向：继承链解析把声明处改对了名字，而调用点的 owner 是子类、没有按同一规则改，于是声明与调用各用一套名字。**所以 0.1.0 的发行件按 `e77400e1` 打包，不含带这个回归的提交。**

### 3. 启动参数缺失时给的是栈而不是码（发行件实测，观感问题）

**不带 `--gameDir` 直接跑发行件**会看到原始栈 `InvalidPathException: Illegal char '<' at index 0: <absent>`，而不是一行「缺参数 + 码」。原因是 `<absent>` 这个占位串被直接喂给 `Path.of`，而那次取值在 `try` 之外。

正常启动器一定会传 `--gameDir`，所以不影响实际使用；但首次手动试跑的人会撞上。正确形态是 `REFUSED / USAGE` 一行带码。已知，下一批修。

### 3b. 「构建红了也照样打入口 jar」（2026-11-30 实测，闸门已生效）

`scripts/unimute-build.sh` **即使 gradle 红了也返回 0**（它只 tail 输出、不看退出码），所以 `build && entry-jar` 的 `&&` 挡不住坏构建。实测那一轮 `staticCheck` 因 SC003 失败，`entry-jar.sh` 照旧重打，`dist/` 里那只 jar 的 sha 从 `02c58257…` 变成 `01ff844e…`——半编译字节被封进发行件，而产物看起来完全正常。

修法（`scripts/build-gate.sh`，由 `entry-jar.sh` 在打包前自己调用，不依赖调用方）：`build/.unimute-build-ok` 存在、含可读 `finished=<epoch 秒>`、且不早于 `build/classes` 里最新 `.class`；缺任一条件退出码 **5** 并带码 `[BUILD_NOT_VERIFIED]` / `[BUILD_MARKER_INVALID]` / `[BUILD_STALE]`。

**已知边界**：这道闸门只保证「不再产出新的坏件」，**不负责清理已经存在的旧件**。`dist/` 里在闸门生效之前打出来的 jar 仍然要自己重打或删掉——它们与坏件在字节上无从区分。

### 4. `scripts/entry-jar.sh` 会**静默**少打依赖，入口 jar 不是自包含的（发行前必看）

实测（`ced568c3` 上打包、当场跑）：

```
$ bash scripts/entry-jar.sh
入口 jar 依赖清单：asm.core=9.11.1 ... bundled=com.fasterxml.jackson.core:jackson-databind:2.23.0,...
$ unzip -l dist/unimute-boot-0.1.0.jar | grep -ci jackson
0
$ java -jar dist/unimute-boot-0.1.0.jar --selfCheck
Exception in thread "main" java.lang.NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper
	at dev.unimute.boot.ui.SplashMods.read(SplashMods.java:104)
```

**特性清单里写着 `bundled=…jackson…`，jar 里一个 jackson 类都没有。** 成因在解包那一行：`unzip -o -q "$jar" -d "$STAGE" 2>/dev/null || true` —— 解包失败被 `|| true` 吞掉，而写清单的那一步照旧把坐标写进去。于是「宣称打包了」与「真的打包了」之间没有任何判据。

规矩（下一批修）：解包那一步**不许 `|| true`**；打包完成后要**验证**清单里每个坐标在 jar 里至少有一个类，验证不过就失败退出。当前规避：把 jackson 三个包与 asm 三个包放进 `-cp` 一起启动。

## 二、模组转换/装载侧

- **45 件真实语料里 44 件转换零缺口**；剩 1 件（`touhoulittlemaid-1.5.3-forge+mc1.20.1.jar`）有 10 条缺口：1 条 `MIXIN_PLUGIN_UNSUPPORTED` + 9 条 SRG 命名空间的成员选择器。按本项目口径，缺口件记 **REFUSED**（加载器自身的债），不算通过。
- **入口点执行未证明**：启动日志里只有 `entrypoints deferred pending=1`，没有 `entrypoints failed mod=… code=…`，也没有 `entrypoint reached`。也就是说「模组入口点被调用了」这件事在当前发行件上**没有正面证据**。
- **渲染类模组（Sodium / Iris / Embeddium / Oculus）完全未验证**，不声称可用。
- **`net.fabricmc` / `net.minecraftforge` / `org.spongepowered` 兼容垫片只覆盖到语料引用到的成员面**，未引用的上游成员按上游语义补齐但未逐一实测。

## 三、工具链与交付形态

- 发行件是**自包含入口 jar**（`dist/unimute-boot-0.1.0.jar`），**不含**客户端 jar、库清单与 Tiny v2 映射——这三样必须由启动器通过 `-Dunimute.mappings`、`-Dunimute.repoRoot` 提供。缺任意一项会带码拒绝，不会静默降级。
- `scripts/entry-jar.sh` **要求本机 Gradle 缓存存在**，缓存缺件时直接失败，不降级。
- 全量测试在发行基线 `e77400e1` 上是 **1108 tests / 91 failed**，在整合树头 `2b1ad550` 上是 **1212 / 101**。红的部分按归属层登记，不是「已修复」。

## 四、不在范围内（写清边界，不修）

需要修改加载器本地 `.jar`、伪造内部构建环境、或删除校验器调用才能触发的形态，一律不在威胁模型内，只在此处登记边界。

## 五、跨层期望漂移台账（2026-11-29，三棵树实测，非自述）

这一栏存在的理由：层线程各自报「本层绿」，而整合树上一次合批能多出 95 条红。**「分支上的绿」在本项目里没有信息量**，所以每次合批都把三样数放在一起：条数、性质、归属层。

| 树 | sha | 全量结果 |
| --- | --- | --- |
| 基线（L4 分支的祖先） | `b42a4952` | 1306 tests / **60 failed** |
| 合批中（L5/L6/L3/L4 已入、冻结前） | `20d53d0d` | 1306 tests / **154 failed** |
| 整合头（含 L5 预编译屏 + 新编译桩 + 闸门清洁） | `a8abfd09` | 待重跑（本表在下一批更新） |

两栏读法（本仓库规矩）：**条数下降但性质变坏记回归**；同一形态从「加载器自身的债」翻成「模组缺陷」是最贵的一种。

差集 95 条按簇归属：

| 簇 | 用例数 | 性质 | 归谁 | 为什么过时 |
| --- | --- | --- | --- | --- |
| 构造器已承载 | 12（`ProductionPathCodesTest` 6、`MixinRefusalCodesTest` 3、`HostInjectionTargetTest` 2、`BareDescriptorIsNotConstructorTest` 1） | 口径变更（非缺陷） | `主` 改断言 | 旧断言记的是「构造器一律 `MIXIN_TARGET_SCOPE_UNSUPPORTED`」，该口径已被 L3 的构造器承载取代（53 条 initializer 目标从全部拒绝变成 RESOLVED 36 / 其余四档） |
| `@TempDir` 清理失败 | 12（`HostEntrypointTest` 7、`SeamEntrypointRegistrationTest` 3、`GameLandingTest` 2） | **产品缺陷（句柄泄漏）** | L5 | `JUnitException: Failed to close extension context`；Windows 上这意味着装配/渲染路径把 jar 或类目录开着没关。**不许改断言**——改断言等于把泄漏钉成规格 |
| 注入计划/变换 | 15（`InjectionPlanParserTest` 5、`InjectTransformTest` 3、`CoerceUnprovenHierarchyTest` 3、`InjectionEngineTest`、`CoerceReceiverTest`、`MergedReceiverTypeTest`、`SliceEndpoint*`、`Redirect*`） | 能力红（跨层） | L4 | 注入层改了 `@ModifyArg` 索引/`@At` shift/ordinal 越界与接收者类型强转的判据，旧断言仍按上一版拒绝码与「一律拒绝」的形状写 |
| 注册/事件/入口点 | 9（`RegistryBridgeWiringTest` 5、`RegistryAccountingTest` 2、`HostAdapterBindingTest` 2） | 能力红（跨层） | L5 | 注册桥接线与「认不出就记缺口」的判据变了；其中部分与上栏句柄泄漏同因 |
| 真实制品与索引 | 9（`RealArtifactTraceTest` 4、`RealHostIndexTest` 2、`ClassCoverageTest` 2、`HostIndexJarBuilderTest` 2 等，部分与基线共享） | 混合 | L2/L3 | 索引命名空间别名从 0 涨到 14824、构造器目标承载，改变了 trace 与覆盖度的期望值 |
| 码表与归因 | `CapabilityGapCodesTest` 2、`MixinRefusalCodesTest` 1（签名不一致档） | 加载器一侧的改动 | `主` | 描述符归因拆两档、L1 四个码补登记后清单要跟着改（已修） |
| 其它零星 | `IrSpecDocTest`、`UnsupportedShimBoundaryTest`、`LoadReportHandleTest`、`ModsButtonFailureTest`、`UpstreamMixinPresenceTest` 等各 1 | 待判定 | 逐条判 | 未到「能说清是哪层改动导致」的程度，按规矩记「未验证」，不写进能力缺口 |

规矩（沿用）：**「编译红」不许进本表**；能力红不许借本表长期豁免；每条要么在下一批被改断言钉住新行为，要么由归属层修产品，要么退回主导者重新派。

### 五之二、本轮新增的三笔在途账（2026-11-29，head `a492343d`）

| 项 | 形态 | 归谁 | 消解条件 |
| --- | --- | --- | --- |
| `MIXIN_WILDCARD_NOT_EXPANDED` **已登记、暂无产出点** | 审计器会记 `registered-only` | 登记在 `主`，产出点归 L3 | L3 把通配方向翻成「全部命中都注入」那一批，把 `JarInjectionTargetRegistry:812` 现在记的能力缺口换成这个码（那条现在是「加载器没做多值入口」，翻方向后是「调用方走错入口」）。过期未落即按能力红处理 |
| `InstanceEvidence` 两套契约在抢（**阻塞 `classification/sources` 合并**） | L2 版四级出处 + 判不出用 `UNKNOWN`；`6c621b1b` 版 `family` 可空 + 「只筛不造」 | UNIM-59 rebase，L2 对齐消费点 | 裁决已下：`family` 用 `Optional<LoaderClaims.Format>`（`null` 与「忘了填」在字节上分不开），保留四级 `Source`，「只筛不造」照旧；任何消费点不许 `orElse(FABRIC)`／`orElse(FORGE)`，缺席必须走「证据不足」明确路径 |
| 裸名选择器两条冻结断言待翻 | `InjectionPlanParserTest#injectSelectorWithoutDescriptorIsRejected` 与 `JarInjectionTargetBareNameTest#bareNameWithTwoOverloadsIsRefusedListingEveryCandidate` | L4 改解析层，`主` 冻结 | 上游 `findRootTargets` 命中数到 `maxCount` 就 `break`、`Quantifier` 把 `max<0` 夹成 `1`、`MemberInfo` javadoc「无修饰选择器可匹配 {0,1}」——**无描述符多候选 = 取第一条、不报错**，加载器的「一律拒」是误杀面。两条并进同一次冻结，决策记录一起写 |

### 五之三、`FailureTrichotomyTest#loaderDefectWhenInjectionTargetIsMissing`（head `7d6d14ba` 上仍红）

| 项 | 内容 |
| --- | --- |
| 形态 | 断言期望 `REFUSED`（注入目标缺失构成加载器缺陷），实得 `Accepted` |
| 不是我这两笔引起的 | 这两笔只改判决聚合（`deriveDelivered`）与码表清单来源（`Refusals.declaredCodes()`），不改三分法归因 |
| 疑因 | L3 的宿主索引覆盖度提升后，原本「解析不到目标」的形态现在解析得到，于是不再构成拒绝 |
| 归谁 | L3 / L4 判：若目标现在真的能解析，这条用例的判据该翻（带决策记录）；若解析不到却不拒，那是缺陷 |
| 当前口径 | 记「未验证」，不当能力缺口，也不改断言 |
