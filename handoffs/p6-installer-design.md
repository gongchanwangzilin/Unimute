# P6 安装程序设计（只设计，本轮不写代码）

目标：把用户**已有的一个实例目录**（含 `versions/<id>/<id>.json`、`mods/`、`config/`）变成"能用 Unimute 启动"，
不改用户原有的任何版本条目、不动存档；并且**手动路径与安装程序走同一套产物、产生同样的目录形态**。

---

## 0. 产物：两件，两个入口，同一套文件

| 产物 | 内容 | 生产者 |
| --- | --- | --- |
| `unimute-boot-<ver>.jar` | 我们的入口 jar，`Main-Class: dev.unimute.boot.UnimuteEntry`，运行时依赖全塞在里面 | 既有 `scripts/entry-jar.sh`（`dist/unimute-boot-<ver>.jar`） |
| `1.20.1-unimute.json` | 版本别名 json（`inheritsFrom: 1.20.1`，`mainClass` 指我们的入口，`libraries` 只加我们这一条） | 既有 `dev.unimute.boot.launcher.Pcl2VersionJson` 的产出形态，发行包里带一份填好的模板 |
| `unimute-installer.jar` | 安装/回滚程序（GUI 与 CLI 同一个 main） | 本轮只设计 |

**关键设计决策：不改用户已有的 `versions/1.20.1/<id>.json`，而是新增一个版本目录 `versions/1.20.1-unimute/`。**
理由：① 原版启动器/PCL2/HMCL 都支持版本继承（`inheritsFrom`），classpath、参数、assets 全由父版本给，
"按现状保留"因此是继承的语义而不是复制；② 用户仍能用原版 1.20.1 启动（不被我们破坏）；
③ 回滚 = 删我们新增的那几个路径，逐文件哈希可以做到与安装前完全一致。

---

## 1. 实例形态判定（顺序固定，判不出就拒绝，不猜）

输入**只有一个目录**（用户在 GUI 里选、或 CLI `--dir`）。按下面的顺序判，第一个命中即定：

| # | 条件 | 结论 |
| --- | --- | --- |
| 1 | 目录不存在 / 不是目录 / 不可写 | 拒绝 `INSTALL_DIR_ABSENT` / `INSTALL_DIR_NOT_WRITABLE` |
| 2 | `versions/<id>/<id>.json` 一个都没有 | 拒绝 `INSTALL_VERSION_ABSENT`（提示：官方启动器需先启动一次 1.20.1；PCL2/HMCL 需先装过 1.20.1） |
| 3 | `versions/` 里能读出 `id=1.20.1`（或 `inheritsFrom=1.20.1`）的版本条目 | 目标版本 = 它；**多个**且没给 `--version` → 拒绝 `INSTALL_VERSION_AMBIGUOUS` 并列出候选 id |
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

---

## 2. 改哪些文件（逐条）/ 一律不碰

### 会写（全部是新增或"我们自己的"文件）

| 路径（相对实例根） | 动作 | 为什么必须 |
| --- | --- | --- |
| `versions/1.20.1-unimute/1.20.1-unimute.json` | 新增/替换 | 启动器发现"我们的版本"的唯一入口；`mainClass` 换名就在这里 |
| `libraries/dev/unimute/unimute-boot/<ver>/unimute-boot-<ver>.jar` | 新增/替换 | 入口 jar 的约定位置（json 的 `libraries` 按 Maven 坐标引用它，PCL2 与官方都按此路径找文件） |
| `launcher_profiles.json` | **仅在类型=官方且文件存在时**：追加一条 profile | 官方启动器靠 profile 才能在"启动选项"里列出它；追加不删改既有条目 |
| `unimute-install.json` | 新增/替换 | 安装台账：本次写了哪些文件、备份目录、每文件 sha256、时间戳、工具版本。回滚靠它 |

`launcher_profiles.json` 如果存在但**解析不了**（非法 JSON）：拒绝 `INSTALL_PROFILES_UNREADABLE`，不重建、不覆盖——
那可能是用户的启动器正在写它，覆盖一次就丢用户所有 profile。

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

---

## 6. 手动方法（同一套产物、同样形态）

发布包里三个文件：`unimute-boot-<ver>.jar`、`1.20.1-unimute.json`、`README-install.txt`（本节的文本版）。

1. 关掉启动器。
2. 建目录 `libraries/dev/unimute/unimute-boot/<ver>/`，把 `unimute-boot-<ver>.jar` 放进去。
3. 建目录 `versions/1.20.1-unimute/`，把 `1.20.1-unimute.json` 放进去（文件名必须与 json 里的 `id` 相同）。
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
- "扰动输入必须不生效"的证伪用例：备份清单里改一条 sha256 → 回滚必须拒绝而不是"尽力还原"。

## 8. 开放问题（需要 Captain/用户拍板）

1. **实例目录里同时存在多个 1.20.1 变体**（例如 `1.20.1-forge-47.4.28` 与 `1.20.1`）：默认继承哪个？
   我的倾向：优先 `inheritsFrom` 为空的原版 `1.20.1`；没有则拒绝 `INSTALL_VERSION_AMBIGUOUS` 让用户选。
2. **是否允许直接改原版版本 json**（"手动替换 mainClass"那条更短的路径）：本设计**不做**，理由是破坏用户原版启动、
   且回滚需要备份+还原原 json（可以做到，但收益小于风险）。若用户坚持要"就一个 json 的改法"，作为第二形态再评估。
3. 官方启动器的 `launcher_profiles.json` 有两个叶子文件（`_microsoft_store`），是否两个都写？倾向：只写存在的那个，两个都存在则拒绝让用户选。
