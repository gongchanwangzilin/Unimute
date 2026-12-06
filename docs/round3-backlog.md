# 第三轮待办（人工裁决时给定的优先级）

来源：第二轮交付的人工复核意见。三条必做、两条规则已进 `AGENTS.md`、三条已知边界继续记录。

## 必做（按优先级）

1. **预检消费细粒度失败码**（最高优先）。`MixinPreflight` 目前只用布尔 `resolves()`，`JarInjectionTargetRegistry`
   的四种细分失败码（类缺失 / 成员缺失 / 越界形态 / 声明格式错）没有进入拒绝理由。用户拿到的拒绝记录只会说
   「目标不存在」，说不清是哪一种——这直接削弱了「拒绝理由必须可执行」。
   改动点：`InjectionTargetRegistry` 增加细粒度返回，`MixinPreflight#collectUnresolvedTargets` 按种类生成 detail，
   每个种类一个用例。
2. **NeoForge 的真实消费者**。`NeoForgeModsToml` 目前只被测试消费。需要 NeoForge 转换器（哪怕只覆盖
   `neoforge.mods.toml` + 一个入口点 + 一个 Mixin 配置），或至少一个 NeoForge 样本接入 `LoaderPipeline`，
   否则「M3 可被真实消费者使用」没有证据。
3. **一层继承推断，并把「缺口导致的拒绝」与「真实缺陷」区分开**。`HostClassIndex` 不做继承推断，
   父类声明的方法一律判为不解析——保守但会误拒合法模组。第三轮至少实现直接父类一层，
   并给这类拒绝单独的失败码（例如 `MIXIN_TARGET_INHERITED_UNSUPPORTED`），使拒绝率统计不把
   「加载器没实现」和「模组真有问题」混在一起。

## 已进仓库的硬规则（本轮新增，`AGENTS.md` 第 8、9 条）

- 每轮结束前必须提交到指定分支；**未提交视为本轮未完成**（第一轮教训：交付文件无跟踪状态）。
- 监测记录命名 `records/roundN/monitoring-NNNN.json`（NNNN = 轮次 × 1000 + 序号），
  `artifactsReviewed` 必须覆盖全部被评审产出，违规项必须引用对应 REJ/REG 编号。

## 建议新增的静态规则（人工意见，未实现）

- **sealed 结果类型的失败分支必须被消费**：若能忽略失败分支而不触发编译错误或静态检查，
  sealed 类型只是形式上的改进。需要一个规则检查 `switch` 是否穷尽、失败分支是否被处理或传播。

## 继续记录的已知边界（不强行扩展）

- `SC003`/`SC005` 只认 `== null` 与 `Objects.isNull/nonNull`；`SC006` 只认语法可判定的 Optional 接收者。
- 依赖版本范围只做无损搬运，不做区间求解与替代。
- 冲突判定只覆盖 `OVERWRITE` 排他策略；`INJECT`/`REDIRECT` 的重叠语义未定义。
