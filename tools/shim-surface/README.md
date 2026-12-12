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

闸门**只拦涨**：计数超过基线是红（新增缺口，先处置再改基线）；计数低于基线放行，但会打一行 `ratchet stale` 提醒下调基线，并按 `owner.missing.*` 那一栏点名**是哪个 owner 降的、降的是「补掉」还是「改判」**（总数同额下降=补掉，总数不变=这些行被改判成 `deferred`/`declared-gap`）。补完的成员对应的行会被脚本自动删掉，`marks` 里指向它的精确裁定会以 `unused marks` 打出来，一并删掉。

基线维护批的规矩：**补完成员的那一批里重生这五张表**（或通知基线维护者重生），把基线一起降下来；不降不会红，但 `ratchet stale` 会一直挂着。

类级行（`absent-class` / `own-class`）也收 `declared-gap`：整族类按裁定不做时（例如要先建五个前置类的那一族），必须能连码与理由一起落进表里。只收类级两栏的话，这种裁定在标记文件里写了、生成器也照着写了，读表的口却抛异常——闸门就红在格式上而不是事实上。

合并摘要读一行就够：

```
shim.surface missing=1601 referenced=245 extra=252 gaps=1059 unassigned=98 table=…
```

`missing` 对不齐的缺失成员、`referenced` 其中被 1.20.1 语料引用过的、`extra` 多出来的可见成员、`gaps` 还没处置的缺失（债）。这四个数的单位都是**成员条**，与模组屏按**件**数的 `gaps` 不是一回事，报表里不许混着报。

## 引用面（`refs` / `refs_source` 的口径）

`--refs` 默认读 `~/.capy/work/corpus-scan/` 下的逐制品扫描表（45 件 1.20.1 语料），语料摘要印在缺口表表头。**引用面必须同时算三处**，否则会漏掉一类真需求：

| `refs_source` | 证据 | 数据来源 |
| --- | --- | --- |
| `owner` | 模组里有一条成员引用打到这个成员（`getstatic`/`new`/`checkcast`/`invoke*`） | `refs.<artifact>.tsv` |
| `descriptor` | 这个**类**出现在被引用成员的描述符里（参数、返回、字段类型） | `classrefs.*.tsv` 的 `method-param` / `method-return` / `field-type` |
| `hierarchy` | 这个类出现在模组类的父类或接口上 | `classrefs.*.tsv` 的 `super` / `interface` |
| `-` | 三处都没有证据 | — |

第一版只算了 `owner`，于是 `PlayMessages$SpawnEntity` 被记成 `refs=0`——它其实被 create 的 `PackageEntity#spawn` 签名引用（`descriptor` 那一档）。**排序派活前先看 `refs_source`**：`descriptor` 档的成员同样是真需求，只是调用点在签名里。`refs` 取「有证据的制品数」，同一成员三类证据取最强的一档（`owner` > `descriptor` > `hierarchy`）。
