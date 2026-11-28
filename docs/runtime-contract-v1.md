# 运行层契约 v1（runtime-contract-v1）

本轮只立判据与最小执行壳，**不接真实 Minecraft**：不加载游戏类、不改字节码、不实现任何加载器的事件总线语义。
每条规则都登记进 `contracts/clauses.json` 并挂执行器；裸文档不算交付。

## 一、为什么运行层需要另立判据

前六轮所有机制的前提是「输入静态、输出离散码」：契约哈希、拒绝码、三分法、静态计划，每一件都能用哈希或码判定。
运行层没有这种码——失败形态是「起来了但功能不工作」。没有判据，运行层写多少代码都无法验收。

本轮的判据是两条，二者都可在不接真实游戏的情况下执行：

1. **同一输入，两次运行的 trace 逐字节相同**（CLS-020）。
2. **trace 不同时，比对器必须指出第一处分歧**（部分 + 条目序号 + 双方值，CLS-021）。

换成真实游戏只换 trace 的内容，不换格式与比对器。

## 二、阶段与转移（CLS-018）

```
DISCOVER → CONVERT → PREFLIGHT → PLAN → REGISTER → INIT → TICK → SHUTDOWN
                                                        ↑  ↓
                                                        TICK（可重复 0..N 次）
```

| 阶段 | 允许做什么 | 禁止做什么 | 失败归哪一类 | 跨阶段携带 |
| --- | --- | --- | --- | --- |
| `DISCOVER` | 读制品条目名、按文件名排序 | 读模组代码、实例化任何类 | 制品缺失/不可读 → `MOD_DEFECT` | 有序制品列表（文件名） |
| `CONVERT` | 按元数据分派转换器，产出 UMIR | 部分加载：任一份拒绝即整体拒绝 | `unmappedDeclarations` 非空 → `MOD_DEFECT`（CLS-006） | UMIR 模组（按 modId 排序） |
| `PREFLIGHT` | 入口点参数能力检查 → 注入目标解析 → 冲突判定 | 在拒绝之后再继续「试试看」 | 目标缺失 → `LOADER_DEFECT`；冲突 → `MOD_CONFLICT`（须有最小见证） | 静态计划 |
| `PLAN` | 把计划冻结成注册表快照（slot, modId 排序） | 在计划冻结后再修改注册表 | 计划与预检不一致 → `LOADER_DEFECT` | 注册表快照 |
| `REGISTER` | 把快照登记为监听者并记录事件 | 跳过任何一条注册 | 注册与快照不一致 → `LOADER_DEFECT` | 注册表快照 |
| `INIT` | 按 modId → 插槽 → 类 → 方法顺序分发入口点 | 在未注册时初始化 | 入口点缺失 → `MOD_DEFECT` | 注册表快照、入口点序列 |
| `TICK` | 每 tick 按注册表顺序分发一次，之后记状态摘要 | 回退到更早阶段、或跳过 INIT 直接 tick | 阶段顺序错误 → `LOADER_DEFECT` | tick 序号、累计摘要 |
| `SHUTDOWN` | 关闭并记录最终注册表大小 | 终止后再进入任何阶段（含自身） | 阶段顺序错误 → `LOADER_DEFECT` | 最终注册表 |

**非法转移一律显式拒绝**：`Phase.IllegalTransition` 带「从哪个阶段、想进哪个阶段、原因」，原因是这三类之一——
「生命周期必须从 DISCOVER 开始」「跳过必须经过的阶段 X、Y」「SHUTDOWN 之后不得再进入任何阶段」。它可转成
`LoadRefusal`（码 `PHASE_TRANSITION_ILLEGAL`，`Attribution.LoaderInternal`，因此归 `LOADER_DEFECT`：阶段顺序是加载器自己的不变量，
不需要任何模组参与就能复现）。**这是 CLS-022 的执行形态：运行期的失败也必须落进三分法，不允许第四种"运行期错误"标签。**

## 三、trace 格式（CLS-019）

唯一权威载体：`schema/runtime-trace-v1.schema.json`。要点：

- 四个部分：`phases`（进入顺序，重复 TICK 逐条记录）、`events`（分发顺序）、`registry`（注册表快照）、`ticks`（每 tick 之后的摘要）；
- 不含时间戳、随机数、绝对路径：制品只写文件名，类只写类名，摘要由状态文本算出而不是取时间；
- 排序键固定：`registry` 按 (slot, modId, member)，`ticks` 按序号，`phases`/`events` 本身就是序列；
- `canonicalJson()` 逐字符由 `LoadTrace` 写死（不依赖 Map 迭代顺序或默认格式化器），因此「两次运行逐字节相同」是可以断言的。

**运行时专用字段只在这里**：UMIR schema 的字段集本轮一个字节都没扩。

## 四、比对器（CLS-021）

`TraceDiffer` 只做两件事：序列相等、快照相等。不等时按固定顺序 `phases → events → registry → ticks` 找到**第一处**分歧，
返回 `Divergence(section, index, expected, actual)`，`describe()` 形如
`第一处分歧：部分 registry 第 1 条；期望 …|OVERWRITE，实际 …|INJECT`。

只报最靠前的一处：同一处输入差异通常会在后面多个部分留下痕迹，全量输出只会用下游噪声掩盖根因。

## 五、合成模组端到端（CLS-020 / CLS-021 的证据）

fixture 是测试资源里真实编译出的类（`com.example.mod.ExampleMod`、`com.example.mixin.ExampleMixin`），
打进一个真实的 jar（`fabric.mod.json` + mixin 配置 + class 条目），走 jar → UMIR → 预检 → 注册 → init → tick×N → shutdown 全程，
**零 Minecraft 依赖**（宿主 jar 只用 `net.minecraft.client.MinecraftClient` 这个测试桩类，不含游戏代码）。

两条必须成立的用例：

1. 同一 fixture 跑两次，`canonicalJson()` 逐字节相同；
2. 把注册表里的策略从 `OVERWRITE` 换成 `INJECT`（`ModJarBuilder#fabricModWithInjectStrategy`），
   `TraceDiffer` 精确指向 `registry` 第 1 条并给出双方值。

## 六、本轮明确不做

- 不下载、不启动真实 Minecraft；不接真实模组；语料与真实制品测试不动（第五轮遗留口径不变）。
- 不做跨加载器互操作；不实现任何加载器的事件总线语义（阶段/顺序/快照这套骨架先在最小内核上成立）。
- 不扩 UMIR schema 字段集；运行时专用字段只写 `schema/runtime-trace-v1.schema.json`。
