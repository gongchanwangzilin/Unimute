# A4 注入落点：代码相同（双持）/ 代码不同（玩家选）— 设计 v2

口径：用户 2026-12-12（经 Captain）——**只有两条出路**；**没有「判不了」**，算不出来是 `LOADER_DEFECT` 拒绝。
状态：① ② 与引擎侧三态处置**已落地**（`198b8c5e5`、`a7f23fe8b`）；③ ④ 的 host 接线**未写**。

## ① 判定顺序（实现在 `inject/LandingPayload`）

```
字节层：类文件 sha256 相同 且 成员键相同 → Same(evidence=class-bytes)   ← 只对「同一个方法」成立
        （类字节相同但成员不同 = 同一个类里两个处理器，方法体可以完全不同，绝不能短路）
        适用范围：类文件逐字节相同 ⇒ 该类里每个方法体也逐字节相同，所以这一刀对「两侧是同一份类字节」
        永远安全——双加载器把同一份 jar 的同一个类装两遍，以及两个不同类文件碰巧相同，都在这个范围内。
归一化层：字节不同才跑 → 去掉指令偏移/局部变量槽号/常量池顺序/行号/调试信息/栈帧/标签序 → 逐条比
          相同 → Same(evidence=normalized)；不同 → Different(第一条不同指令原文)
比不出来（字节读不出、方法体缺失、载荷里有 invokedynamic / 方法句柄 / 动态常量）
          → Uncomputable → REFUSED + INJECT_LANDING_COMPARISON_FAILED，按 LOADER_DEFECT 停下
```

`ASM 9.11` 没有 `readBytecode(MethodNode)`，所以「方法体 `Code` 字节 sha」这一层今天做不到，用上面的类字节快路径 + 归一化慢路径代替，`docs/known-gaps.md` 已写明语义等价与性能前提。

## ② API 双持的数据形状

```java
record Side(String mixinClass, String handler, String codeDigest) { String planKey() }   // planKey = mixinClass#handler
record DualApi(String landingKey, Side primary, List<Side> aliases)
```

**一份代码**：`InjectionEngine.transformClass` 里别名进 `keptOut`（`MixinMerge` 不搬第二份方法体），主副本照常合入宿主。
**两个 API 名**：`mergedHandlers.put(aliasPlanKey, primaryHandlerMethod)` —— 处理器查找表里两个键指同一个宿主成员，于是所有调用点（含别处另引用该处理器的计划）都落到同一段代码。别名若没有活调用点就只做映射、不写桥接字节（JVM 不允许两个方法共享 Code）。
**台账写什么**：别名一行 `APPLIED`，detail = 「一份代码两个名字（same-code:bytes|normalized）：本条处理器与 `<primary.planKey>` 的代码相同（`<codeDigest>`），只保留主副本那一份方法体，本条不重复写字节；API 名 `<alias>` 映射到主副本的宿主成员」。

## ③ 冲突交玩家

```java
record Conflict(String fingerprint, String landingKey, Side first, Side second, String reason)
fingerprint = sha256("INJECTION_LANDING_CONFLICT|" + landingKey + "|" + sorted(planKey_a, planKey_b))[:16]
```

**询问接口**：`LaunchChoice.ask(title, lines, optionCount)`（`boot/launchchoice/LaunchChoiceWindow` 原样复用，只吃这三个参数，最后 N 行是选项行）。两个选项：`Keep <modId> <mixin>#<handler>`；正文四段式（谁的账 / 人话 / 证据：landingKey + 第一条不同指令 / 怎么修）。
**落盘**：`config/unimute/conflict-choices.json`，复用现有 `ArbitrationChoices.Choice`：
`fingerprint=<上面的键>`、`kind="INJECTION_LANDING_CONFLICT"`、`subject=<landingKey>`、`chose=<存活侧 planKey>`、`disabledArtifacts=[]`（**注入级冲突不搬文件**，这是它与制品级冲突的关键区别）。下次启动按 fingerprint 命中 → 不问。
**重建入口**：`InjectionEngine.applyPerSource(mixins, targets, strict, Map<String fingerprint, String survivorPlanKey>)`（即 `run(..., landingChoices)`）。计划不序列化：同一输入再解析一次是确定性的，「重建」= 再跑一遍并按存活集合过滤。

**指纹不含字节 ⇒ 沿用上次选择必须留痕**：两侧代码内容变了而 `landingKey + planKey` 没变时，指纹相同，会直接复用旧选择。语义上对（玩家当初的意思是「这个落点保留谁」，不是「保留这段字节」），但**必须打一行**「沿用上次选择（fingerprint=…，landing=…）」——否则玩家会以为加载器自己替他做了决定。

**落盘与本次指纹对不上时**（制品升级、冲突消失、两侧换了版本）：键在文件里而本次没有对应冲突 → **忽略该键，并在启动摘要打一行**「上一条注入选择已不适用（fingerprint=…）」——**不许静默丢弃**（玩家要知道他上次的选择为什么没生效）。读不出选择文件（坏 JSON、版本不认识）→ **硬停**（`LAUNCH_CHOICES_UNREADABLE` 这类码）：读不出选择就等于替玩家猜他上次选了什么，按「不确定时默认拒绝」停下。今天的实现是 `ArbitrationChoices.load` 直接抛、到不了「问玩家」那一步；专用码待主在码表批里登记后替换这条抛。

## ④ 谁消费存活集合

`host/InjectionWiring.apply(mods, jarsByFileName, hostClasses, types, strict)` 公共签名**不变**，内部两步：
1. 用落盘里读回的 `landingChoices` 调一次引擎；读 `Outcome.landing()`（`Analysis{conflicts, dualApis, broken}`）。
2. `conflicts` 非空 → 逐个问 `LaunchChoice`（无界面 → `REFUSED`+`LaunchChoice.UNAVAILABLE`，不替玩家挑边）→ 落盘 → 用新 `landingChoices` **再跑一次引擎**，丢弃第一次的字节与台账。
`broken` 非空 → 直接带 `INJECT_LANDING_COMPARISON_FAILED` 拒绝，不问玩家。

**第一次必须无副作用**：它只产生分析，**不定义类、不写台账、不落字节**。落实方式与验收：第一次的 `Outcome` 只读 `landing()`，字节与台账整体丢弃；用例里断言第一次跑完 `HostClassLoader` 已定义类集合未变（引擎本身不定义类，这条钉的是「接线不许提前定义」），并断言询问发生在任何 `defineClass` 之前。

**`--strict` 下不问玩家**：严格模式语义是「不接受任何能力缺口」，冲突不能走「问完带着 `PARTIALLY_EFFECTIVE` 继续」这条路——`strict` 时遇到 `conflicts` 或 `broken` 一律 `REFUSED` 并逐条列出（`INJECT_LANDING_CONFLICT` / `INJECT_LANDING_COMPARISON_FAILED`），退出码 1。默认宽松 + 响亮、严格不带风险，与仓库既有口径一致。

## ⑤ 三态台账行 / 判决 / 退出码

| 情形 | 台账 | 判决 | 退出码 |
| --- | --- | --- | --- |
| 代码相同（主副本） | `APPLIED`（正常落点行） | 满效 | 0 |
| 代码相同（别名） | `APPLIED` + 「一份代码两个名字」 | 满效（无丢失） | 0 |
| **代码不同但落点不同** | **两行 `APPLIED`**（各改各的指令，互不相干） | **满效** | **0** |
| 代码不同、玩家已选（胜者） | `APPLIED` | 满效 | 0 |
| 代码不同、玩家已选（败者） | `SKIPPED` + `INJECT_LANDING_PLAYER_CHOSEN` | `PARTIALLY_EFFECTIVE`（有意的放弃，逐条列在启动摘要） | 0 |
| 代码不同、尚未选择 | `REFUSED` + `INJECT_LANDING_CONFLICT` | `REFUSED` | 1 |
| 比不出来 | `REFUSED` + `INJECT_LANDING_COMPARISON_FAILED`（`LOADER_DEFECT`） | `REFUSED` | 1 |

`INJECT_LANDING_CONFLICT` 现在**只**表示「真冲突且玩家还没选」——发现期产出，选完必须消失（换成胜者 `APPLIED` + 败者 `PLAYER_CHOSEN`）。

> **与 v3 的出入（2026-12-12 裁定）**：坏选择文件由「当作空表」改为「硬停」，理由见 ③ 末句。下一批不许按旧稿改回去。

## 待办（host 侧 + 用例）

`host/LandingChoiceGate`（读落盘 → 问 → 写落盘）+ `InjectionWiring` 两步调用 + `LoaderMain` 打印询问行 + 三条用例（等价合并/不等价后按存活集合重建/比不出来拒绝）+ `docs/refusal-codes.json` 重生成。
