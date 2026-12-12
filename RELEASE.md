# 发布清单（Beta1.0 · Minecraft 1.20.1）

这份文件只写**谁会读、读了能做什么**的事实。发行物自己会说话的地方，这里只给读法，不复述数字。

> **当前 34 件真实制品的实测数（判定面，CI batch）：**
> **PASS 定义已改（2026-12-12，`fix/pass-includes-injection-debt`）**：`PASS ⇔ 该制品的 `artifact … gaps=` 为 0`，
> 而这一个数现在由产品自己按**制品**求并——转换期缺口、注入面那几轮的欠账、以及进同一份记录的其它欠账全算在内；
> 脚本不再数 `DEBT` 行、也不再从 `DEBT … 模组=` 字段重算（那是两份事实）。
> 改之前同一个 `balm-forge-1.20.1-7.3.44.jar` 在 batch 里被判 PASS、在 single 里被判 PARTIAL：batch 侧按 `模组=` 归件，
> 而注入面欠账行没有这个字段，那一栏恒为 0。改之后它按 27 条（本机）/ 32 条（改前的 CI 那份日志）掉出 PASS，
> `cloth-config-11.1.136-forge.jar` 仍是唯一 `gaps=0` 的干净件。
> 逐件行另外带 `surface=evaluated|skipped`：整批更早阶段被拒时预检没跑，`gaps=0` 只是「没评过」，这种行记 `NOT_MEASURED`，
> 不进分子。**发布数字只认 CI 的 batch 结果**（按分组；`NOT_MEASURED` 单列，既不进分母也不进分子）；
> 本机 `single` 那一组读数只作产线自检，不进本文件、不当趋势。详见 `docs/known-gaps.md` 顶部与 `handoffs/acceptance-runbook.md`。
> 带着缺口加载的每一件都会在启动摘要的「本次加载我们放弃了什么」里逐条点名。

## 1. 发什么

| 产物 | 由谁产出 | 读法 |
| --- | --- | --- |
| `unimute-loader.jar` | `bash scripts/loader-dist.sh`（含映射表与垫片） | `unzip -p <jar> META-INF/unimute-shim.json` |
| 入口 jar | `bash scripts/entry-jar.sh` | 同上 |

两份产物都从成品 jar **回读核对**过 manifest 与自证文件，对不上打包就失败——所以发布前不必再手工猜版本。

## 2. 版本自证（发布前逐份核这一个动作）

```bash
unzip -p <jar> META-INF/MANIFEST.MF | tr -d '\r' | grep -E 'Implementation-Version|Unimute-Minecraft-Version'
unzip -p <jar> META-INF/unimute-shim.json
```

两份都要给出 `0.1.0-beta1` 与 `1.20.1`。**只有一处有、或两处不同，就不是这一版**：
版本串的唯一来源是 `build.gradle` 的 `version` 行，两个打包器从它渲染，任何一处对不上都说明打包路径没走到。

运行期同一串还会印在启动日志里，便于玩家与排查者对齐：

```
UNIMUTE_VERSION version=0.1.0-beta1 source=manifest jar=<文件名> property=<计划传下来的值>
```

`source=absent` 表示这份产物没有版本戳（未经打包器的 classes 目录形态），此时 `jar=` 会指名是哪个文件。

## 3. PCL2 别名 json（`<版本目录>/<id>/<id>.json`）

由 `bash scripts/pcl2-alias.sh --parent 1.20.1.json --entry-jar <入口 jar> --out-dir <版本目录> --id <id>` 生成。

**`downloads.artifact.url` 留空是刻意的**：它的取值是发布者发布之后才存在的东西（本版资产的下载地址），
生成时写任何值都是编的。JSON 不支持注释，所以这一条只在这里说明，不改别名 json 的行为面。

- 留空的含义：**本地版本目录方式**（把 jar 放进 `.minecraft/versions/<id>/`）不需要该字段，PCL2 按路径识别；
- 发布后由**发布者**填入本版资产的下载地址，再对外分发；
- 这条「留空 → 发布后填」是流程约定，不是缺陷；判据在 `SMOKE.md` 的待验项里。

## 4. 校验和

发布时随产物给出 `SHA256SUMS`；其内容以**发布那一刻盘上的字节**为准，任何人重算都可以复核。
本文件不复述 sha 值——写死在这里的数第二天就会过期。

## 5. 安装程序（`unimute-installer.jar`）

安装程序把玩家已有的实例变成「能用 Unimute 启动」：`java -jar unimute-installer.jar install --dir "<游戏目录>"`，
它只新增 `versions/1.20.1-unimute/`、`libraries/dev/unimute/unimute-boot/<ver>/` 与一条官方启动器 profile，
先备份到 `unimute-backup/<时间戳>/` 再动手；`rollback` 一键还原。码表与每种失败的下一步见
[`docs/installer-codes.md`](docs/installer-codes.md)。

**已知未验证（发布时必须随发行说明一起对外）**：

> 安装程序**未在真实启动器（官方启动器 / PCL2 / HMCL）上做过端到端验证**。
> 目前全部判据都在临时目录里的假实例上；「装完在启动器里真的能选到 `1.20.1-unimute` 并启动成功」这一步没有实测。
> 装完请确认日志里出现 `UNIMUTE_ENTRY passThroughArguments=…` 与 `mod-mappings tables=…` 两行；
> 失败请把安装输出的 `REFUSED code=…` 行与启动日志一起发给我们。

另：「目录只读」这一条拒绝的反向用例只在类 Unix 上跑过，**未在 Windows 上验过**（Windows 上只读目录的行为不可靠）。
