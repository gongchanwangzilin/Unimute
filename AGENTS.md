# Unimute —— 仓库约定

把 Fabric / Forge / NeoForge 三类模组转换到**同一种中间表示**（UMIR），再由我们自己的宿主加载器执行。
转换器读 jar、读声明、产出静态计划；宿主按插槽执行。插槽与中间表示由我们定义。

## 不可协商的规则

1. **契约必须可执行**。任何条款都要挂接测试、静态检查规则或 schema 指针，登记在 `contracts/clauses.json`。
   引用不到执行器的条款由 `ClauseCoverageTest` 判失败。禁止用自然语言当交付物。
2. **不允许隐藏错误**。禁止空 catch、仅记录日志的 catch、`if (x == null) return;` 式静默降级。
   由 `./gradlew staticCheck`（SC001–SC006）拦截，无排除名单。唯一豁免是 `@ExplicitAbstain`，且必须带条款与理由。
3. **不确定时默认拒绝**。证据不足的失败归 `LOADER_DEFECT` 并拒绝加载，绝不放行后运行期再看。
4. **失败三分法**。`LOADER_DEFECT` / `MOD_DEFECT` / `MOD_CONFLICT` 由证据形态判定，规则在
   `dev.unimute.failure.FailureClassifier`：冲突必须有可重算的最小见证，否则降级为加载器缺陷。
5. **转换要么完整要么拒绝**。`unmappedDeclarations` 非空即拒绝加载（CLS-006），不得部分加载。
6. **确定性**。转换输出不含时间戳、绝对路径；所有列表按固定排序键排序，结果与线程调度无关。
7. **契约冻结**。`contracts/frozen-files.json` 登记契约本体与既有测试的内容哈希，
   `ContractIntegrityTest` 比对；改动冻结文件会直接让构建失败。子 AI 不得修改契约来让自己的产出通过，
   主 AI 修改必须同时更新清单并留下决策记录。

8. **每轮必须提交**。本轮结束前必须把产出提交到指定分支；未提交视为本轮未完成（第一轮教训：
   交付文件无跟踪状态，下一轮开工才发现）。提交在验收清单里与测试同等地位。
9. **监测记录可追溯**。命名固定为 `records/roundN/monitoring-NNNN.json`（NNNN = 轮次 × 1000 + 序号），
   记录内 `artifactsReviewed` 必须覆盖所有被评审产出，违规项必须引用对应的 REJ/REG 记录编号。

10. **统计表不得伪装成实测**。没有真实制品语料的统计表，标题不得使用「拒绝率」或「实测」字样，
    必须在表格紧邻处标注「非真实模组语料」；用了真实下载制品的统计表必须写明制品名、校验和与下载来源。
    交付清单模板见 `docs/delivery-template.md`，规则由 `dev.unimute.contract.DeliveryDocLabelTest` 执行。

## 常用命令

```bash
# 工作流固定：写完文档与代码 → ./gradlew freezeContract → 一次提交
# freezeContract 必须是提交前的最后一步；提交之后再改任何受保护文件都会让门禁变红
./gradlew check        # 静态检查 + 全部契约测试（提交前必跑）
./gradlew staticCheck  # 只跑静态检查
./gradlew test         # 只跑测试
./gradlew freezeContract  # 主 AI 修改契约后运行：重算冻结清单与锚文件
```

## 目录

| 路径 | 内容 |
| --- | --- |
| `contracts/clauses.json` | 契约条款登记表（每条必须挂接执行器） |
| `contracts/verification-commands.json` | 可为拒绝记录引用的验证命令目录 |
| `contracts/frozen-files.json` | 契约冻结清单（内容哈希，主 AI 维护） |
| `schema/umir-v1.schema.json` | 中间表示规范（唯一权威载体） |
| `schema/decision/` | 三类决策记录 schema + 固定监测清单 |
| `src/main/java/dev/unimute/failure` | 三分法与拒绝记录 |
| `src/main/java/dev/unimute/convert` | 源加载器 → UMIR 转换器（能力白名单） |
| `src/main/java/dev/unimute/preflight` | 插槽解析与冲突预检 |
| `src/main/java/dev/unimute/check` | 静态检查规则 |
| `src/main/java/dev/unimute/decision` | 决策记录校验器 |
| `src/main/java/dev/unimute/depend` | 依赖声明映射（Fabric / NeoForge → 加载器无关声明） |
| `src/main/java/dev/unimute/preflight/host` | 宿主类结构索引与注入目标解析 |
| `src/main/java/dev/unimute/host` | 启动阶段装配：转换 → 预检 → 静态计划 |
| `records/` | 真实的决策记录（按轮次分目录） |
| `docs/` | 规范、规则说明、每轮交付清单 |
