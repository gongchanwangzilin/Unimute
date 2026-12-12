# 冒烟待验项（发布后由发布者执行）

这里的每一条都**没有通过记录**——它们要么需要真实玩家环境，要么需要发布之后才存在的东西。
按项目口径：没有证据就写「未跑」，不许把「看起来能用」记成通过。

## S1 · PCL2 本地版本目录方式能识别并启动

- **前置**：把本次发行的入口 jar 放进 `.minecraft/versions/<id>/`，同目录放 `scripts/pcl2-alias.sh` 生成的 `<id>.json`；
- **动作**：在 PCL2 里选中该版本并启动一次；
- **通过判据**（三条同时成立才记通过）：① PCL2 版本列表里出现该 id 且显示的是 Unimute 的版本串；② 启动后窗口标题是 `Unimute 0.1.0-beta1 (1.20.1)`；③ 日志里有 `UNIMUTE_VERSION version=0.1.0-beta1 source=manifest jar=<文件名>`；
- **`url` 字段**：本地目录方式**留空即可**，`downloads.artifact.url` 不参与该路径。发布者若改为分发下载地址，需另外验一次「从零安装」路径；
- **谁验**：发布者（不是由 Unimute 一侧代验）。
- **状态**：未跑。

## S2 · 进世界后标题也被改名

- **前置**：任意一次带模组的启动，加载快于观察起点（第十六轮实测形态）；
- **动作**：进到世界后看窗口标题；
- **通过判据**：`UNIMUTE_TITLE summary … result=set … title="Unimute …"`（`Preparing spawn area` 会开门闩），且窗口标题是 Unimute 的版本串；
- **反例**：`result=absent … reason=…` ⇒ 门闩仍没开或改名被判失败，贴 `gate=` 那行与本行回来；
- **只有 `pending` 没有 `summary` 不算结论**：收尾行由进程退出钩子兜底（`#378`），正常退出必有；
  两者都没有 ⇒ 进程被强杀或日志被截断，记「未跑」，不许补成通过或失败；
- **已经拿到的一半证据**：用户第十九轮实机截图 `~/.capy/files/file_01M95HBVYPV59SBDN407H6GN3S/image.png`
  里窗口标题为 `Unimute 0.1.0-beta1 (1.20.1) - fa944af0`——**标题由截图确认，日志侧当时只有 `pending`**；
- **状态**：未跑（截图已证标题，日志待一行 `result=set` 结案）。

## S2b · 主菜单换皮（Logo + 闪语）

- **前置**：S1 通过，且日志有 `UNIMUTE_UI pack=… logo=1024x256 logoBytes=… splash=unimute-<n> splashes=5 resourcePacks=[…]`；
- **动作**：停在主菜单，看大字 Logo 与那行闪语；
- **通过判据**：Logo 是我们的字（不是 Minecraft 的），且闪语行以 `unimute-` 开头——
  闪语随机抽取，**截图上出现这个前缀就等于「资源包真的被原版读到了」**，比任何日志行都直接；
- **反例**：Logo 是原版的 ⇒ `resourcePacks` 里没有 `file/unimute-ui`，或包内 `assets/minecraft/textures/gui/title/minecraft.png`
  尺寸不是 1024×256（原版按这个尺寸采样，尺寸不符会画糊/画缺）；
- **状态**：未跑（`#378` 之后第一次窗口验）。

## S3 · 连续三次冷启动

- **前置**：`bash scripts/consecutive-starts.sh`，三次各自独立的沙箱根；
- **通过判据**：`CONSECUTIVE_STARTS ok=3/3`，且每次 `verdict=RAN` / `crash_source=none` / 盘上没有新的 `crash-reports/crash-*.txt`；
- **状态**：未跑（等引导链在真实制品上稳定后再开）。

## S4 · 真实模组入口点执行

- **判据**：`entrypoints ran` 从 0 变 1，且探针 token 出现；
- **状态**：未跑（夜配置进库集合后由第十四轮窗口验）。
