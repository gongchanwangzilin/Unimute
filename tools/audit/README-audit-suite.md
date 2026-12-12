# 审计脚本套件（UNIM-147）

五个「机器可跑」的检查，配合既有 `hidden_audit.py` / `staticCheck` 使用。全部只读仓库，
不联网、不调 javac、不写任何仓库内文件（报告写到 `--tsv` / `--json` 指定的路径）。

| 脚本 | 判据 | 当前基线（head `d60b9570`） |
| --- | --- | --- |
| `unconsumed.py` | public/protected 成员在产品路径 0 引用（排除垫片前缀、`values()` 遍历） | hard **104**，枚举经 values() 21 |
| `code_producer.py` | 码表 ↔ 产出点双向对账（登记无产出 / 产出点写裸串） | 登记无产出 **13**，裸串码 **27** 个 / 96 处 |
| `silent_fallback.py` | `orElse` 哨兵 / `Optional.empty()` 当失败 / `continue` 无台账 / `catch` 只日志 | HIGH **0**，MED 281 |
| `test_outside_temp.py` | `src/test` 往用户家目录、`.capy`、`.unimute` 写盘 | **0** |
| `adversarial_selfmade.py` | 10 个自造畸形件跑真入口，三项同看 | 1 CRASH（截断 fabric.mod.json） |

## 用法

```bash
python tools/audit/unconsumed.py --root . --baseline tools/audit/baseline/unconsumed-baseline.json
python tools/audit/code_producer.py --root . --baseline tools/audit/baseline/code-producer-baseline.json
python tools/audit/silent_fallback.py --root . --baseline tools/audit/baseline/silent-fallback-baseline.json
python tools/audit/test_outside_temp.py --root . --baseline tools/audit/baseline/test-outside-temp-baseline.json
```

每个脚本都有 `--self-test`（正反例）、`--write-baseline`（写基线，文件头记 head sha 与生成时间）、
`--baseline`（比对：**新增即红，退出码 6**；消失只报 GONE，不自动当修复）。

## 基线口径

基线文件头写 `head` = 生成时那棵树的 sha。**换树重跑要写新基线文件名**，不同口径的两份数不许相减——
这条与 `hidden_audit.py` 的基线规则一致（`baseline-diff` 的 scope_notes 同样要求）。

`adversarial_selfmade.py` 需要 `--classpath` 与 `--host`（一个含 `net/minecraft/client/MinecraftClient.class`
的最小宿主 jar），不设默认值：机器相关的输入猜一个默认值等于拿别人的旧数据当基准。
