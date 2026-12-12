# 隐藏错误审计 · 新基线（2026-12-12，树 `f5c67686`）

**这份是基线**：`tools/audit/baseline/hidden-audit-baseline-v9.json`，`--shape 1,2,4,5,8`（与 `run.sh` 默认一致），
运行退出码 **0**，`locate_failures = 0`。升基线之前先看 §4：这棵树包含「形状档案移出运行产物」那一笔。

## 1. 这次跑的是什么

| 项 | 值 |
| --- | --- |
| 树 sha | `f5c676864fa47ae6872a28c5d7718eb6304b8e2f`（分支 `chore/semantic-assets-and-baseline`，base `d60b9570` = 当时的 `origin/main`） |
| 工具 | `tools/audit/hidden_audit.py` `tool_version=0.1.0`、`tool_sha=8438c7ac76af` |
| 形态 | `1,2,4,5,8`（`run.sh` 的默认集合；**不要用 `1,2,4,5` 跑**，那会漏掉形态 8 的 39 条 `silent-skip`，两次读数就不可比） |
| 命令 | `python tools/audit/hidden_audit.py --root . --out build/audit --shape 1,2,4,5,8 --write-baseline tools/audit/baseline/hidden-audit-baseline-v9.json` |
| 规模 | `files_main=1169`、`files_test=601`、`loc≈285k` |
| 退出码 | **0**（自证通过、无指错行、无解析失败） |

## 2. 读数

```
HIGH=141  MED=597  LOW=3717  total=4455        （基线 entries = 141，键去重后等于 HIGH 条数）
```

HIGH 按类别：

| 类别 | 条数 |
| --- | --- |
| `test-only` | 67 |
| `registered-only` | 33 |
| `silent-skip` | 15 |
| `class-test-only` | 11 |
| `no-assertion` | 6 |
| `unconsumed` | 5 |
| `class-unused` / `write-only-field` / `placeholder-throw` / `stub-return` | 各 1 |

MED 597：`internal-only` 468、`unconsumed` 64、`silent-skip` 24、`stub-return` 24、`null-only-assert` 11、`empty-collection-field` 6。
LOW 3717：`shim-api` 3554、`stub-return` 89、`class-by-name` 28、`enum-table` 18、`assume-skip` 11、`weak-ref-only` 9、`test-only` 4、`template-default` 3、`unconsumed` 1。

测试面：`tests=2533`、`null_only=11`、`no_assert=6`、`files=601`。

## 3. 为什么先修了扫描器的定位比对（不是修发现）

第一次跑退出码 **4**，唯一一条：

```
FAIL: 1 条命中的位置不含对应成员名（扫描器自身缺陷）
  HE2-0347 src/main/java/net/minecraftforge/common/extensions/IForgeBlock.java:302
  该行既不含 isFertile 也不含证据 return false;：return  false;
```

源码那行原文是 `        return  false;`（`false` 前**两个空格**），定位校验按 `return false;`（单空格）比对。
按 `tools/audit/README.md` 的契约，退出码非零时报告不可采信——于是基线永远立不起来。

修法只有一处：`verify_locations` 比对前把两侧的连续空白压成一个空格（`_squeeze_ws`）。
**发现规则、阈值、基线键一字未动**；改的是「这一行说的是不是同一处位置」的比对形态。

自证（同一输入，唯一变量是空白处理）：

```
$ python tools/audit/locate_whitespace_selfproof.py
source        = '        return  false;'
evidence      = 'return false;'
before (raw substring)      hit=False  failures=1
after  (whitespace-squeezed) hit=True  failures=0
SELFPROOF: OK (before=red, after=green, only variable is whitespace normalization)
```

修后重跑：`locate_failures = 0`、退出码 0、HIGH 仍是 141（与修前那一发一致——说明修的是校验，不是发现）。

## 4. 跨树不可相减

旧基线 `6438e10b`（`hidden-audit-baseline.json` 与 v3–v8）**保留引用**，但它与本基线**不是同一棵树**；
HIGH 桶按 `(形态, 类别, 文件, 成员)` 聚合，文件增删与类别口径变化都会让两个数字不可相减。
**跨树只做形态对照，不许相减、不许当趋势。**

另外：本基线所在树含 `#470`（形状档案从 `src/main/resources` 移到 `src/test/resources`），
它**不改变** `src/main/java` 的任何成员，所以对 HIGH 桶没有影响；但**下一次**记基线时若含资源类形态（5）的规则变动，
必须先看 `meta.shapes` 与类别表再比。
