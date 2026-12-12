#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把产品**打出来的**台账读成结构化的「携带」与「拒绝」两栏。

判据只认 stdout 的判决行与台账行（stderr 是噪音）：
    PASS <artifact> mods=…                       整件进运行期
    REFUSED <artifact> code=<CODE> detail=…      整件被拒，带码
    refusal <CODE> clause=… subject=… detail=…   一条具名拒绝
    DEBT 放弃：<CODE> 模组=… 声明=… 位置=… 原因=…  一条「我们放弃了什么」
    GAP <CODE> mod=… decl=…                      一条缺口
    executed / registered / subscribed / clientHook …  落地记录（器的另一栏）

**没有判决行 = 没跑起来**，不是被拒绝：`rc=1` 与 JVM 未捕获崩溃撞码，
所以这里只看判决行；一条都没有就记 NOT_STARTED 并原样抄 rc。

输出 TSV：artifact  level  category  status  code  clause  subject  detail
  level=artifact 是整件结论（携带/拒绝都落在这一档），level=item 是具名的一条。
"""

import argparse
import csv
import os
import re
import sys

EXIT_OK = 0
EXIT_INPUT = 2

MEMBER_ANNOTATIONS = {"Shadow", "Final", "Mutable", "Unique", "Accessor", "Invoker", "Overwrite"}
INJECTION_ANNOTATIONS = {"Inject", "Redirect", "ModifyArg", "ModifyArgs", "ModifyVariable",
                         "ModifyConstant", "ModifyExpressionValue", "WrapOperation",
                         "WrapWithCondition", "ModifyReturnValue"}


def scope_of(line):
    """这条落地是模组自己的，还是我们内置垫片的。

    `source=BUILTIN` 的行是我们自己的兼容垫片落的点，**它不属于这个制品的声明**。
    把它们算进 carried，就会出现「一个没有任何 mixin 的 mod 也有 injection APPLIED=40」
    ——实测 cloth-config 就是这样（它一条 mixin 都没有）。
    """
    return "builtin" if "source=BUILTIN" in line else "mod"


def category_of_annotation(name):
    if name in MEMBER_ANNOTATIONS:
        return "member"
    if name in INJECTION_ANNOTATIONS:
        return "injection"
    return "unknown"


def category_of_location(location):
    if "#/entrypoints/" in location:
        return "entrypoint"
    if location.endswith("mixins.json") or "#/injectors" in location or "#/mixins" in location:
        return "injection"
    if location.startswith("jar!") or "/assets/" in location or "/data/" in location:
        return "resource"
    return "metadata"


def kv(text, key):
    """取 `key=value` 形态的一格：只取到下一个「空格 + 已知键名」之前。"""
    match = re.search(r"(?:^|\s)" + re.escape(key) + r"=(\S*)", text)
    return match.group(1) if match else ""


def parse(text):
    rows = []
    pending_code = ""
    pending_clause = ""
    for line in text.splitlines():
        if line.startswith("shadowed ") or line.startswith("  ") or line.startswith("\t"):
            continue
        if line.startswith("PASS "):
            name = line.split()[1]
            rows.append(dict(level="artifact", category="artifact", status="APPLIED",
                             code="", clause="", subject=name,
                             detail=line))
            continue
        if line.startswith("REFUSED "):
            parts = line.split()
            if len(parts) >= 2 and not parts[1].endswith(":"):
                subject = parts[1]
            else:
                subject = ""
            code = kv(line, "code")
            rows.append(dict(level="artifact", category="artifact",
                             status="REFUSED" if code else "REFUSED",
                             code=code, clause="", subject=subject, detail=line))
            continue
        if line.startswith("RUN-REFUSED"):
            # 运行期终局：整件没进运行期。码从它上面最近的 `refusal 桶/码` 取，
            # 判决行自己常常不带码——没有码的拒绝在按码聚合里会消失。
            code = kv(line, "code")
            if not code:
                code = pending_code
            rows.append(dict(level="artifact", category="artifact", status="REFUSED",
                             code=code, clause=pending_clause, subject="", detail=line))
            continue
        if line.startswith("refusal "):
            rest = line[len("refusal "):]
            head = rest.split(" ", 1)[0]
            code, _, clause = head.partition("/")
            pending_code = code or head
            pending_clause = clause
            rows.append(dict(level="item", category="unknown", status="REFUSED",
                             code=pending_code, clause=pending_clause,
                             subject=kv(rest, "subject"), detail=rest))
            continue
        if line.startswith("DEBT 放弃："):
            code = line.split("放弃：", 1)[1].split(" ", 1)[0]
            location = kv(line, "位置")
            rows.append(dict(level="item", category=category_of_location(location),
                             status="SKIPPED", code=code, clause="",
                             subject=kv(line, "声明"), detail=line))
            continue
        if line.startswith("GAP "):
            rows.append(dict(level="item", category="unknown", status="GAP",
                             code=line.split()[1], clause="",
                             subject=kv(line, "decl"), detail=line))
            continue
        if line.startswith("executed "):
            rows.append(dict(level="item", category="entrypoint", status="APPLIED",
                             code="", clause="", subject=line[len("executed "):], detail=line,
                             scope=scope_of(line)))
            continue
        if line.startswith("registered "):
            rows.append(dict(level="item", category="registry", status="REGISTERED",
                             code="", clause="", subject=line[len("registered "):], detail=line,
                             scope=scope_of(line)))
            continue
        if line.startswith("subscribed "):
            rows.append(dict(level="item", category="event", status="DISPATCHED",
                             code="", clause="", subject=line[len("subscribed "):], detail=line,
                             scope=scope_of(line)))
            continue
        if line.startswith("injection "):
            # `injection <STATUS> <mixinClass> <Annotation> <targetClass>#<member> at=<At> … code=… source=…`
            # 这是注入层的逐条台账。**行尾的 source 决定它算谁的**：source=BUILTIN 是我们自己的
            # 兼容垫片落的点，不属于被加载制品的声明；把它算进 carried 会让「一条 mixin 都没有的
            # mod」也显示 injection APPLIED=40（实测 cloth-config 就是这样）。
            parts = line.split()
            status = parts[1] if len(parts) > 1 else "?"
            subject = ""
            for token in parts:
                if "#" in token and "=" not in token:
                    subject = token
                    break
            rows.append(dict(level="item", category="injection",
                             status=status if status in ("APPLIED", "LOCATED", "REFUSED", "SKIPPED") else "UNKNOWN",
                             code=kv(line, "code"), clause="",
                             subject=subject, detail=line, scope=scope_of(line)))
            continue
        if line.startswith("ERROR ") and "[INTERNAL_DEFECT]" in line:
            rows.append(dict(level="artifact", category="artifact", status="CRASHED",
                             code="INTERNAL_DEFECT", clause="",
                             subject=kv(line, "制品"), detail=line))
            continue
        if line.startswith("clientHook "):
            rows.append(dict(level="item", category="hook", status="APPLIED",
                             code="", clause="", subject=line[len("clientHook "):], detail=line,
                             scope=scope_of(line)))
            continue
    # 判决行与它对应的 `refusal` 行谁在前不一定（实测 l6probe：RUN-REFUSED 在前、
    # refusal CAPABILITY_GAP/MOD_CLASS_UNRESOLVED 在后）。整件被拒但自己不带码时，
    # 从**紧随其后**的第一条具名拒绝取码——不然这条拒绝在按码聚合里就是「其它」。
    for index, row in enumerate(rows):
        if row["level"] != "artifact" or row["status"] != "REFUSED" or row["code"]:
            continue
        for later in rows[index + 1:]:
            if later["level"] == "item" and later["status"] == "REFUSED" and later["code"]:
                row["code"] = later["code"]
                row["clause"] = row["clause"] or later["clause"]
                break
    return rows


def unmapped_detail_counts(text):
    """拒绝正文里的「存在 N 条」原样抄下来，**不拆成逐注解的小计**。

    正文形如 `存在 16 条…明细（码 @ 位置）: 1) UNMAPPED_DECLARATIONS @ Final @ <类>#<成员>; …；
    另有 4 条未在此列出`。这里只给两个事实：①这一行声称多少条；②正文点名了几条、各自什么注解。

    起初我按「各注解点名条数的比例」去分摊总数，得出了 `Final 7 / Mutable 7 / Shadow 3`——
    而同一份正文写的是 `存在 16 条`、点名 `Final 5 / Mutable 5 / Shadow 2`，字节里是
    `5 / 5 / 6`。**分摊出来的那两个数是编的**，拿它去比就会报一条不存在的分歧（假缺口）。
    所以现在只抄原值，逐注解只数**点名**，不从小计推总数。

    返回 [(category, annotation, claimed_total, named, first)]
    """
    out = []
    for line in text.splitlines():
        if not line.startswith("refusal ") or "UNMAPPED_DECLARATIONS" not in line:
            continue
        head = re.search(r"存在 (\d+) 条", line)
        if not head:
            continue
        total = int(head.group(1))
        named = re.findall(r"\d+\) UNMAPPED_DECLARATIONS @ (\w+) @ (\S+)", line)
        per = {}
        for annotation, subject in named:
            per.setdefault(annotation, []).append(subject)
        for annotation, subjects in per.items():
            out.append((category_of_annotation(annotation), annotation, total, len(subjects),
                        subjects[0]))
        if not per:
            out.append(("unknown", "?", total, 0, ""))
    return out


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--run", required=True, help="run_product.py 的输出目录（含 raw/）")
    ap.add_argument("--out", default="")
    args = ap.parse_args(argv)
    raw_dir = os.path.join(args.run, "raw")
    if not os.path.isdir(raw_dir):
        sys.stderr.write("错误: 没有 raw/: " + raw_dir + "\n")
        return EXIT_INPUT
    out_dir = args.out or args.run
    out_path = os.path.join(out_dir, "product.tsv")
    claims_path = os.path.join(out_dir, "claims.tsv")

    all_rows = []
    claims = []
    for name in sorted(os.listdir(raw_dir)):
        if not name.endswith(".txt"):
            continue
        with open(os.path.join(raw_dir, name), encoding="utf-8", errors="replace") as f:
            text = f.read()
        rows = parse(text)
        artifact = ""
        for row in rows:
            if row["level"] == "artifact" and row["subject"]:
                artifact = row["subject"]
                break
        if not artifact:
            artifact = name[:-4]
        for row in rows:
            row["artifact"] = artifact
        all_rows.extend(rows)
        for category, annotation, total, named, first in unmapped_detail_counts(text):
            claims.append(dict(artifact=artifact, category=category, annotation=annotation,
                               claimed=total, named=named, first=first))

    with open(out_path, "w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, delimiter="\t", lineterminator="\n",
                                fieldnames=["artifact", "level", "category", "status",
                                            "code", "clause", "subject", "detail", "scope"])
        writer.writeheader()
        for row in all_rows:
            writer.writerow(row)
    with open(claims_path, "w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, delimiter="\t", lineterminator="\n",
                                fieldnames=["artifact", "category", "annotation", "claimed",
                                            "named", "first"])
        writer.writeheader()
        for row in claims:
            writer.writerow(row)

    print("product.tsv=%s rows=%d" % (out_path, len(all_rows)))
    print("claims.tsv=%s rows=%d" % (claims_path, len(claims)))
    return EXIT_OK


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
