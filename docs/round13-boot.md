# 第十三轮 S1：1.20.1 引导链（真机启动 + 入口替换骨架）

本轮只做「把 `1.20.1-47.4.28.json` 变成一条真能跑的 java 命令行」和「把原加载器入口换成 Unimute 的入口」两件事，
新增 `dev.unimute.boot` 包与两条单测；不碰 `convert/`、`preflight/`、`host/`、`contracts/`、`schema/`、`records/`、
`build.gradle`。

## 0. 环境事实（已核实，不是设计假设）

| 事实 | 实测值 |
| --- | --- |
| 版本 json | `D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json`，`mainClass=cpw.mods.bootstraplauncher.BootstrapLauncher` |
| 版本 jar | 同目录 `1.20.1-47.4.28.jar`（23,028,853 字节） |
| 库 | json 里 168 条；按 os 规则放行且有制品的 93 条进 classpath，其中 21 条是 LWJGL natives 变体；2 条 `BINPATCH-*@lzma` 是 installer 专用（无 `downloads.artifact`） |
| 运行时 | `meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d`，`release` 里是 **`JAVA_VERSION="25.0.1"`**（Microsoft build），而 json 的 `javaVersion` 写的是 `java-runtime-gamma / 17` |
| natives | `meta/natives/1.20.1-47.4.28/` 下已有 11 个文件（`glfw.dll`、`lwjgl.dll`、`OpenAL.dll`、`windows/` 子目录等），不需要从网上解压 |
| 资产 | `meta/assets/`（index id `5`） |

结论：这份 meta 是一份**已经装好**的 Forge 47.4.28 客户端，引导链不需要跑 installer `processors`，只需要按
`arguments.jvm/game` 拼命令行 + 核对磁盘上的文件。

## 1. 实现：`src/main/java/dev/unimute/boot/`

| 类 | 职责 |
| --- | --- |
| `VersionManifest` | 读 json 的 `mainClass` / `arguments.jvm` / `arguments.game` / `libraries`；os 与 feature 规则统一成 `LaunchRule`，`allows` 是纯函数 |
| `LaunchLayout` / `LaunchTarget` | 一次启动的输入事实：meta 根、java、gameDir、assetsDir、身份字段；目标平台（os/arch/分隔符）显式传入，不读 `System` |
| `CommandPlanner` | **纯函数**：json + 布局 + 目标 → `LaunchPlan`；`Entrypoint` 记录承载「换入口」，不改 classpath 之外的东西 |
| `JavaRuntime` | 在 `meta/java_versions` 下按目录名升序挑第一个主版本 ≥ json 要求的运行时；一个都没有就拒绝并列出检查过的目录 |
| `BootMain` | 子命令 `plan` / `swap` / `probe` / `entry-check` / `run`，把上面的能力变成可复跑的命令 |
| `BootLayerClasses` | 从启动层（`-p` 解析出来的命名模块）里按类名取类——classpath 上的 `Class.forName` 看不到模块路径上的类 |
| `UnimuteEntry` | Unimute 的入口：默认透传给 `BootstrapLauncher.main`；`--unimute-selfcheck` 只报告接管事实后退出 |
| `MainClassProbe` | 见证进程：用同一份命令行只换入口，加载 json 的 `mainClass` 并校验它有 `static void main(String[])` |
| `BootRefusal` / `BootCode` | 唯一失败出路：带码 + 证据的异常，没有「空路径 / 跳过这个库」这类占位结果 |

规则口径与官方启动器一致且被用例锁住：**带规则且没有一条命中 = 不放行**。这条如果写反，`--demo`、
`-XstartOnFirstThread` 和 21 条 linux 专用库会全部混进 Windows 的命令行（实测踩过一次：40 条库被判缺失）。

## 2. 真实命令与真实输出

### 2.1 隔离沙箱（不碰用户的游戏目录）

所有启动都在 `~/.capy/work/mc-sandbox/` 里做：版本 json/jar 与 natives 是**副本**，`gameDir` 在沙箱内，
`libraries` / `assets` / `java_versions` 用 junction 只读指向 `D:/Minecraft/meta`。
`D:/Minecraft/profiles` 从未出现在任何命令、日志或路径里（`grep -rl profiles` 在全部输出上返回空）。

```bash
SB=~/.capy/work/mc-sandbox
mkdir -p "$SB/meta/versions/1.20.1-47.4.28" "$SB/meta/natives" "$SB/run"
cp D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.{json,jar} "$SB/meta/versions/1.20.1-47.4.28/"
cp -r D:/Minecraft/meta/natives/1.20.1-47.4.28 "$SB/meta/natives/"
powershell -NoProfile -Command "New-Item -ItemType Junction -Path '$SB/meta/libraries'   -Target 'D:/Minecraft/meta/libraries'"
powershell -NoProfile -Command "New-Item -ItemType Junction -Path '$SB/meta/assets'      -Target 'D:/Minecraft/meta/assets'"
powershell -NoProfile -Command "New-Item -ItemType Junction -Path '$SB/meta/java_versions' -Target 'D:/Minecraft/meta/java_versions'"
```

不写进用户游戏目录的证明：运行前后对 `meta/natives/1.20.1-47.4.28` 与 `meta/versions/1.20.1-47.4.28` 做了
`find -printf '%p %s %T@'` 快照，`diff` 为空（大小与 mtime 全一致）；游戏产生的 `config/ logs/ mods/ saves/`
全部落在 `$SB/run/`。

### 2.2 拼出命令行

```bash
export JAVA_HOME=/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d
TOOLCP="build/classes/java/main;$(ls "$SB"/tools/*.jar | tr '\n' ';')"   # 三个 jackson jar（读 json 用）
"$JAVA_HOME/bin/java" -cp "$TOOLCP" dev.unimute.boot.BootMain plan \
    --meta "$SB/meta" --game-dir "$SB/run"
```

输出（一行，令牌已打码；此处为可读性换行，实参之间没有 shell 参与）：

```
C:\...\meta\java_versions\mojang-java-runtime-epsilon-windows-x64-b374544c680d\bin\java.exe
-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump
-Djava.library.path=C:\...\mc-sandbox\meta\natives\1.20.1-47.4.28
-Djna.tmpdir=C:\...\mc-sandbox\meta\natives\1.20.1-47.4.28
-Dorg.lwjgl.system.SharedLibraryExtractPath=...\meta\natives\1.20.1-47.4.28
-Dio.netty.native.workdir=...\meta\natives\1.20.1-47.4.28
-Dminecraft.launcher.brand=unimute -Dminecraft.launcher.version=0.1.0-round13
-cp <93 个库 jar + 版本 jar，共 94 条>
-Djava.net.preferIPv6Addresses=system
-DignoreList=bootstraplauncher,securejarhandler,...,1.20.1-47.4.28.jar
-DmergeModules=jna-5.10.0.jar,jna-platform-5.10.0.jar
-DlibraryDirectory=C:\...\mc-sandbox\meta\libraries
-p <bootstraplauncher, securejarhandler, 6 个 asm, JarJarFileSystems>
--add-modules ALL-MODULE-PATH
--add-opens java.base/java.util.jar=cpw.mods.securejarhandler
--add-opens java.base/java.lang.invoke=cpw.mods.securejarhandler
--add-exports java.base/sun.security.util=cpw.mods.securejarhandler
--add-exports jdk.naming.dns/com.sun.jndi.dns=java.naming
cpw.mods.bootstraplauncher.BootstrapLauncher
--username Player --version 1.20.1-47.4.28 --gameDir ...\run --assetsDir ...\meta\assets --assetIndex 5
--uuid 00000000000000000000000000000000 --accessToken *** --clientId 0 --xuid 0 --userType legacy
--versionType unimute --launchTarget forgeclient --fml.forgeVersion 47.4.28 --fml.mcVersion 1.20.1
--fml.forgeGroup net.minecraftforge --fml.mcpVersion 20230612.114412
```

59 个实参、94 条 classpath、32 个 game 参数。`--accessToken` 的值来自 `LaunchLayout.Auth.offlinePlaceholder()`
（离线占位身份），渲染时打码。

### 2.3 见证：JVM 起得来、mainClass 加载得到（不跑 GUI）

```bash
"$JAVA_HOME/bin/java" -cp "$TOOLCP" dev.unimute.boot.BootMain probe --meta "$SB/meta" --game-dir "$SB/run" --timeout 90
```

```
PROBE java.version=25.0.1 java.home=C:\...\java_versions\mojang-java-runtime-epsilon-windows-x64-b374544c680d
PROBE classpathEntries=95 libraryPath=C:\...\mc-sandbox\meta\natives\1.20.1-47.4.28
PROBE_OK mainClass=cpw.mods.bootstraplauncher.BootstrapLauncher module=cpw.mods.bootstraplauncher
         loader=app entry=public static void cpw.mods.bootstraplauncher.BootstrapLauncher.main(java.lang.String[])
```

`module=cpw.mods.bootstraplauncher` 是关键：`mainClass` 不在 classpath 上，而是 `-p` 解析出来的命名模块，
所以「加载到 mainClass」只能走 `Class.forName(Module, name)`，这也正是 `BootLayerClasses` 存在的理由。

## 3. 入口替换：能换，且已实测跑起来

### 3.1 换入口的命令行

```bash
"$JAVA_HOME/bin/java" -cp "$TOOLCP" dev.unimute.boot.BootMain swap --meta "$SB/meta" --game-dir "$SB/run" \
    --entry dev.unimute.boot.UnimuteEntry --entry-jar "$SB/unimute-boot.jar"
```

与 2.2 唯一的差别：`mainClass` 变成 `dev.unimute.boot.UnimuteEntry`，`-cp` 尾部多一条 `unimute-boot.jar`，
game 参数一个不差（`--launchTarget forgeclient` 等全部透传）。

### 3.2 接管自检（秒级退出，不拉起客户端）

```bash
"$JAVA_HOME/bin/java" -cp "$TOOLCP" dev.unimute.boot.BootMain entry-check --meta "$SB/meta" \
    --game-dir "$SB/run" --entry-jar "$SB/unimute-boot.jar"
```

```
UNIMUTE_ENTRY class=dev.unimute.boot.UnimuteEntry
UNIMUTE_ENTRY java=25.0.1 vm=OpenJDK 64-Bit Server VM
UNIMUTE_ENTRY classpathEntries=95
UNIMUTE_ENTRY natives=C:\...\mc-sandbox\meta\natives\1.20.1-47.4.28
UNIMUTE_ENTRY bootModules=70
UNIMUTE_ENTRY passThroughArguments=33
UNIMUTE_ENTRY launchTarget=forgeclient version=1.20.1-47.4.28 gameDir=...\run username=Player
```

### 3.3 真透传（20 秒上限，之后强杀）

```bash
"$JAVA_HOME/bin/java" -cp "$TOOLCP" dev.unimute.boot.BootMain run --meta "$SB/meta" --game-dir "$SB/run" \
    --entry dev.unimute.boot.UnimuteEntry --entry-jar "$SB/unimute-boot.jar" --timeout 20
```

```
RUN_COMMAND <与 2.2 同一份命令行，入口换成 dev.unimute.boot.UnimuteEntry>
UNIMUTE_ENTRY delegating to cpw.mods.bootstraplauncher.BootstrapLauncher module=cpw.mods.bootstraplauncher passThroughArguments=32
[04:40:40] [main/INFO] [cp.mo.mo.Launcher/MODLAUNCHER]: ModLauncher running: args [--username, Player, --version, 1.20.1-47.4.28, --gameDir, C:\...\mc-sandbox\run, ...
[04:40:40] [main/INFO] [cp.mo.mo.Launcher/MODLAUNCHER]: ModLauncher 10.0.9+10.0.9+main.dcd20f30 starting: java version 25.0.1 by Microsoft; OS Windows 10 arch amd64 version 10.0
[04:40:41] [main/INFO] [ne.mi.fm.lo.ImmediateWindowHandler/]: Loading ImmediateWindowProvider fmlearlywindow
...
ENTRYPOINT_UNREACHABLE: 子进程 20 秒内没有退出，已强制结束（超时是上限，不是失败判据；需要更长时间请调大 --timeout）
```

更早一次 45 秒的运行也已经走到 `ForgeMod/FORGEMOD ... Forge mod loading, version 47.4.28`、`minecraft/Minecraft: Setting user: Player`、
`ReloadableResourceManager: Reloading ResourceManager`，之后被超时杀掉。也就是说：**换入口 + 参数透传是成立的，
不是「理论上可以」**。

### 3.4 卡在哪（这才是本轮的真实缺口）

1. **Unimute 的 jar 进了 Forge 的 legacy 模块层。** `BootstrapLauncher` 读不到 `-DlegacyClassPath`（json 模板里没有）
   就回落到 `java.class.path`，也就是把入口 jar 加进去的那条 `-cp`。本次实测没有炸，但语义上等于「Unimute 的
   jar 被当成一个 legacy 模块」。两条出路都必须由上层先定策略：把入口 jar 加进 `-DignoreList`，或者显式提供
   `-DlegacyClassPath` 只列游戏 jar。本轮**没有**选，因为两条都会改变 Forge 看到的模块集合。
2. **入口必须零依赖。** 因为 `-cp` 里的每条 jar 都会成为 legacy 模块，Unimute 的入口类（`UnimuteEntry`、
   `BootLayerClasses`、`BootRefusal`）只用 `java.base`，不能带 jackson/asm。`BootMain` 可以有依赖，它不是入口。
3. **接管还没有发生。** 现在 `UnimuteEntry` 只做透传：它没有在 Forge 之前插入转换 / 预检 / 静态计划，
   `host` 层的装配点（FML launch target 之前、access transformer 之后？）还没验证。这是下一轮的活。
4. **调用路径依赖启动层的形状。** 加载器只能经 `Class.forName(Module, name)` 拿到 `BootstrapLauncher`，前提是
   `-p` + `--add-modules ALL-MODULE-PATH` 已经把它解析进启动层（实测 `bootModules=70`，`module-info` 里
   `exports cpw.mods.bootstraplauncher`）。如果哪天模板改成 `--add-modules <具名模块>`，这里会直接拒绝并列出模块名。

## 4. 「还差什么」逐条清单

1. **在线身份**：`auth_access_token/uuid/xuid` 没有来源，`Auth.offlinePlaceholder()` 只够离线进主界面。引导层不代登录。
2. **资产完整性**：只核对 `--assetsDir` 目录存在，没有校验 `assets/indexes/5.json` 的存在与 sha1/size；缺资源要到游戏侧才报。
3. **运行时版本组合**：json 要求 Java 17，本机 epsilon 运行时是 25.0.1，引导层按「主版本 ≥ 17」放行。
   Forge 47.4.28 在 25 上打的是 `sun.misc.Unsafe` 弃用警告，能跑到 mod loading，但这是**未验证组合**，
   `javaVersion.component` 与目录名之间没有任何登记关系。
4. **入口 jar 与 legacy classpath 的策略**（见 3.4 第 1 条）未定。
5. **还有两个版本没验证**：`1.20.1-47.4.10`、`1.20.1-47.4.16` 的 json 模板差异（`-p` 条目、`ignoreList`）未比对。
6. **进程生命周期**：退出码语义、崩溃回收、日志落盘位置、重复启动检测都没有。
7. **natives 必须可写**：`-Djna.tmpdir` 指向 natives，运行期会往里写；所以 meta 只能当只读母本，必须用副本（本轮的沙箱就是这么搭的）。

## 5. 用例

| 行为 | 用例 |
| --- | --- |
| 版本 json → 命令行（规则口径、路径推导、占位符、classpath 顺序） | `dev.unimute.boot.CommandPlannerTest#versionJsonIsRenderedIntoTheExactCommandLine` |
| 缺 java / 缺 jar 时给 `BootRefusal` 而不是 NPE，且 detail 点名路径 | `dev.unimute.boot.BootRefusalTest#missingJavaRuntimeAndMissingLibraryJarAreRefusedWithCodeAndPath` |

两条都是纯函数级，不依赖 `D:/Minecraft` 的任何文件：样本 json、库、natives、java 全部在 `@TempDir` 里合成。

## 6. 已知误报风险

1. **`allows` 的口径**：采用「带规则且无命中 = 不放行」。对 `[allow(全部), disallow(osx)]` 这种形态正确
   （jna 5.12.1 就是它）；但若将来出现「只有 disallow 规则」的条目，会被判成不放行而丢掉该库。
2. **LWJGL natives 变体**：`natives-windows-arm64` / `natives-windows-x86` 也进了 classpath（共 21 条），
   因为 json 只按 `os.name=windows` 过滤、没写 arch。这与官方启动器同口径，不是缺陷；但统计「classpath 条数」时会显得偏多。
3. **版本 jar 位置**：我把它追加在 classpath 末尾。官方启动器经 `legacyClassPath` 传它的位置不同，
   `-DignoreList` 只按文件名匹配所以本次可用；若将来 Forge 依赖顺序，这里要先改。
4. **`-p` 条目里的分隔符**是 json 原样（`${library_directory}/cpw/...` 用 `/`），与 `-cp` 的 `;` 混用是模板本来就这样，
   Windows 上可用，不代表可以在 Linux 上照抄。
