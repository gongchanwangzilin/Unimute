# 安装器码表（`dev.unimute.install.InstallCodes`）

安装器的失败只出现在它自己的一行判决里：`REFUSED code=<码> evidence=<证据> next=<下一步>`。
**这些码不进 `failure/Refusals`**——那是加载器的制品级拒绝码表，混进去会把拒绝分母带歪。

| 码 | 含义 | 玩家该做什么 |
| --- | --- | --- |
| `INSTALL_DIR_ABSENT` | 选中的目录不存在（或 `--dir` 没给 / 指向文件） | 确认选的是启动器的实例（游戏）目录，里面应有 `versions/` |
| `INSTALL_DIR_NOT_WRITABLE` | 目录不可写（权限 / 只读 / 被占用 / 写失败） | 关掉启动器后重试；或把实例复制到可写位置 |
| `INSTALL_VERSION_ABSENT` | 目录里没有任何 `versions/<id>/<id>.json` | 先用启动器把 1.20.1 启动一次；确认选的是游戏目录 |
| `INSTALL_VERSION_AMBIGUOUS` | 有多个 1.20.1 系列且没给 `--version-id` | 用 `--version-id=<id>` 指定要继承的版本 |
| `INSTALL_TARGET_VERSION_NOT_1201` | 有版本但没有 1.20.1 系列 | 本发行只支持 1.20.1，先装 1.20.1 |
| `INSTALL_LAUNCHER_UNRECOGNISED` | 认不出启动器（输出里会列"找过的键"） | 确认是实例目录；或用 `--launcher=official\|pcl2\|hmcl` |
| `INSTALL_PROFILES_UNREADABLE` | 官方启动器的 profiles 文件读不出来 | 关掉官方启动器后重试；我不会覆盖读不出来的 profiles |
| `INSTALL_PROFILES_AMBIGUOUS` | 两个 `launcher_profiles*` 同时存在 | 用 `--profiles=<要写的那一个>` 指定 |
| `INSTALL_PARENT_JSON_UNREADABLE` | 父版本 json 读不出来 | 用启动器修复/重下 1.20.1 |
| `INSTALL_PARENT_JSON_INCOMPLETE` | 父版本 json 缺 `libraries` / `arguments` / `javaVersion` | 用启动器修复或重装 1.20.1 |
| `INSTALL_BACKUP_FAILED` | 备份写失败（空间 / 占用 / 权限） | 关启动器、查磁盘空间后重试；备份没成功不会改任何文件 |
| `INSTALL_ALREADY_INSTALLED` | 已经装过（台账与磁盘一致） | 要重装加 `--reinstall` |
| `ROLLBACK_BACKUP_INCOMPLETE` | 回滚时备份缺失或某条哈希不符 | 备份被动过；不会用不完整的备份覆盖现有文件 |
| `ROLLBACK_MODIFIED_BY_USER` | 回滚时发现我们创建的文件被用户改过 | 输出里列出被改文件；自行确认后再删 |
| `INSTALL_ROLLBACK_MISMATCH` | 回滚后自证失败 | 把输出发给我们，并从备份目录手工恢复 |

## 与设计稿的关系

- 设计：`handoffs/p6-installer-design.md`（形态判定、备份布局、回滚判据、手动路径）。
- 本页只回答「码 → 玩家做什么」。新增码必须同时改本页与 `InstallCodes`，
  用例 `InstallerRoundTripTest#everyCodeIsDocumented` 会断言两边不漏。

## 未验证（玩家应当知道）

**安装程序未在真实启动器（官方启动器 / PCL2 / HMCL）上做过端到端验证**：目前全部判据都在临时目录里的假实例上，
「装完在启动器里真的能选到 `1.20.1-unimute` 并启动成功」这一步没有实测。装完请按第 5 节的两行日志自查；
如果你在真实启动器上装失败了，把安装输出的 `REFUSED code=…` 那行和启动日志一起发给我们。
