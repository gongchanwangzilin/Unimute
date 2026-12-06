# shim-surface: 垫片面的唯一基准产出方

这五张表由本脚本产出，**别人不要手改**：

| 文件 | 内容 |
| --- | --- |
| `libs/shim-upstream-surface-<sha8>.tsv.gz` + `.properties` | 上游成员集基准（按内容寻址） |
| `handoffs/shim-surface-gaps.tsv` | 差异与处置（缺口表） |
| `handoffs/shim-surface-marks.tsv` | 人工裁定（精确行 + 带守卫的 RULE 行），重生成时叠加 |
| `handoffs/shim-surface-extra.tsv` | 多出来的可见成员，按引用面排序 |
| `handoffs/shim-surface-priority.tsv` | 派活顺序（包排名 + 引用面最高的成员 + 签名冲突） |
| `handoffs/shim-surface-fill-baseline.txt` | 闸门的棘轮基线 |

## 本机不许跑 gradle

这台 16 GB 的设备有停跑令，构建走 CI。**比对用的「我们自己的编译产物」直接取 CI 已经产出的那一份**：

```bash
# 1. 找到要重生的那条分支最近一次 CI run（拿到 run id 与 run 里的 unimute-build-<sha> 产物名）
gh run list --branch <branch> --limit 1 --json databaseId -q '.[0].databaseId'
gh api repos/gongchanwangzilin/Unimute/actions/runs/<run-id>/artifacts \
    -q '.artifacts[]|select(.name|startswith("unimute-build-"))|.name'

# 2. 下载并解包（产物里有 build/classes/java/main）
gh run download <run-id> -R gongchanwangzilin/Unimute -n "<artifact-name>" -D <dir>

# 3. 用产物重生（脚本自己会进 build/classes/java/main）
python tools/shim-surface/shim-surface.py --repo . --classes-from <dir>
```

`--classes-from` 传**绝对路径**（`C:/...` 或 `/home/...`），`~` 在部分 shell 下不会被展开。

## 补完成员之后

谁往垫片里补了成员，闸门就会因为「计数与基线不符」而红——这是设计如此。**那一批里必须同时重生这五张表**（或通知基线维护者重生），否则闸门会一直红到有人来做。补完的成员对应的行会被脚本自动删掉，`marks` 里指向它的精确裁定会以 `unused marks` 打出来，一并删掉。

## 引用面

`--refs` 默认读 `~/.capy/work/corpus-scan/refs.<artifact>.tsv`（45 件 1.20.1 语料的逐制品引用表）。语料的 sha 摘要印在缺口表的表头里；换过语料就要重跑。
