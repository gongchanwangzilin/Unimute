# Unimute

**当前状态**：发行基线树 **`e77400e1`**（本次 `dist/` 就由它构建；集成分支已到 `54acdc45`，含成员重映射的后续修复，属下一批次）；45 件真实 1.20.1 制品里 **44 件转换成功且缺口为零**（`e77400e1` 上跑的全量实测）；运行时仍在修一个成员重映射问题（`AbstractMethodError`），见 [`KNOWN-ISSUES.md`](KNOWN-ISSUES.md)。

一个 **Minecraft 1.20.1 的模组加载器**。它把 Fabric / Forge / NeoForge 三种格式的模组制品翻译成统一的中间表示（UMIR），再由自建的宿主类加载器执行。三种上游加载器在本项目里只是**输入格式**，任何一个都不是运行时主导。

## 现在能做什么

- 读取 Fabric（`fabric.mod.json`）、Forge / NeoForge（`META-INF/mods.toml`）制品并转换；
- 45 件真实 1.20.1 制品里 **44 件转换成功且缺口为零**（见「已知缺口」）；
- 用自己的类加载器启动 Minecraft 1.20.1：12 类纹理图集生成、世界生成与保存、玩家进档；
- 应用模组声明的 Mixin 注入（`@Inject` / `@Redirect` / `@ModifyArg` / `@ModifyVariable` / `@Overwrite`），探针模组的注入在游戏运行期被观测到执行。

## 构建

需要 **JDK 17+** 与一次联网 Gradle 同步（拉 jackson 与 asm）。

```bash
./gradlew jar                  # 薄 jar：build/libs/unimute-*.jar —— 直接启动会缺依赖
bash scripts/entry-jar.sh      # 发行用入口 jar：dist/unimute-boot-0.1.0.jar
```

`entry-jar.sh` 会调 `scripts/runtime-libs.sh` 从 Gradle 缓存里取运行时库（jackson×3 + 全部 `org.ow2.asm` 构件）并打成一个自包含 jar，manifest 写死 `Main-Class: dev.unimute.boot.UnimuteEntry`。**它要求 Gradle 缓存存在**，缓存缺件时直接失败，不降级。

入口 jar 里**不含**客户端 jar、不含库清单、不含 Tiny v2 映射——这三样由启动器提供（见下）。

## 运行

```bash
java -Dunimute.mappings=<官方→intermediary 的 Tiny v2 映射文件> \
     -Dunimute.repoRoot=<本仓库根> \
     -jar dist/unimute-boot-0.1.0.jar [原版启动参数]
```

- `-Dunimute.mappings` 必填：缺省会以 `MAPPINGS_ABSENT` 拒绝（没有映射表就无法把 intermediary 名解析成官方名，游戏类改不出来）；
- 客户端 jar 由原版启动参数提供；模组放在游戏目录的 `mods/` 下；
- `-Dunimute.repoRoot` 让拒绝路径能读到条款表（缺它会以 `HOST_LOADER_UNRESOLVED` 之外的内部错停下）。

## 判定与报表

- 退出码：`0` 计划、`1` 拒绝、`2` 参数错、`3` 加载器崩溃；
- 判决行在 **stdout**（`PASS` / `REFUSED` 及其下的逐条 `refusal`）；
- **「没有判决行」= 没跑起来，不是被拒绝**；`exit=1` 同时是拒绝与 JVM 崩溃，必须三项同看（退出码 + 判决行 + 有没有 `Exception in thread "main"`）；
- 每件制品的结论通过一个 `LoadReport` 同时喂三处：启动摘要、游戏目录下的 `unimute-report.json`、Mods 界面。

## 已知缺口

发行件视角的五条见 [`KNOWN-ISSUES.md`](KNOWN-ISSUES.md)；完整缺口清单（带码与消解条件）见 [`docs/known-gaps.md`](docs/known-gaps.md)。

### 完整清单入口（会记缺口或降级，不崩溃）

- **SRG 命名空间的成员选择器**：Forge 制品的 refmap 若把成员映射到 SRG（`m_8119_()V`），目前原样保留并记缺口——还没有 SRG↔官方名的成员级投影；
- **Mixin 配置插件**（`plugin` 键）：插件能改注入集合，本加载器不调用插件，按配置全文应用并记 `MIXIN_PLUGIN_UNSUPPORTED`；
- **嵌套 jar 内的非模组库**：随包库不参与转换，记一条观测；
- 缺口件在通过率里记 **REFUSED（我方债）**，不进分子——缺口是待偿清单，不是免责清单。

## 边界

- 只做 1.20.1；
- 冲突类问题（模组 id 重名、注册项重名、依赖冲突）显式拒绝并停下，不做「先到者胜」的降级；
- 上游加载器的 jar 不进运行时 classpath，但它们定义的类型由本项目自己实现（兼容垫片）。
