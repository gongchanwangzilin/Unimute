# P6 安装程序设计（只设计，本轮不写代码）

目标：把用户**已有的一个实例目录**（含 `versions/<id>/<id>.json`、`mods/`、`config/`）变成"能用 Unimute 启动"，
不改用户原有的任何版本条目、不动存档；并且**手动路径与安装程序走同一套产物、产生同样的目录形态**。

---

## 0. 产物：两件，两个入口，同一套文件

| 产物 | 内容 | 生产者 |
| --- | --- | --- |
| `unimute-boot-<ver>.jar` | 我们的入口 jar，`Main-Class: dev.unimute.boot.UnimuteEntry`，运行时依赖全塞在里面 | 既有 `scripts/entry-jar.sh`（`dist/unimute-boot-<ver>.jar`） |
| `1.20.1-unimute.json` | 版本 json（父 1.20.1 合并后的完整内容，`mainClass` 指我们的入口，`libraries` 含我们这一条） | 合并规则来自既有 `boot/launcher/VersionMerge`；发行包带一份原版 1.20.1 的成品 |
| `unimute-installer.jar` | 安装/回滚程序（GUI 与 CLI 同一个 main） | 本轮只设计 |

**关键设计决策：不改用户已有的 `versions/1.20.1/<id>.json`，而是新增一个版本目录 `versions/1.20.1-unimute/`。**
理由：① 用户仍能用原版 1.20.1 启动（不被我们破坏）；② 回滚 = 删我们新增的那几个路径，逐文件哈希可以做到与安装前完全一致；
③ 新版本 json 的内容是**父版本合并后的完整文档**（见 1.2：我们自己的读取器不解析 `inheritsFrom`，不能只写薄别名）。

---

## 1. 实例形态判定（顺序固定，判不出就拒绝，不猜）

输入**只有一个目录**（用户在 GUI 里选、或 CLI `--dir`）。按下面的顺序判，第一个命中即定：

| # | 条件 | 结论 |
| --- | --- | --- |
| 1 | 目录不存在 / 不是目录 / 不可写 | 拒绝 `INSTALL_DIR_ABSENT` / `INSTALL_DIR_NOT_WRITABLE` |
| 2 | `versions/<id>/<id>.json` 一个都没有 | 拒绝 `INSTALL_VERSION_ABSENT`（提示：官方启动器需先启动一次 1.20.1；PCL2/HMCL 需先装过 1.20.1） |
| 3 | `versions/` 里能读出 `id=1.20.1`（或 `inheritsFrom=1.20.1`）的版本条目 | **优先 `inheritsFrom` 为空的原版 `1.20.1`**；找不到原版或有多个候选且没给 `--version-id=` → 拒绝 `INSTALL_VERSION_AMBIGUOUS` 并把并列 id 全部列出；用户显式 `--version-id=<id>` 后才用它 |
| 4 | 有 `versions/` 但没有任何 1.20.1 系列条目 | 拒绝 `INSTALL_TARGET_VERSION_NOT_1201`（把读到的 id 原样贴出来） |
| 5 | 启动器类型：`PCL/Setup.ini` 或 `PCL/` 目录存在 → **PCL2**；`hmcl.json` 或根下 `HMCL-*.jar` → **HMCL**；`launcher_profiles.json`（或 `launcher_profiles_microsoft_store.json`）存在且能解析 → **官方** | 定下类型 |
| 6 | 以上启动器标记都没有 | 拒绝 `INSTALL_LAUNCHER_UNRECOGNISED`，正文列出"我找过的键"，并给出口 `--launcher=official\|pcl2\|hmcl`：用户显式指定后才继续（**显式指定不是猜**） |

补充证据（只进摘要，不参与判定）：`mods/` 是否存在及 jar 数量（**只统计，不读内容、不改名**）、
`versions/` 条目数、根下是否有 `assets/`、`libraries/`。

判定结果落进安装台账与摘要：

```
INSTALL_SHAPE launcher=pcl2 targetVersion=1.20.1 modsJars=79 versionsEntries=3
```

**为什么 PCL2/HMCL 也要写版本 json**：两者都按 `versions/<id>/<id>.json` 发现版本，`inheritsFrom` 的合并语义与官方一致；
因此三种形态的**安装产物完全相同**，差别只在"官方额外写一条 profile"。

拒绝纪律：所有码走 stdout 首行 `REFUSED` + 逐条 `code=… subject=… detail=…`；退出码 `1`；
崩溃与拒绝分开（`3` 只给"我们自己抛异常"）。

### 1.2 继承链到底谁解析：实测结论 = **B（我们的读取器不解析）**

代码事实（只读确认）：

| 位置 | 事实 |
| --- | --- |
| `src/main/java/dev/unimute/boot/BootMain.java:145-149` | 只读 `meta/versions/<id>/<id>.json` 这一个文件，`VersionManifest.read(json)`，**没有回溯 `inheritsFrom` 的代码** |
| `src/main/java/dev/unimute/boot/VersionManifest.java:60-80` | 解析只取 `mainClass` / `arguments.jvm` / `arguments.game` / `javaVersion` / `libraries` / `assetIndex`；缺 `arguments` 或 `javaVersion` 直接 `VERSION_JSON_INVALID`，**不看父版本** |
| `src/main/java/dev/unimute/boot/launcher/VersionMerge.java` | 合并语义存在，但调用点只有 `AliasAudit`（诊断工具），**启动主路径不调用** |

dry-run（假实例 + 我们的 `BootMain plan`，`exit=0`；父版本 `1.20.1.json` 里放了 `-DPARENT_MARKER=1` 与 `--parentMarker` 作探针）：

```
… jbr17in\java.exe -Dunimute.hostJar=…ersions.20.1-unimute.20.1-unimute.jar     -Dfile.encoding=UTF-8 … dev.unimute.boot.UnimuteEntry
标记命中数：PARENT_MARKER=0  --parentMarker=0
```

父版本的库和参数**一条都没进来**，`mainClass` 用的是子文件里的值 → **我们自己不解析继承链**。

真实游玩时能起来，是因为**启动器**（官方 / PCL2 / HMCL）先合并再把参数透传给我们（`UnimuteEntry` 只做 `LaunchRequest.passThrough(args)`），
这条路今天成立但不是我们自己的保证。

**决策：B——安装程序落一份「合并后的完整 json」**（`versions/1.20.1-unimute/1.20.1-unimute.json` 里不写 `inheritsFrom`）。
理由：① 同一份 json 对启动器和我们自己的读取器语义相同，不依赖"哪个启动器会合并"；② 手动路径就是"一个 json + 一个 jar"，可照抄。

**合并逻辑只有一个实现：复用 `boot/launcher/VersionMerge`，不许另写一份。**
今天 `VersionMerge` 的调用点只有 `AliasAudit`（= 仓库点名的「已定义未消费」形态），安装程序接上它正好把这一栏补成"有真实消费者"。
落点（实现时）：在 `VersionMerge` 里加一个**文档级**入口 `merge(JsonNode parent, JsonNode child)` 返回合并后的 `ObjectNode`；
把它与既有 `resolve(...)` 共用的三处判据（库并集与去重、参数追加与去重、`mainClass` 覆盖）抽成同一组私有 helper——
**同一件事只有一处判据**，`resolve` 与安装程序都调它。不允许安装程序里再写一遍"父在前子在后"。

### 1.3 参数去重的键（写死，配用例）

启动器（PCL2）合并数组时**不去重**，`-cp`/`--username` 会各出现两次；所以合并文档时我们自己定规则：

1. **把参数折成「项」**：一个 token 是一项；token 以 `-` 开头且不含 `=`，且下一个 token 不以 `-` 开头时，这两枚算**同一项**（两段式写法）。
2. **项的键 = 选项名**：token 里 `=` 之前的部分（`-Xmx4G` → `-Xmx`，`-Dfoo=bar` → `-Dfoo`，`--add-opens=a/b=c` → `--add-opens`）；
   不含 `=` 的 token 自身就是键（`--username`、`--parentMarker`）。
3. **合并顺序**：先父后子；**子项与父项同键时，子在父的位置替换父**（位置不变、值取子），不产生第二份。
4. **`-cp` / `-classpath` / `--class-path` 两边都丢弃**：classpath 由合并后的 `libraries` 重建；
   保留任何一边的 `-cp` 都会把一份过期的类路径钉进 json。
5. **用例（实现时必写）**：父 `-Xmx2G` + 子 `-Xmx4G` → 结果**只有一条 `-Xmx4G`**，不含 `-Xmx2G`；
   两段式同理：父 `--username a` + 子 `--username b` → 只有 `--username b`。

合并规则（写死；只允许父版本是**原版** 1.20.1）：

| 字段 | 取法 |
| --- | --- |
| `id` | 固定 `1.20.1-unimute` |
| `mainClass` | 子（我们的入口），覆盖父 |
| `inheritsFrom` | **不写**（已合并） |
| `libraries` | 父在前、子在后，按 `name` 去重（子覆盖同名父项）；没有 `downloads.artifact` 的项（installer 数据）丢弃 |
| `arguments.jvm` / `arguments.game` | **父序列在前、子序列追加**；按「贡献的实参序列」去重（PCL2 合并不去重，重复 `-cp`/`--username` 会让游戏起不来） |
| `assetIndex` / `assets` / `javaVersion` | 子有就用子，否则用父（两者都没有 → 拒绝 `INSTALL_PARENT_JSON_INCOMPLETE`） |
| `time` / `releaseTime` / `jar` | **不写**（确定性；`jar` 写了会让父 jar 同时进 classpath 与模块路径） |

父 json 读不出来 / 不是原版 1.20.1 / 缺 `libraries` 或 `arguments` → 拒绝 `INSTALL_PARENT_JSON_UNREADABLE`，**不猜**。

### 1.1 拒绝时给玩家看的话（原文，不许只给码）

`INSTALL_LAUNCHER_UNRECOGNISED` 的正文模板（GUI 里同样逐条显示，不折叠）：

```
没认出这是哪个启动器的实例目录（code=INSTALL_LAUNCHER_UNRECOGNISED）。
我在这个目录里找过：
  - versions/<id>/<id>.json        → 找到 N 个（…）
  - launcher_profiles.json / launcher_profiles_microsoft_store.json → 没有 / 有但读不出来
  - PCL/Setup.ini 或 PCL/ 目录     → 没有
  - hmcl.json 或 HMCL-*.jar        → 没有
下一步：确认选的是启动器的“游戏目录/实例目录”（里面应有 versions/ 与 mods/），
或者用 --launcher=official|pcl2|hmcl 明确指定；我不会替你猜。
```

其余码同理：一行码 + 一句人话 + 一条下一步（`INSTALL_BACKUP_FAILED` → 关掉启动器后重试；
`ROLLBACK_BACKUP_INCOMPLETE` → 指出第一条坏在哪个备份文件；`ROLLBACK_MODIFIED_BY_USER` → 列出被用户改过的文件，让他自己决定）。

---

## 2. 改哪些文件（逐条）/ 一律不碰

### 会写（全部是新增或"我们自己的"文件）

| 路径（相对实例根） | 动作 | 为什么必须 |
| --- | --- | --- |
| `versions/1.20.1-unimute/1.20.1-unimute.json` | 新增/替换 | 启动器发现"我们的版本"的唯一入口；**内容是 1.2 节的合并结果**（无 `inheritsFrom`），`mainClass` 换成我们的入口 |
| `libraries/dev/unimute/unimute-boot/<ver>/unimute-boot-<ver>.jar` | 新增/替换 | 入口 jar 的约定位置（json 的 `libraries` 按 Maven 坐标引用它，PCL2 与官方都按此路径找文件） |
| `launcher_profiles.json` | **仅在类型=官方且文件存在时**：追加一条 profile | 官方启动器靠 profile 才能在"启动选项"里列出它；追加不删改既有条目 |
| `unimute-install.json` | 新增/替换 | 安装台账：本次写了哪些文件、备份目录、每文件 sha256、时间戳、工具版本。回滚靠它 |

`launcher_profiles.json` 如果存在但**解析不了**（非法 JSON）：拒绝 `INSTALL_PROFILES_UNREADABLE`，不重建、不覆盖——
那可能是用户的启动器正在写它，覆盖一次就丢用户所有 profile。
`launcher_profiles.json` 与 `launcher_profiles_microsoft_store.json` **同时存在**时拒绝 `INSTALL_PROFILES_AMBIGUOUS`，
由用户 `--profiles=<路径>` 显式指定目标文件（已拍板：不替他选）。

**幂等**：对已安装实例再跑一次，先读 `unimute-install.json`：`installId` 存在且 `created[]` 里每个文件都在、sha256 与台账一致
→ 打印 `ALREADY_INSTALLED installId=… version=…` 并以 `1` 退出（`INSTALL_ALREADY_INSTALLED`），**不产生第二份备份、不追加第二条 profile**；
用户要升级就显式 `--reinstall`（此时走正常备份流程，旧 json/jar 进 `files/`）。

**版本号独立**：`unimute-install.json` 里 `installerVersion`（安装程序版本）与 `bootJarVersion`（入口 jar 版本）分两栏；
发行时两个 sha256 分开给。安装程序升级不需要重装 jar，反之亦然。

### 一律不碰（不读、不写、不移动）

- `saves/**`（存档，一字节都不碰）；
- `mods/` 里任何文件（只允许 `Files.list` 数个数）；
- 既有 `versions/<其它 id>/**`、`libraries/**` 里非 `dev/unimute/**` 的坐标；
- `options.txt`、`servers.dat`、`logs/`、`screenshots/`、`resourcepacks/`、`shaderpacks/`、`config/`；
- 启动器私有文件：`PCL/**`、`hmcl.json`（只读用于判定，绝不写）。

---

## 3. 备份布局（先备份，备份不成不继续）

```
<实例根>/unimute-backup/<yyyyMMddTHHmmssZ>/
  manifest.json        # 机读清单（见下）
  manifest.sha256      # manifest.json 的 sha256，防"清单写了一半"
  files/<原相对路径>    # 每个将被替换/删除的既有文件的原始字节
```

**备份集合的定义（写死）**：本次将要**写入或替换、且此刻已存在**的文件，逐个进 `files/`。
首次安装时集合通常为空（我们只新增），此时清单里 `files: []` 是合法且必须显式写出的；
**重装/升级**时集合 = 已存在的 `versions/1.20.1-unimute/**`、`libraries/dev/unimute/**`、`unimute-install.json`、`launcher_profiles.json`。

`manifest.json` 形状（机读、无本地化文本）：

```json
{
  "schema": "unimute-backup/1",
  "toolVersion": "0.1.0",
  "installId": "<uuid>",
  "createdAt": "2026-12-12T09:00:00Z",
  "instance": ".",
  "files":  [ { "path": "launcher_profiles.json", "sha256": "…", "sizeBytes": 1234 } ],
  "created": [ "versions/1.20.1-unimute/1.20.1-unimute.json",
               "libraries/dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar",
               "unimute-install.json" ]
}
```

- `path` 一律 `/` 分隔的相对路径；绝对路径不进清单（确定性 + 换机器可读）。
- 时间戳固定 `yyyyMMddTHHmmssZ`（UTC），只用于目录名与 `createdAt`，不参与任何"装了什么"的判据。
- **任一条备份写失败（空间不足、被占用、权限）→ 立即 `INSTALL_BACKUP_FAILED` 拒绝，且此时一个新文件都还没放。**
  顺序固定：先建备份目录 → 写 `files/` → 写 `manifest.json` → 写 `manifest.sha256` → 再动实例。

---

## 4. 回滚（逐文件哈希一致，备份不全就拒绝）

回滚只读 `unimute-install.json` 指向的备份目录，流程：

1. **先验完整性，一个字节都不动**：`manifest.sha256` 与 `manifest.json` 匹配；`files[]` 每条在备份里存在且 sha256 相同。
   任何一条缺/不符 → `ROLLBACK_BACKUP_INCOMPLETE` 拒绝，正文列出第一条坏在哪。
2. **删本次新增**：对 `created[]` 里每个路径，**只有**当前 sha256 与台账一致才删（用户手改过就停下并逐个列出，
   `ROLLBACK_MODIFIED_BY_USER` 拒绝）——不拿"我们的还原"覆盖用户的修改。
3. **还原既有**：用 `files/` 的原始字节覆盖回原位（先写临时文件再原子替换）。
4. **自证**：对 `files[]` 逐条重算 sha256 == 清单值；对 `created[]` 断言不存在；删除 `unimute-install.json`。
   全过 → 打印 `ROLLBACK verified=<N> removed=<M> backup=<目录名>`；任一不过 → `INSTALL_ROLLBACK_MISMATCH` 指出第一条。
5. 回滚**不删** `unimute-backup/<ts>/`（用户可复核）；重复回滚是幂等的（第二次会因 `created[]` 已不存在而通过）。

"还原后启动行为与原状一致"的判据：因为原 `versions/1.20.1/`、`mods/`、`options.txt` 从头到尾没被碰过，
回滚后实例的文件集合与安装前逐文件哈希一致，所以启动器看到的版本列表也回到原状。

---

## 5. 装完自证（启动日志里应有的行）

安装器摘要与手动说明都写这两行（都是**既有**实现打的，不新增日志）：

```
UNIMUTE_ENTRY passThroughArguments=<N> gameDir=<路径> version=1.20.1   ← 入口是我们的
mod-mappings tables=<N> classes=<C> … source=<...> cache hits=<h> …    ← 我们的宿主真的跑起来了
```

第一行证明"启动的是我们的类"，第二行证明"进入了我们的投影/加载阶段"。两行都出现才算装成功；
只有第一行 = 入口被换了但宿主没起来，按缺陷处理。

**安装完成提示（原文照抄给玩家，不让玩家自己猜）**：

```
安装完成。
请启动版本“1.20.1-unimute”，进入游戏后打开日志，确认出现下面两行（顺序不限）：
  UNIMUTE_ENTRY passThroughArguments=<数字> gameDir=<你的实例路径>
  mod-mappings tables=<数字> … source=<...>
两行都在 = 装好了。只有第一行 = 我们的宿主没起来，请把日志发给我们。
要撤销：运行  java -jar unimute-installer.jar --rollback --dir "<实例目录>"。
```

---

## 6. 手动方法（同一套产物、同样形态）

发布包里三个文件：`unimute-boot-<ver>.jar`、`1.20.1-unimute.json`、`README-install.txt`（本节的文本版）。

1. 关掉启动器。
2. 建目录 `libraries/dev/unimute/unimute-boot/<ver>/`，把 `unimute-boot-<ver>.jar` 放进去。
3. 建目录 `versions/1.20.1-unimute/`，把 `1.20.1-unimute.json` 放进去（文件名必须与 json 里的 `id` 相同）。
   发行包里的这一份是**已合并好的完整 json**（对应原版 1.20.1）；若你的父版本不是原版 1.20.1，
   用 `java -jar unimute-installer.jar --print-merged-json --dir "<实例>"` 生成同一份内容再照抄。
4. 官方启动器：把 `README-install.txt` 里的 profile 片段粘进 `launcher_profiles.json` 的 `profiles`（或在启动器里新建一条指向 `1.20.1-unimute`）。
   PCL2 / HMCL：重启启动器，版本列表里会出现 `1.20.1-unimute`。
5. 启动 `1.20.1-unimute`，日志里找第 5 节的两行。
6. 回滚：删 `versions/1.20.1-unimute/`、删 `libraries/dev/unimute/`，官方启动器再删掉那条 profile。

手动路径与安装程序的形态一致性：**相同 4 个路径、相同的 json 内容**（安装器只按实例改写 `inheritsFrom` 指向的实际父 id 与库路径里的版本号），
所以"手动装过的目录"与"安装器装过的目录"可以互相被对方识别与回滚（回滚时以 `unimute-install.json` 为准；手动的实例没有台账，回滚按第 6.6 步手工删）。

---

## 7. 测试纪律（下一轮实现时）

- 所有用例都在 `@TempDir` 里**造假的实例**（三套：官方/PCL2/HMCL 各一个最小目录），
  **绝不在 `D:/Minecraft/profiles/**` 上读或写任何字节**；
- 必备用例：判不出形态必须拒绝（正反各一）、备份失败必须一个文件都不写、回滚后逐文件哈希与安装前一致、
  用户手改过的 `created` 文件不允许被删、`launcher_profiles.json` 非法 JSON 必须拒绝；
- **整实例前后对比**（比单看 `saves/` 更硬）：安装前对假实例做一次「相对路径 → sha256」全量清单，安装后再做一次，
  **diff 只允许出现「我们声明写入的路径」**（`unimute-install.json`、`versions/1.20.1-unimute/*`、`libraries/dev/unimute/*`、
  官方形态下的 `launcher_profiles*.json`、`unimute-backup/**`）——它能抓到间接写入（临时文件、锁文件、日志落盘）；
  同一断言覆盖 `saves/**`、`options.txt`、`mods/*.jar`（内容与 mtime 都不许变）；
- **手动路径同形态**：另起一个假实例，严格照《安装说明》手工做一遍，两棵树的 `find -type f | sort` 与逐文件 sha256 **必须完全一致**；
- **幂等**：同一实例连跑两次安装 → 第二次 `INSTALL_ALREADY_INSTALLED`，备份目录数仍为 1、profile 条数不增加；
- "扰动输入必须不生效"的证伪用例：备份清单里改一条 sha256 → 回滚必须拒绝而不是"尽力还原"。

## 8. 已拍板（2026-12-12，Captain 定）

1. **多个 1.20.1 变体**：优先 `inheritsFrom` 为空的原版；找不到原版 → 拒绝 `INSTALL_VERSION_AMBIGUOUS` 并列 id，
   用户 `--version-id=` 显式指定后才继续。**不确定就拒绝，不猜。**
2. **不做"直接改原版 json"的第二形态**：只有"新增 `versions/1.20.1-unimute/` + 继承"这一种。可回滚性最好，原版启动不受影响。
3. **两个 `launcher_profiles*` 都存在时拒绝**（`INSTALL_PROFILES_AMBIGUOUS`），由用户 `--profiles=` 指定目标文件。
4. **继承链由我们合并（B）**：依据是 1.2 节的代码事实与 dry-run（父版本探针 0 命中）；安装程序写合并后的完整 json。
5. **合并逻辑复用 `VersionMerge`**（不新写一份），并顺手给这一栏补上真实消费者；参数去重键见 1.3。
6. **事实登记**：`docs/known-gaps.md` 增一节写明「启动主路径不解析 `inheritsFrom`，靠启动器先合并再透传」——
   这不是缺陷，但它是「安装程序必须落完整 json、手动路径不能只写别名」的依据。

## 9. 本轮状态

设计定稿，**停在这里**，等 A4 落地后再开工实现。实现只需 `boot/**` 的既有产物（`entry-jar.sh` + `Pcl2VersionJson`），与 A4 无文件冲突。
