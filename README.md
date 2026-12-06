# Unimute

Unimute 是一款独立实现的 Minecraft 模组加载器。它不去启动 Fabric、Forge 或 NeoForge，而是把这三家的**制品当成输入格式**读进来，翻译成统一的中间表示 UMIR，再由自己的宿主类加载器执行。

由此有三条定义，不是实现细节：

- **三种上游加载器都只是输入格式。** Unimute 读的是它们的描述符（`fabric.mod.json`、`META-INF/mods.toml`、`META-INF/neoforge.mods.toml`）；它们的 jar 只当参考数据用（描述符、API 签名、映射表）。**运行期 classpath 上没有任何上游加载器的 jar**，启动入口也不是它们的（选中 Forge `BootstrapLauncher` 或 Fabric `KnotClient` 一律拒绝，给码 `BOOT_LOADER_PROFILE_REFUSED`）。
- **门面由 Unimute 作答。** 启动画面、窗口标题、模组列表、日志品牌都是 Unimute 的。看到 Forge 的加载动画、Forge 的模组屏或 Fabric 的 knot 启动器，按缺陷处理。
- **加载器身份查询由 Unimute 回答。** `Platform.isForge()`、`FabricLoader.getModContainer()`、`Loader.isModLoaded()` 这类调用，按模组的**来源格式**作答（Forge 制品答 Forge、Fabric 制品答 Fabric），因为模组会照自己的代码路径分支。这是 Unimute 提供的兼容垫片，不是把判断权交回上游。

上游加载器定义的类型（`net.fabricmc.api.ModInitializer`、`net.minecraftforge.eventbus.api.Event`、`org.spongepowered.asm.mixin.injection.callback.CallbackInfo` 等）由 Unimute 在 `src/main/java/net/fabricmc/**`、`net/minecraftforge/**`、`org/spongepowered/**`、`org/apache/logging/**` 下自己实现，因为模组字节码的描述符里带着它们。垫片按上游语义实现，不按「能加载就行」。

## 支持的三种输入格式

一个制品按哪种格式装载，由它带哪份描述符决定；一个 jar 可以同时带多份（真实语料 45 件里 4 件如此），判完主描述符，其余只读作佐证。

| 输入格式 | 描述符 | Unimute 答的加载器身份 |
| --- | --- | --- |
| Fabric | `fabric.mod.json` | `fabricloader` 0.15.11（0.15.x 线）；Fabric API 0.92.2+1.20.1（0.92.x 线） |
| Forge | `META-INF/mods.toml` | `forge` 47.4.28（47.x 线） |
| NeoForge | `META-INF/neoforge.mods.toml` | `neoforge` 47.1.0（47.1.x 线） |

**这些数字只有一个来源：[`contracts/version-identity.json`](contracts/version-identity.json)。** 版本区间求值取它，`Platform#getVersion()` / `Loader#getVersion()` 这类垫片也取它——两处各写一份号，迟早会出现「身份答 47.4.28、区间按另一个号比」的错配。本 README 只引用，不复制判据和取值依据；要改版本改那一份。

两点要照实说：

- `neoforge` 的 47.1.0 表示 1.20.1 一代的 NeoForge（那时它仍以 `net.neoforged:forge` 发布、沿用 Forge 编号），但**没有用真实的 1.20.1 NeoForge 客户端 jar 验证过**，文件里 basis 一栏写着这条限制。
- 表里的号是**身份回答**，不是 API 承诺。`fabric` 那一行尤其如此：模组真去调 Fabric API 的类时，缺的是垫片，不是版本号。

## 目标版本与跨版本设计

当前只做 **Minecraft 1.20.1**。宿主索引、mojmap 投影、库清单与进档那次启动都以这版为准。

跨版本的设计是「版本是数据，不是分支」：一张**版本档案**（[`src/main/java/dev/unimute/preflight/host/MappingProfile.java`](src/main/java/dev/unimute/preflight/host/MappingProfile.java)）用固定的一组键描述一个 MC 版本——制品侧命名空间（按格式区分，不是按版本）、运行期命名空间、重映射是 `required` 还是 `identity`、客户端映射表按规范该有还是没有、映射表来源、加载器编号到 MC 版本的对照。运行期按客户端版本选档案，于是新增一个 Minecraft 版本是加一份档案，不是 fork 一条分支。`contracts/version-identity.json` 的 `minecraftVersions` 已登记两行：`1.20.1`（`basis=measured`）与 `26.1`（`basis=unverified`；自 26.1 起客户端不再混淆，那一版用 identity 映射表达成普通档案，不需要特例分支）。

现状与计划分开讲：今天产品路径上只有 `MappingProfile.minecraft1201()` 一份档案，「按运行期检测到的客户端版本选档案」是**计划**。1.21.1 与 26.x 都是**计划**，不给日期承诺；1.21.1 的编号在 `versionLines` 里已从真实启动器档案抄下（`forge 52.1.20`、`fabricloader 0.20.1`），但没有任何 1.21.1 产物跑过。

## 当前状态

能做的：

- 读取并转换真实 1.20.1 制品。按 [`docs/known-gaps.md`](docs/known-gaps.md)：45 件真实语料里 **44 件转换零缺口**，剩 1 件（`touhoulittlemaid-1.5.3-forge`）有 10 条缺口，其中 9 条是 SRG 成员名没投影到选择器上。按本项目口径，缺口件记 `REFUSED`（加载器自身的债），不算通过。
- **编译**：构建是否通过只认 [Actions](https://github.com/gongchanwangzilin/unimute/actions) 上 `main` 最近一次运行的结果；本文件不记「当前通过」。按 sha 记录的历史只说明那一次，不代表今天。

不能做的、或没有证据的：

- **端到端游戏内验证尚未成立。** [`KNOWN-ISSUES.md`](KNOWN-ISSUES.md) 第 1、2 条：用自己的类加载器启动 1.20.1 能走到世界生成、存档与玩家进档，随后在渲染初始化崩（`AbstractMethodError: Receiver class net.minecraft.class_1059 …`，接口名没有传播到实现类）；整合树头上还有一条更早的方块注册期 `NoSuchMethodError`（`class_2680` 的 `Codec` 方法）。所以本仓库现在**没有可玩版本**，也不声称稳定。
- **模组入口点执行未证明。** 当前发行件日志里只有 `entrypoints deferred pending=1`，没有 `entrypoint reached`。
- **注入生效性没有运行证据。** 五类原版注解（`@Inject` / `@Redirect` / `@ModifyArg` / `@ModifyVariable` / `@Overwrite`）的解析与落点生成在 `inject/**`，但「字节码真的被改写并在游戏里生效」还没有实测结论；MixinExtras 注入族与参数/常量改写按能力缺口记账（码见 `docs/known-gaps.md`）。
- **渲染组（Sodium / Iris / Embeddium / Oculus）、机械动力（Create）、车万女仆都还没有单独跑过。**
- **静态检查与测试的现状不在本文件记数，去 CI 看。** 这个仓库当前状态的权威是 [Actions](https://github.com/gongchanwangzilin/unimute/actions) 上最近一次运行，本文件只写怎么读它。红的运行这样读：`compileJava compileTestJava staticCheck` 失败即挡路。静态检查的豁免只有两类——带条款与理由的 `@ExplicitAbstain`；以及 [`src/main/java/dev/unimute/check/RuleScanner.java`](src/main/java/dev/unimute/check/RuleScanner.java) 对上游包名前缀垫片（`org/spongepowered/`、`net/fabricmc/`、`net/minecraftforge/`、`org/apache/logging/`、`cpw/mods/`）的 SC002–SC004 范围豁免，且这条豁免还有一个前提：该文件必须带一行 `upstream:` javadoc，没有这行照旧报——那说明它不是「按上游语义返回 null」而是「没看就返回了 null」。其余 finding 一律算红。`test` 步骤带 `if: always()`，静态检查红了照样跑，所以测试结果要单独读：依赖真实制品语料的用例逐条走 JUnit assumption，CI 不设 `UNIMUTE_REAL_MODS_STRICT` 时它们显示为 skipped。要注意 `UNIMUTE_REAL_MODS_STRICT=1` 在测试里是**两套实现**，不能一句概括：`convert/RealArtifactTest` 的 `requireCorpus` 在该模式下走 `assertTrue`，语料缺失就是真失败；`host/RealArtifactTraceTest` 走的是 `Assumptions.assumeTrue`，同样缺失只记 skipped。所以看到 skipped 既不能一律当「没跑」，也不能一律当「严格模式会拦住」。skipped 不等于 passed。按 sha 标注的历史测试数记在 [`KNOWN-ISSUES.md`](KNOWN-ISSUES.md)：发行基线 `e77400e1` 上 1108 tests / 91 failed、整合树头 `2b1ad550` 上 1212 / 101。

## 构建与检查

**CI 是唯一的构建。** [`.github/workflows/ci.yml`](.github/workflows/ci.yml) 跑在 GitHub 的 runner 上（`ubuntu-latest`，Temurin JDK 21），它在 `main` 的推送与指向 `main` 的 PR 上触发。它跑的就是下面两条，逐字：

```bash
./gradlew --no-daemon --max-workers=2 \
  -Dorg.gradle.jvmargs="-Xmx1500m -XX:MaxMetaspaceSize=512m" \
  compileJava compileTestJava staticCheck
```

```bash
./gradlew --no-daemon --max-workers=2 \
  -Dorg.gradle.jvmargs="-Xmx1500m -XX:MaxMetaspaceSize=512m" \
  test --continue
```

第二条带 `if: always()`：静态检查红了测试照样跑，否则得到的信号是「没跑」而不是「跑红了」。构建产物（`build/classes`、`build/resources`、`build/libs`）以 `unimute-build-<sha>` 的名字上传，保留 7 天，摘要里给出了取回命令：

```bash
gh run download <run_id> -n unimute-build-<sha>
```

**低内存机器上不支持本地构建。** 16 GB 物理内存、约 4.3 GB 分页文件的机器上，多开 gradle 会以 `Native memory allocation (malloc) failed … Chunk::new`、`daemon disappeared unexpectedly` 或 `os::commit_memory … DOS error 1455` 收场——那是提交额与句柄耗尽，不是代码红，重试只会更糟。这类机器请推分支、看 CI。另外两条容易踩的：`./gradlew jar` 出的是薄 jar，直接启动会缺依赖；发行用的入口 jar 由 `bash scripts/entry-jar.sh` 打（`dist/unimute-boot-0.1.0.jar`），它在打包前自己调 `scripts/build-gate.sh` 检查本机是否有一次成功的构建，检查不过以退出码 5 拒绝——所以打入口 jar 必须先真的构建成功。入口 jar 随包的是 **jackson 与 asm**（这两样由加载器随包提供、Minecraft 一侧没有）；`com.electronwill.night-config` **刻意不随包**——Forge 模组用到的那些配置类型运行期由 Minecraft 一侧提供，加载器只在编译期用 `compileOnly` 引用签名，打进产物就是同一个类的两份定义，而那种错误只在玩家机器上显形。`scripts/runtime-libs.sh` 见到 nightconfig 落进打包集合会直接拒绝打包，那不是漏了它。

## 架构

五个包，一条链：

| 阶段 | 路径 | 做什么 |
| --- | --- | --- |
| 中间表示 | [`src/main/java/dev/unimute/ir/UmIr.java`](src/main/java/dev/unimute/ir/UmIr.java) | 三类制品翻译成的统一形状：模组元数据、依赖、入口点、注入声明、能力缺口。 |
| convert | [`src/main/java/dev/unimute/convert/**`](src/main/java/dev/unimute/convert) | Fabric / Forge / NeoForge 制品 → UMIR。`FabricConverter`、`ForgeConverter`、`NeoForgeConverter` 各自读自己的描述符，成员命名空间与 refmap 在此归位。 |
| preflight | [`src/main/java/dev/unimute/preflight/**`](src/main/java/dev/unimute/preflight) | 宿主索引与注入目标解析：`host/` 建类与成员的索引、`selector/` 解析选择器，`MixinPreflight` 与 `InjectionTargetRegistry` 把目标落到具体类与成员。 |
| inject | [`src/main/java/dev/unimute/inject/**`](src/main/java/dev/unimute/inject) | Mixin 等价的字节码变换：注解解析、注入点定位、改写并校验（`InjectionEngine`）。 |
| host | [`src/main/java/dev/unimute/host/**`](src/main/java/dev/unimute/host) | 类加载（`HostClassLoader`）、注册表（`HostRegistry`）、事件（`HostEvents`）、入口点执行，以及 `InjectionWiring` 这条装配入口。 |
| boot | [`src/main/java/dev/unimute/boot/**`](src/main/java/dev/unimute/boot) | 启动链：`UnimuteEntry`、`LaunchPlan`、`launcher/`、启动界面 `ui/`、卡死现场 `watchdog/`。 |

## 运行

```bash
java -Dunimute.mappings=<官方→intermediary 的 Tiny v2 映射文件> \
     -Dunimute.srgMapping=<TSRG2 表，或 mojmap→srg 的 Tiny v2 表> \
     -jar dist/unimute-boot-0.1.0.jar [原版启动参数]
```

- `-Dunimute.mappings` 必填，缺省以 `MAPPINGS_ABSENT` 拒绝：没有映射表就无法把 intermediary 名解析成官方名。
- `-Dunimute.srgMapping` 是模组字节的命名空间投影表（Forge 制品字节里是 mojmap 类名 + SRG 成员名，宿主只认 intermediary）。**它取一个路径**，认两种形态：`tsrg2` 表头的 TSRG2 表；或一份 mojmap→srg 的 Tiny v2 表，同目录下必须同时有配套的 `srg-intermediary-*.tiny`（两表合成链，先 mojmap→srg、后 srg→intermediary）。不设这个属性时按序回退：环境变量 `UNIMUTE_SRG_MAPPING` → `libs/srg_to_official_1.20.1.tsrg` → Forge 的 gradle 缓存 → classpath 上随包的两表合成链（`META-INF/unimute/maps/`，开发目录形态下取 `libs/maps/`）。全都取不到时，引用官方名的制品逐条记 `MOD_MAPPINGS_ABSENT` 缺口、默认继续加载（`--strict` 下中止），不是整件拒绝。
- 客户端 jar 与库清单由**外部启动器**按原版启动参数提供（它们不在入口 jar 里），模组放在游戏目录的 `mods/` 下；游戏本身始终由 Unimute 的入口类起，不由任何上游加载器起。
- 契约文件（`contracts/clauses.json`、`contracts/version-identity.json`）随 jar 发布，读法是类路径优先；日志里的 `loader-identity source=classpath:…` 是它生效的证据，出现 `source=repo:` 说明还在靠开发机兜底。

退出码：`0` 计划、`1` 拒绝、`2` 参数错、`3` 加载器崩溃、`5` 打包闸门拒绝、`90` 看门狗主动停机。判决行在 **stdout**（`PASS` / `REFUSED` 及其下的逐条 `refusal`）；**「没有判决行」是没跑起来，不是被拒绝**。`exit=1` 同时是「拒绝」与「JVM 未捕获崩溃」的默认码，判读必须三项同看：退出码、判决行、有没有 `Exception in thread "main"`。

启动期有一只看门狗（[`src/main/java/dev/unimute/boot/watchdog/`](src/main/java/dev/unimute/boot/watchdog)），把「卡住了」变成一份能读的现场：`<gameDir>/unimute-watchdog.log` 记阶段心跳，超时或堆占用连续 10s 超 85% 时写 `unimute-watchdog-dump-<epoch>.txt`（线程栈 + 阶段 + 日志尾）并退出 90。

## 已知边界

冲突类问题（模组 id 重名、注册项重名、依赖冲突）显式拒绝并停止，不做「先到者胜」或软化降级。能力缺口（加载器尚未实现的注解、声明、配置键）是**加载器自身的债**：默认带缺口继续加载，启动摘要里逐条写「本次放弃了什么」，`gaps>0` 的制品在通过率里不算通过。

威胁模型只覆盖两类：恶意/畸形模组输入必须显式拒绝 + 有码 + 不崩溃；正常模组不许误判。需要修改加载器本地 jar、伪造构建环境才能触发的形态不在范围内，只登记边界。

## 文档

- [`KNOWN-ISSUES.md`](KNOWN-ISSUES.md) —— 发行件当前真实的边界，每条写了挡在哪、影响谁、证据在哪。读状态先读这份。
- [`docs/known-gaps.md`](docs/known-gaps.md) —— 能力缺口按码分类的台账与消解条件。
- [`docs/ir-spec-v1.md`](docs/ir-spec-v1.md) —— UMIR 的形状。
- [`docs/host-index.md`](docs/host-index.md)、[`docs/preflight-resolution.md`](docs/preflight-resolution.md) —— 宿主索引与注入目标解析的判据。
- [`docs/refusal-tally-rules.md`](docs/refusal-tally-rules.md) —— 拒绝与统计口径（判决、归因、两栏分账）。
- [`docs/static-check-rules.md`](docs/static-check-rules.md) —— 静态检查规则 SC001–SC009 各自在防什么。
- [`docs/neo-forge-capabilities.md`](docs/neo-forge-capabilities.md) —— 三族 API 面的能力对照。
- [`docs/launcher-pcl2.md`](docs/launcher-pcl2.md) —— 启动器接入。
- [`AGENTS.md`](AGENTS.md) —— 工程纪律：写权限边界、判据优先、什么算回归。

## 许可证

Apache-2.0，见 [`LICENSE`](LICENSE)。
