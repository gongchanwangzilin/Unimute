# 静态检查规则（第一轮）

规则实现基于 javac 自身的语法树（`com.sun.source`），不是正则匹配：正则无法区分「catch 里抛异常」与
「catch 里把异常变量名当字符串提了一次」。执行器是 `dev.unimute.check.StaticCheckRunner`，入口是 `StaticCheckMain`。

## 规则表

| 规则 | 含义 | 对应条款 | 违规样本 |
| --- | --- | --- | --- |
| `SC001` | catch 块为空：异常被完全吞掉 | CLS-002 | `src/test/resources/staticcheck/violations/Violations.java` |
| `SC002` | catch 块既不抛出也不生成拒绝记录（仅记录日志或仅兜底） | CLS-002 | 同上 |
| `SC003` | null 守卫分支静默退出或返回默认值 | CLS-003 | 同上 |
| `SC004` | catch 块内以默认值兜底返回 | CLS-003 | 同上 |

## 唯一合法的失败出路

一条 catch 块或一个 null 守卫分支，若没有 `throw`，就必须调用**拒绝汇**：
方法名等于 `refuse`、`emitRefusal`、`reportDefect`、`requirePresent`、`failWith`，或以 `refuse` 开头后接大写字母
（例如 `refuseModDefect`、`refuseOutcome`）。

这条约定不是风格偏好，而是让「有没有报告失败」成为语法可判定的事实。第一轮实现时就撞上了它：
`FabricConverter` 的 catch 分支调用的是 `modDefectInPlace`，语义上确实生成了拒绝记录，但命名不在拒绝汇里，
SC002 与 SC004 各命中一次。修正方式是把调用改名为 `refuseModDefect`——**改代码，而不是加豁免**。

## 唯一允许的豁免：`@ExplicitAbstain`

`@ExplicitAbstain(clause = "CLS-003", reason = "...")` 必须同时给出条款编号与具体理由，且条款必须在
`contracts/clauses.json` 中真实存在（`StaticCheckRulesTest#abstainAnnotationMustCiteExistingClause` 校验）。
当前 `src/main/java` 中豁免数为 **0**。

## 反隐藏设计

1. **没有排除名单**。`checkAll` 只接受根目录，内部递归收集全部 `.java`；不存在 ignore 文件或行内关闭注释。
2. **解析失败即报错**。源文件无法解析时抛出 `IllegalStateException`，绝不「跳过这个文件继续检查」——
   否则缺陷会藏进解析失败里（`StaticCheckRulesTest#unparsableSourceFailsInsteadOfBeingSkipped`）。
3. **空输入不算通过**。`check(List.of())` 抛 `IllegalArgumentException`，避免检查器在没检查任何东西时报 OK。
4. **对自己生效**。`./gradlew staticCheck` 的扫描范围包含加载器自身源码，且 `check` 任务依赖它（CLS-014）。

## 已知范围限制（v1，明确写出而不是假装没有）

- SC003 只识别 `== null` / `!= null` 形式的守卫。`Objects.isNull(...)`、`Optional.isEmpty()` 形式的提前返回
  不在 v1 规则覆盖内。这是**已声明的缺口**，不是静默放行：第二轮扩展规则时必须同时补违规样本。
- 规则只看语法树，不做数据流分析：`try/catch` 中把异常存进字段再统一上报，对 SC002 而言算「调用了拒绝汇」，
  前提是上报点确实以拒绝汇命名。

## 如何运行

```bash
./gradlew staticCheck          # 只跑静态检查，输出 OK: 0 findings 或逐条发现
./gradlew check                # staticCheck + 全部契约测试
```

发现格式固定为 `file:line:column [RULE] message`，便于机器解析与 CI 日志检索。
