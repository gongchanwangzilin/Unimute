# T7：PCL2 启动器集成骨架

本轮只交付两件东西：一个把 Unimute 版本写成**启动器版本 json** 的生成器（`dev.unimute.boot.launcher.Pcl2VersionJson`），
以及「PCL2 要什么才能识别并启动它」的可执行清单。不碰 `boot/` 既有代码、`contracts/`、`schema/`、`records/`、
`build.gradle`。

**边界先写清楚**：这台机器上没有装 PCL2，所以本文没有「在 PCL2 里点启动成功」的实测。已验证的是：
生成器产出结构正确、能被本仓库自己的 `VersionManifest` 读回（用例锁住往返）、以及用真实原版 1.20.1 json +
真实 `1.20.1-47.4.28.json` 生成的别名文件（第 3 节）。PCL2 的每条要求都对着它的源码指了行号，不是凭印象。

## 1. Unimute 的版本 json 是什么形状

别名（alias）json：自身只写「原版 1.20.1 给不了的那部分」，其余交给 `inheritsFrom`。

```json
{
  "id" : "1.20.1-unimute",
  "inheritsFrom" : "1.20.1",
  "type" : "release",
  "mainClass" : "dev.unimute.boot.UnimuteEntry",
  "assets" : "5",
  "assetIndex" : { "id" : "5" },
  "javaVersion" : { "component" : "java-runtime-gamma", "majorVersion" : 17 },
  "libraries" : [ ... 父版本没有的 Forge 库 ... , { "name" : "dev.unimute:unimute-boot:0.1.0",
                   "downloads" : { "artifact" : { "path" : "dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar" } } } ],
  "arguments" : { "jvm" : [ ... ], "game" : [ ... ] }
}
```

| 字段 | 为什么必须有 |
| --- | --- |
| `id` | 同时是文件名。PCL2 从版本目录里找同名 json，找不到才退化成「目录里只有一个 json」 |
| `inheritsFrom` | PCL2 递归加载父版本并合并；父版本 json 不存在时版本直接进 `Error` 状态（`ModMinecraft.vb` `Check()`，找不到就报「需要安装 1.20.1 作为前置版本」） |
| `mainClass` | 指向 `dev.unimute.boot.UnimuteEntry`。**这是整个集成里唯一真正属于 Unimute 的东西**：入口换成 Unimute 的类，`arguments` 里的参数一个不改地透传（`UnimuteEntry` 的注释写着透传纪律） |
| `assetIndex` / `assets` / `javaVersion` | 父版本里有，但**Unimute 的解析器不做继承合并**（`VersionManifest.parse` 缺 `assetIndex.id` 就拒绝），所以显式写一份，值来自源 json 或父版本。PCL2 合并时是标量覆盖，写同值不影响 |
| `libraries` 差集 | 只写父版本没有的库（Forge 模块路径那套）+ 入口库。原因见第 2 节 |
| `arguments` 差集 | 只写父版本没有的参数（`-p`、`--add-modules`、`--add-opens`、`-DignoreList`、`--launchTarget forgeclient`、`--fml.*`） |

**不写**：`time` / `releaseTime`（输出不能含时间戳，确定性规则；PCL2 只用 `releaseTime` 判断 2013 年前的老版本），
`jar`（写了会让 `1.20.1.jar` 同时进 classpath 和模块路径；不写时 PCL2 从继承链取主 jar）。

## 2. 为什么只写差集（不是洁癖）

PCL2 合并继承 json 用的是 Newtonsoft 的 `JObject.Merge`（`ModMinecraft.vb` 里
`Inherit.JsonObject.Merge(_JsonObject)`）：**对象属性子覆盖父，数组追加**。

- 库重复：PCL2 之后按库名去重并保留高版本（`McLibListGetWithJson` 的 `ResultArray` 段），代价只是噪声；
- 参数重复：**没有任何去重**。`-cp`、`--username` 会在命令行里各出现两次。

这条不是纸面推理：第一版按「值 + rules」比较参数，真实 Forge 合并体给 `--demo` 多带了一个
`"is_quick_play_realms": null` 条件，于是被当成新参数写进了别名——合并后 `--demo` 出现两次。改成按**参数贡献的
实参序列**比较（不看 rules）后，真实产物的 game 参数从 15 个 token 降到 10 个，正好只剩 Forge 自己的那 5 个键值对。

「没有制品路径的库」也在这里被挡掉：`...:BINPATCH-client@lzma` 这类安装器数据没有 `downloads.artifact`，
写进别名后 PCL2 会把它当运行期库去找文件，找不到就去 `libraries.minecraft.net` 下载，得到 404。

## 3. 真实输入、真实输出

生成器是纯函数：源 json（被替换的版本）+ 父版本 json（原版 1.20.1）+ id → 别名 json。

| 角色 | 文件 | sha256 |
| --- | --- | --- |
| 源 | `D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json`（PCL2/Axolotl 合并体，168 个库） | `a3bf032626c7ec0841a72ce05cbc1bf2120d986aa4496e402685c2d5a92aa932` |
| 父 | 原版 1.20.1，取自 `piston-meta.mojang.com/v1/packages/b5489b3b37d583dd6d6e6c4b8db4e02784b01efb/1.20.1.json`（88 个库） | `c7d18e131f8d5d450eb712c2b8cbc94b54d46f0973d828c230b4eff0d2f49f22` |

```bash
CP="build/classes/java/main;<jackson-core/databind/annotations>"
"$JAVA_HOME/bin/java" -cp "$CP" dev.unimute.boot.launcher.Pcl2VersionJson \
    <源 json> <父版本 json> --out ~/.capy/work/t7/out
```

```
PCL2_VERSION_JSON id=1.20.1-unimute inheritsFrom=1.20.1 mainClass=dev.unimute.boot.UnimuteEntry
PCL2_VERSION_JSON file=...\out\1.20.1-unimute\1.20.1-unimute.json
PCL2_VERSION_JSON libraries=79 jvmArguments=17 gameArguments=10
PCL2_VERSION_JSON game --launchTarget
PCL2_VERSION_JSON game forgeclient
PCL2_VERSION_JSON game --fml.forgeVersion
PCL2_VERSION_JSON game 47.4.28
PCL2_VERSION_JSON game --fml.mcVersion
PCL2_VERSION_JSON game 1.20.1
PCL2_VERSION_JSON game --fml.forgeGroup
PCL2_VERSION_JSON game net.minecraftforge
PCL2_VERSION_JSON game --fml.mcpVersion
PCL2_VERSION_JSON game 20230612.114412
```

产物 41,237 字节 / 1,279 行，sha256 `f78d90ffd0602d1a5b495e864e669d03e9da0d158a96da5fabca9de6733e15d9`，
换行全是 LF（生成器的缩进器写死 `\n`，同一份输入在 Windows 与 Linux 上落出同一串字节）。

用 Unimute 自己的解析器读回来：

```
ROUNDTRIP id=1.20.1-unimute mainClass=dev.unimute.boot.UnimuteEntry assets=5 java=java-runtime-gamma/17
ROUNDTRIP libraries=79 jvmTokens=17 gameTokens=10
ROUNDTRIP firstLibrary=net.java.dev.jna:jna-platform:5.13.0
ROUNDTRIP lastLibrary=dev.unimute:unimute-boot:0.1.0
ROUNDTRIP launchTarget=--launchTarget forgeclient
```

79 个库的结构：78 个来自源 json 减去父版本已有项（168 项里去掉 88 项坐标完全相同、2 条安装器专用），
加 1 个入口库。这 78 项里有 6 项与父版本是同一个 artifact 的不同版本：PCL2 去重时按「去掉版本号的坐标」比较
（`McLibToken.Name`），保留高版本，所以这些覆盖项不会让同一个库进两次 classpath。

## 4. PCL2 要什么才能识别并启动它

证据都来自 PCL2 源码 `Plain Craft Launcher 2/Modules/Minecraft/ModMinecraft.vb`（commit `16e09c79`）。

### 4.1 识别

1. **目录与文件名**：`.minecraft/versions/<id>/<id>.json`。PCL2 先找同名 json，找不到才用目录里唯一的 json。
2. **前置版本必须装着**：`inheritsFrom` 指向的 `versions/1.20.1/1.20.1.json` 不存在时，`Check()` 直接把版本判成
   `Error`，文案是「需要安装 1.20.1 作为前置版本」。所以先在 PCL2 里装一份原版 1.20.1。
3. **版本号识别**：PCL2 有 11 条识别路径，其中第 5 条读 `arguments.game` 里的 `--fml.mcVersion`。差集里正好保留
   这一项，因此它会把版本归到 1.20.1，而不是「未知」。
4. **加载器分类**：合并后的 json 文本里出现 `minecraftforge` 就归为 Forge 卡（`Load()` 里的分支）。
   差集保留了 `net.minecraftforge:*` 的库与 `--fml.forgeVersion`，所以显示为 Forge 版本，图标不是红石块。
5. `type: "release"` 避免被 `snapshot` / `fool` 分支挑走；Unimute 也不写 `releaseTime`，PCL2 的「2013 年前老版本」
   分支不会命中。

### 4.2 启动

1. **主 jar 不用准备**：json 里没有 `jar` 字段时，`McLibListGet(IncludeVersionJar:=True)` 沿继承链找到最深层版本，
   把 `<父版本>.jar` 作为 classpath 末尾，并按父版本 json 的 `downloads.client.url` 去补。所以
   `versions/1.20.1-unimute/` 下**不需要**放 1.20.1.jar。
2. **入口库必须在位**：`dev.unimute:unimute-boot:0.1.0` 没有 `url`，PCL2 不会下载它；文件不存在时会退到
   `libraries.minecraft.net` 再失败（`McLibFixFromLibToken`：文件已存在就直接跳过下载）。因此启动前先放文件：

   ```bash
   mkdir -p .minecraft/libraries/dev/unimute/unimute-boot/0.1.0
   ./gradlew jar
   cp build/libs/unimute-*.jar .minecraft/libraries/dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar
   ```
   路径必须与坐标的 maven 约定一致——PCL2 与 Unimute 的解析器都由坐标推路径，两边推出来的必须是同一个文件。
3. **参数合并顺序**：父版本参数在前、别名参数在后（数组追加）。Unimute 的 `-p` / `--add-modules` 因此落在原版的
   `-cp ${classpath}` 之后，与 Forge 官方 json 的顺序一致。
4. **`-cp` 由 PCL2 拼**：默认库 + 继承来的主 jar + Unimute 的入口库，`-DignoreList` 里的 `${version_name}.jar`
   指的是 `1.20.1-unimute.jar`（不存在，等于不排除任何东西），不影响入口库进 classpath。
5. **身份参数**：`${auth_player_name}` 等占位符由 PCL2 填；`UnimuteEntry` 只负责透传给
   `cpw.mods.bootstraplauncher.BootstrapLauncher`，不解析、不重排。

### 4.3 装好之后的预期

版本列表里出现 `1.20.1-unimute`（归在 1.20.1 的 Forge 分组），点启动后 JVM 的 `mainClass` 是 Unimute 的入口类；
`UnimuteEntry` 打的第一行是 `UNIMUTE_ENTRY delegating to ...`。**这一步没有实测**：本机没有 PCL2 可执行文件，
只有 `AppData\Roaming\PCL` 的配置目录。若 PCL2 把它归错组，删掉 `.minecraft/PCL.ini`（版本列表缓存）让它重扫。

## 5. 执行器

| 执行器 | 锁住什么 |
| --- | --- |
| `Pcl2VersionJsonTest#generatedAliasIsReadBackByOurOwnParser` | 生成 → 落盘 → `VersionManifest.read` 读回，id / mainClass / assetIndex / javaVersion / 库名 / jvm 实参 / game 实参逐项相等（往返一致） |
| `Pcl2VersionJsonTest#inheritedLibrariesAndArgumentsAreNotRepeated` | 父版本已有的库与参数不重复写；`--demo` 只是 rules 不同也必须判为同一条；无 `time` / `releaseTime` / `jar`；落盘 LF |
| `Pcl2VersionJsonTest#generatedAliasTakesAssetIndexAndJavaVersionFromSourceOrBase` | 源 json 缺 `assetIndex` / `javaVersion` 时回落到父版本 |
| `Pcl2VersionJsonTest#missingBaseIdIsRefused` / `#missingAssetIndexOnBothSidesIsRefused` | 两边都给不出必需字段时抛 `VERSION_JSON_INVALID`，不产出半份 json |
| `Pcl2VersionJsonTest#versionIdMustBeASinglePathSegment` | id 里带路径分隔符直接拒绝（json 会被写到版本目录之外） |

`./gradlew staticCheck` → `OK: 0 findings`；`./gradlew test` 全绿。
