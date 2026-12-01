# Unimute

一个 **Minecraft 1.20.1 的模组加载器**。它把 Fabric / Forge / NeoForge 三种格式的模组制品翻译成统一的中间表示（UMIR），再由自建的宿主类加载器执行。三种上游加载器在本项目里只是**输入格式**，任何一个都不是运行时主导：窗口标题、模组列表、日志品牌都由我们作答，Forge 的加载动画与 Fabric 的 knot 启动器都不参与。

## 现在能做什么

- 读取 Fabric（`fabric.mod.json`）、Forge / NeoForge（`META-INF/mods.toml`）制品并转换；
- 45 件真实 1.20.1 制品逐件读取与转换，**逐件结果与缺口条数记录在 `handoffs/unimute-corpus-1201/ledger.tsv`**；转换路径上的当前分布是 **41 件转换成功（其中 2 件零缺口）、4 件被拒**，拒绝码与缺口条数逐件可查（见「已知缺口」）；
- 用自己的宿主类加载器启动 Minecraft 1.20.1：到标题屏、12 类纹理图集生成、`+ Mods` 入口与 Mods 屏；启动画面上的状态字画在**原版加载层**里（不铺底、不画框、不换对象）；
- **模组入口点真的被执行**（日志里 `entrypoints ran=N`）——Fabric 制品与经 mojmap→intermediary 投影的 Forge 制品都验过；
- 应用模组声明的 Mixin 注入：五类注解（`@Inject` / `@Redirect` / `@ModifyArg` / `@ModifyVariable` / `@Overwrite`）的解析与落点生成，加上 5 条内建钩子 `APPLIED`。**优先级仲裁（`@Mixin(priority)` / `@Final`）尚未生效**：同一落点冲突现在是「保留一条 + 显式拒后来者」，不是按优先级排序。

## 构建

需要 **JDK 21**（`build.gradle` 是 `sourceCompatibility = 21` / `options.release = 21`）与一次联网 Gradle 同步（拉 jackson 与 asm）。

> 本机验证时用 Java 25 编、游戏跑在 Java 21 上。探针被这条取舍坑过一次：编译与运行不是同一个 JDK 时，`javap` 读出来的字节码版本与运行期预期会不一致。**发行与验收请统一用 21。**

```bash
./gradlew jar                  # 薄 jar：build/libs/unimute-*.jar —— 直接启动会缺依赖
bash scripts/entry-jar.sh      # 发行用入口 jar：dist/unimute-boot-0.1.0.jar
```

**打入口 jar 之前必须有一次真的成功的构建。** 理由不是洁癖：`scripts/unimute-build.sh` 即使 gradle 红了也返回 0（它只 tail 输出、不看 gradle 的退出码），所以命令行上的 `build && entry-jar` 的 `&&` **挡不住**——实测那一轮 `staticCheck` 因 SC003 失败，打包照旧跑了一遍，`dist/` 里那只 jar 的 sha 从 `02c58257…` 变成 `01ff844e…`，而那是一次「半编译字节被封进发行件」的产物，看起来完全正常。

闸门（`scripts/build-gate.sh`，由 `entry-jar.sh` 在打包前自己调用，不依赖调用方）查三条，缺任何一条都以退出码 **5** 拒绝并打码：

1. `build/.unimute-build-ok` 存在（成功构建后由 `scripts/build-mark-ok.sh` 写）；
2. 标记里有可读的 `finished=<epoch 秒>`（`[BUILD_MARKER_INVALID]`）；
3. `finished` 不早于 `build/classes` 里最新的 `.class`（`[BUILD_STALE]`，拒绝时两个时间戳原样打出来）。

没有标记是 `[BUILD_NOT_VERIFIED]`。**这条闸门只管「不再产出新的坏件」，不负责清理已经存在的旧件**——`dist/` 里以前留下的 jar 需要自己重打或删掉。

`entry-jar.sh` 会调 `scripts/runtime-libs.sh` 从 Gradle 缓存里取运行时库（jackson×3 与全部 `org.ow2.asm` 构件）打成一个自包含 jar，manifest 写死 `Main-Class: dev.unimute.boot.UnimuteEntry`。**它要求 Gradle 缓存存在**，缓存缺件时直接失败并点名，不降级。

`com.electronwill.night-config` **不在打包集合里**，这是刻意的：Forge 模组用到的那些配置类型由 Minecraft 那一侧在运行期提供，我们只在编译期以 `compileOnly` 引用它们的签名。把它一起打进入口 jar 会在运行期出现同一个类的两份定义，而那种错误在玩家机器上才显形。所以 `runtime-libs.sh` 见到 nightconfig 落进打包集合就拒绝打包，不是漏了它。

（别把这条读成「我们不随包任何库」——jackson 与 asm 是随包的，因为它们由我们提供、Minecraft 一侧没有。）

入口 jar 里**不含**客户端 jar、不含库清单、不含 Tiny v2 映射——这三样由启动器提供（见下）。

## 运行

```bash
java -Dunimute.mappings=<官方→intermediary 的 Tiny v2 映射文件> \
     -Dunimute.srgMapping=<srg→intermediary 表>;<mojmap→intermediary 表> \
     -Dunimute.repoRoot=<本仓库根> \
     -jar dist/unimute-boot-0.1.0.jar [原版启动参数]
```

- `-Dunimute.mappings` 必填：缺省会以 `MAPPINGS_ABSENT` 拒绝（没有映射表就无法把 intermediary 名解析成官方名，游戏类改不出来）；
- `-Dunimute.srgMapping`：**模组字节的命名空间投影表**（这是代码里真正被读的那个属性，`convert/SrgMapping` 用 `System.getProperty("unimute.srgMapping")` 取它）。Forge 制品字节里是 mojmap 类名 + SRG 成员名，而宿主只认 intermediary，不投影就 `NoClassDefFoundError`。缺失时对引用官方名的制品带码拒（`MOD_MAPPINGS_ABSENT`），不许带病加载。历史上文档写过 `-Dunimute.modMappings`，那个名字代码里从来没有读取点——**文档里的开关必须有产出点，否则它是注释**。
- **`-Dunimute.srgMapping` 必须给两张表，顺序是「先 srg→intermediary，后 mojmap→intermediary」**，
  Windows 用分号分隔。**少一张不是「效果差一点」**：Forge 制品的类名是 mojmap、成员名是 SRG，
  只喂 SRG 表时 `net.minecraft.*` 类名解析不出来，整批制品会在入口点阶段 `NoClassDefFoundError`。
  这是实测过的真事故：45 件那次 PASS 40 就是一次只喂了一张表的运行。同一参数名重复给出会**覆盖**而不是累加
  （L6 正在改成累加；落地前请一次给全）。
- 客户端 jar 由原版启动参数提供；模组放在游戏目录的 `mods/` 下；
- `-Dunimute.repoRoot` 只给开发形态用：运行期要读的 `contracts/clauses.json` 与 `contracts/version-identity.json`
  现在随入口 jar 发布（`processResources` 从 `contracts/` 复制进去，单一来源仍是那两份冻结文件），
  **读法是类路径优先**，日志里的 `loader-identity source=classpath:…` 就是它生效的证据。
  玩家机器上没有仓库根，`source=repo:` 出现即说明仍在靠开发机兜底。

### 看门狗（卡死时先看它）

启动期有一只看门狗（`boot/watchdog/Watchdog.java`），它只做一件事：**把「卡住了」变成一份能读的现场**。

```
<gameDir>/unimute-watchdog.log              阶段心跳，一行一个 stage=，最后一行就是卡住的位置
<gameDir>/unimute-watchdog-dump-<epoch>.txt 转储：全部线程栈 + 阶段 + registry.active + mods.constructed=N/M + 日志尾 100 行
默认预算：每段 max(20s, 类数 × 3s)，逐段算（不给总超时，否则只能说「启动超时」说不出「卡在 mod:items」）
内存刹车：堆占用连续 10s > 85% → 转储后退出 90（主动退出可诊断，让 OS swap 会整机卡死）
硬上限：-Dunimute.watchdog.deadlineSec=900 → 转储后退出 90
退出码 90 单列，不与 EXIT_REFUSED=1 / 崩溃 3 撞
```

默认值不是拍的：**逐段预算**是因为总超时只能告诉你「超了」，说不出「卡在哪个阶段」；
**内存刹车**是因为我们实测过一次 16 GB 机器被拖到整机无响应——那时操作系统在 swap，进程还「活着」，
而现场早就没救了。**退出码 90 的含义是「我们主动停机」，不是崩溃**，报表按这个读。

## 判定与报表

- 退出码：`0` 计划、`1` 拒绝、`2` 参数错、`3` 加载器崩溃、`5` 打包闸门拒绝（`scripts/build-gate.sh`）、
  **`90` 看门狗主动停机**（`Watchdog.EXIT_WATCHDOG`：阶段超时、内存刹车、硬上限三种都走它）。
  `90` 单列的理由：它是「我们主动退出、并留下了现场」的唯一外显信号，混进崩溃码会让「主动停机」看起来像「我们炸了」；
- 判决行在 **stdout**（`PASS` / `REFUSED` 及其下的逐条 `refusal`）；
- **「没有判决行」= 没跑起来，不是被拒绝**；`exit=1` 同时是拒绝与 JVM 崩溃，必须三项同看（退出码 + 判决行 + 有没有 `Exception in thread "main"`）；
- 每件制品的结论由同一个 `LoadReport` 对象同时喂**三处出口**：启动摘要里的「本次加载我们放弃了什么」那一节、游戏目录下的 `unimute-report.json`、游戏内的 `Mods` 屏。

## 能力缺口的口径

报表里两条轴是分开的，读报表前先认清这一点：

- **落地程度**：`FULLY_EFFECTIVE`（进了运行期、零缺口）/ `PARTIALLY_EFFECTIVE`（进了运行期、有缺口）/ `REFUSED`（**没进运行期**）/ `UNKNOWN`（算不清）；
- **通过率**：只有干净件进分子。**`PARTIALLY_EFFECTIVE` 不算通过**——缺口是待偿清单，不是免责清单；`REFUSED` 严格等于「没进运行期」，写错由写入方直接抛。

## 已知缺口（会记缺口或降级，不崩溃）

- **成员级投影覆盖**：SRG 引用直接命中 **81.6%**，按继承归位后 **98.9%**，「上游没有」**0 条**；剩余是 12 条 owner 类不在 mojmap 表里 + 14 条我们按唯一性规则**诚实跳过**的（同一 obf 名对应多个重载时拒绝猜）；
- **Forge 打在 vanilla 类上的补丁成员**（25 个，例如 `Screen#getMinecraft`）：映射表永远补不出来，只能由兼容垫片提供；
- **通配符选择器 `*` / `+`**：上游语义是「全部命中都注入」，我们目前记成能力缺口并拒绝该选择器，正在改；
- **`--strict` 未实现**：默认口径是「带缺口继续加载 + 逐条打印风险」，严格模式（任何缺口即中止）还没有；
- **Mixin 配置插件**（`plugin` 键）：插件能改注入集合，本加载器不调用插件，按配置全文应用并记 `MIXIN_PLUGIN_UNSUPPORTED`；
- **嵌套 jar 内的非模组库**：随包库不参与转换，记一条观测；
- **渲染组（Sodium / Iris / Oculus / Embeddium）与 Create、车万女仆都还没有单独跑过**。能启动**不等于**能玩：这几组是历史上最容易崩的地方，它们的结论还没有。

## 边界

- 只做 1.20.1；
- 冲突类问题（模组 id 重名、注册项重名、依赖冲突）显式拒绝并停下，不做「先到者胜」的降级；
- 上游加载器的 jar 不进运行时 classpath，但它们定义的类型由本项目自己实现（兼容垫片），且垫片按上游语义实现——语义错比没有更糟，因为模组会按它分支；
- 被注入字节码调用的成员在**注入之前逐条核可见性**，缺一条就带码拒启动，不靠注释提醒。
