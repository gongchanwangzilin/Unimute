#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""等式：`declared == carried + refused`，逐件逐类核，不成立的部分逐条点名。

三层，缺一层就等于没核：

  L1 制品级   一件制品只有两个结局：进运行期（PASS）或整件被拒（REFUSED，带码）。
              整件被拒时它声明的每一项都由**那一条**判决记了账——这是显式拒绝，不是静默少做。
              没判决行 = 没跑起来（NOT_STARTED），**不许**当成被拒绝。
  L2 类别级   六类各自核 `declared[c] == carried[c] + refused[c]`。
              整件被拒时 carried=0、refused=declared[c]：等式成立，且它是**一条判决**覆盖的，
              不是六个零凑出来的。
  L3 条目级   只有进了运行期的件才逐条比对：声明里有、台账里既没携带也没带码拒绝的条目，
              就是「少东西」的位置，逐条写出来。

产物：
    integrity.tsv  每件一行（含六类的 declared / carried / refused）
    integrity.md   主表 + 六类汇总 + 「少东西」逐条 + 未验证
"""

import argparse
import csv
import os
import re
import sys

EXIT_OK = 0
EXIT_INPUT = 2
CATEGORIES = ["member", "entrypoint", "registry", "event", "injection", "resource"]


def read_tsv(path):
    with open(path, encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f, delimiter="\t"))


def registered_codes(paths):
    """拒绝码登记表里有哪些码。

    一条拒绝带了我们不认识的码，按码聚合时它会落进「其它」——那等于在报表上消失。
    所以这里把「码没登记」记成未验证，而不是照抄成一条正常拒绝。
    """
    codes = set()
    for path in paths:
        if not path or not os.path.isfile(path):
            continue
        with open(path, encoding="utf-8", errors="replace") as f:
            for line in f:
                for match in re.finditer(r'"([A-Z][A-Z0-9_]{2,})"', line):
                    codes.add(match.group(1))
    return codes


def _norm_symbol(text):
    """把两边的「类 + 成员」写成同一个形状：`a/b/C.class#m()V@Inject[at0]` → `a.b.C#m()V`。

    两边只在形状上不同（斜杠 / 点、`.class` 后缀、注解与 at 序号），投影成一个键才比得起来。
    """
    head, _, rest = text.partition("#")
    head = head.strip().replace("\\", "/").replace("/", ".")
    if head.endswith(".class"):
        head = head[: -len(".class")]
    rest = rest.split("@")[0].strip()
    return (head + "#" + rest) if rest else head


def declared_landing_key(category, unit):
    """声明这一侧：这条声明落在哪个落点。None = 这一类的投影判据还没有原文，不猜。"""
    if category == "entrypoint":
        marker = "#/mods/modId="
        if marker in unit:
            return "modid:" + unit.split(marker, 1)[1].strip()
        if unit.endswith("#@Mod"):
            return "class:" + _norm_symbol(unit[: -len("#@Mod")])
        # `fabric.mod.json#/entrypoints/<key>[i]`：unit 里没有类名，硬猜就是伪造投影。
        return None
    if category == "injection":
        return "member:" + _norm_symbol(unit)
    return None


def landing_keys(category, row):
    """台账这一侧：这个落点能携带哪些声明身份。空集 = 这一类的落点原文还没有，按 1:1 计。"""
    subject = (row.get("subject") or "").strip()
    if not subject:
        return set()
    if category == "entrypoint":
        # 产品正文的落点形状：`<modid>@<SLOT> <class>#<method><desc>`
        head, _, symbol = subject.partition(" ")
        modid, sep, _slot = head.partition("@")
        keys = set()
        if sep and modid:
            keys.add("modid:" + modid)
        if symbol:
            keys.add("class:" + _norm_symbol(symbol))
            # `@Mod` 那一条声明指的是**类**，不是类里的某个方法：落点里带 `#<init>()V`，
            # 所以这里再放一个「只到类」的键，两边才对得上。
            keys.add("class:" + _norm_symbol(symbol.split("#")[0]))
        return keys
    if category == "injection":
        return {"member:" + _norm_symbol(subject)}
    return set()


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--run", required=True)
    ap.add_argument("--refusals", nargs="*", default=[])
    args = ap.parse_args(argv)
    inv_path = os.path.join(args.run, "inventory", "declared.tsv")
    product_path = os.path.join(args.run, "product.tsv")
    claims_path = os.path.join(args.run, "claims.tsv")
    run_path = os.path.join(args.run, "run.tsv")
    for path in (inv_path, product_path, run_path):
        if not os.path.isfile(path):
            sys.stderr.write("错误: 缺少 " + path + "（先跑 inventory.py 与 ledger.py）\n")
            return EXIT_INPUT
    codes = registered_codes(args.refusals)

    declared = {}
    declared_units = {}
    absent_codes = ("SKIPPED_OPTIONAL_TARGET",)
    for row in read_tsv(inv_path):
        absent = (row.get("absent") or "no") == "yes"
        declared.setdefault(row["artifact"], {}).setdefault(row["category"], []).append(row["unit"])
        declared_units.setdefault(row["artifact"], {}).setdefault(row["category"], []).append(
            (row["unit"], absent, row.get("absent_reason") or ""))

    product = read_tsv(product_path)
    claims = read_tsv(claims_path) if os.path.isfile(claims_path) else []
    runs = {row["artifact"]: row for row in read_tsv(run_path)}
    artifacts = sorted(set(list(declared.keys()) + list(runs.keys())))

    report = []
    for art in artifacts:
        counts = {c: len(declared.get(art, {}).get(c, [])) for c in CATEGORIES}
        declared_total = sum(counts.values())
        rows = [r for r in product if r["artifact"] == art]
        verdict, code, clause = "NOT_STARTED", "", ""
        crash = ""
        for row in rows:
            if row["status"] == "CRASHED" and not crash:
                crash = row["code"] or "INTERNAL_DEFECT"
        for row in rows:
            if row["level"] != "artifact":
                continue
            if row["status"] == "APPLIED":
                verdict = "PASS"
            elif row["status"] == "REFUSED":
                verdict = "REFUSED"
                code = row["code"] or code
        for row in rows:
            if row["level"] == "item" and row["status"] == "REFUSED" and not clause:
                clause = row["clause"]
        if art in runs:
            # run.tsv 的判决口径是「最后一条判决行 + 崩溃标记」，比只看台账行更硬：
            # 产品会在崩溃前先打一条 PASS（实测 Patchouli：PASS 之后 GameClassRemap 抛
            # INTERNAL_DEFECT、rc=3），只读台账行会把崩溃读成通过。
            run_verdict = runs[art]["verdict"]
            first = runs[art]["first_code"]
            if run_verdict in ("CRASHED", "NOT_STARTED", "PASS_THEN_RUN_REFUSED")                     or verdict == "NOT_STARTED":
                verdict = run_verdict
                code = "" if first in ("", "-") else first
                if verdict == "CRASHED" and crash:
                    code = crash

        carried = {c: 0 for c in CATEGORIES}
        landings = {c: [] for c in CATEGORIES}
        landing_rows = {c: 0 for c in CATEGORIES}
        carried_by_landing = {c: {} for c in CATEGORIES}
        refused = {c: 0 for c in CATEGORIES}
        absent = {c: 0 for c in CATEGORIES}
        absent_list = {c: [] for c in CATEGORIES}
        builtin = {c: 0 for c in CATEGORIES}
        product_only = {c: 0 for c in CATEGORIES}
        product_only_codes = []
        residue = {c: [] for c in CATEGORIES}
        unverified = []

        named = 0
        claimed = 0
        if verdict == "REFUSED":
            for c in CATEGORIES:
                refused[c] = counts[c] if code else 0
            # 「一条判决覆盖了整件」与「逐条点名」是两件事：正文只抄前几条，剩下的用
            # 「另有 N 条未在此列出」带过。报表里两个数都要给，读者才知道点名率。
            for claim in [c for c in claims if c["artifact"] == art]:
                named += int(claim["named"])
                claimed += int(claim["claimed"])
            if not code:
                unverified.append("整件被拒但没有码：这一件的拒绝在报表里无法按码聚合")
            elif codes and code not in codes:
                unverified.append("拒绝码 %s 不在登记表里：按码聚合时它会被算进「其它」" % code)
        elif verdict in ("PASS", "PASS_THEN_RUN_REFUSED"):
            if verdict == "PASS_THEN_RUN_REFUSED":
                unverified.append(
                    "制品进了运行期（load=PASS），但这一次**运行**被拒（run=REFUSED code=%s）："
                    "两条轴分开记——装载完整性与「这次能不能起来」不是同一个数" % (code or "?"))
            for row in rows:
                if row["level"] != "item":
                    continue
                category = row["category"] if row["category"] in CATEGORIES else "unknown"
                if category == "unknown":
                    # 六类之外的台账行（metadata 的未映射键、unknown 的缺口/拒绝）**没有对应的声明单元**：
                    # 把它算进 refused，等式会多出一块永远对不上的数——那正是上一版「declared 78522、
                    # carried 4、refused 78406」差 112 条的来路。所以单记一栏，不入三项等式。
                    product_only["unknown"] = product_only.get("unknown", 0) + 1
                    product_only_codes.append(row["code"] or "(无码)")
                    continue
                if row["status"] in ("APPLIED", "REGISTERED", "DISPATCHED"):
                    if row.get("scope") == "builtin":
                        # 内置垫片的落点不属于这个制品的声明：单记一栏，不进 carried。
                        builtin[category] = builtin.get(category, 0) + 1
                    else:
                        # 这里只收落点，不急着记 carried：carried 数的是**声明**，
                        # 一个落点可以携带 N 条声明（下面按声明逐条归位）。
                        landing_rows[category] += 1
                        landings[category].append(
                            ((row.get("subject") or "").strip() or (row.get("detail") or ""),
                             landing_keys(category, row)))
                elif row["status"] in ("REFUSED", "GAP", "SKIPPED"):
                    if row["status"] == "SKIPPED" and (row["code"] or "") in absent_codes:
                        # 产品自己说「可选目标缺席，按上游语义跳过」：这是缺席，不是拒绝。
                        # 把它记进 refused，等于把「模组没要」算成「我们不肯装」。
                        if row.get("scope") == "builtin":
                            builtin[category] = builtin.get(category, 0) + 1
                        else:
                            absent[category] = absent.get(category, 0) + 1
                            absent_list[category].append(row["subject"] or "")
                        continue
                    if row.get("scope") == "builtin":
                        builtin[category] = builtin.get(category, 0) + 1
                    else:
                        refused[category] = refused.get(category, 0) + 1
                    if codes and row["code"] and row["code"] not in codes:
                        unverified.append("台账行的码 %s 不在登记表里" % row["code"])
                else:
                    unverified.append("台账行状态不认识: " + row["detail"][:120])
            for c in CATEGORIES:
                # carried 按**声明**数，不按落点数：Forge 的 `mods.toml#/mods/modId=<id>` 与
                # `Foo.class#@Mod` 说的是同一个落点；同一个方法上的 N 个 `@At` 也落在同一处。
                # 所以逐条声明去找「第一个携带它的落点」，一条记一次，并挂到那个落点上——
                # `carried_by_landing` 的每一项都说得清「哪个落点带了几条声明」。
                taken = {}
                for index, (unit, _eligible, _reason) in enumerate(
                        declared_units.get(art, {}).get(c, [])):
                    key = declared_landing_key(c, unit)
                    if key is None:
                        continue
                    for landing, keys in landings[c]:
                        if key in keys:
                            taken[index] = landing
                            break
                if taken:
                    carried[c] = min(len(taken), counts[c])
                    for landing in taken.values():
                        carried_by_landing[c][landing] = carried_by_landing[c].get(landing, 0) + 1
                elif landing_rows[c]:
                    # 有落点行、却一条声明都没对上：这一类的投影判据还没有真实原文验过。
                    # 按 1:1 记（与旧口径一致），并响亮一行——不许静默记成 0。
                    carried[c] = min(landing_rows[c], counts[c])
                    unverified.append(
                        "%s：%d 个落点行一条声明都没对上（投影判据未验证），按 1:1 计"
                        % (c, landing_rows[c]))
                # 产品在一类里记的条数超过声明数：多出来的那部分没有声明单元（内置垫片落点、
                # 整批重复记账）。**截到声明数**，多出的单列，否则 refused 会把等式撑破。
                # 上限按 **carried + refused** 一起算：只截 refused 会把「已经携带的那一条」
                # 再算一遍拒绝，等式就多一条（实测 Patchouli FABRIC 的 injection 1+8 > 8）。
                if carried.get(c, 0) + refused.get(c, 0) > counts[c]:
                    product_only[c] += carried[c] + refused[c] - counts[c]
                    refused[c] = max(0, counts[c] - carried.get(c, 0))
                known = carried.get(c, 0) + refused.get(c, 0) + absent.get(c, 0)
                if known < counts[c]:
                    for unit, eligible, reason in declared_units.get(art, {}).get(c, [])[known:]:
                        if not eligible:
                            # 声明里没写「可以没有」——这一条归「未验证」，不许折成缺席。
                            residue[c].append(unit)
                            continue
                        # 声明自己说了可以没有：这一条记缺席，理由原样抄声明的字节。
                        absent[c] = absent.get(c, 0) + 1
                        absent_list[c].append(unit + " —— " + (reason or "声明允许缺席"))
        elif verdict == "CRASHED":
            for c in CATEGORIES:
                residue[c] = list(declared.get(art, {}).get(c, []))
            unverified.append("加载器自身崩溃（%s）：六类既没进运行期、也没带码拒绝。"
                              "这是加载器缺陷，不是模组的问题；崩溃前的 PASS 行不作数"
                              % (code or "INTERNAL_DEFECT"))
        else:
            for c in CATEGORIES:
                residue[c] = list(declared.get(art, {}).get(c, []))
            unverified.append("没有判决行：这一件没跑起来，六类一律未验证，"
                              "不计通过、也不计缺口")

        # 产品正文的「存在 N 条」是这一件（含嵌套件）未承载声明的总数，拿它对整件的清点总数比；
        # 逐注解只数点名，不从「存在 N 条」分摊——分摊出来的数是编的（实测踩过一次）。
        claimed_totals = sorted({int(c["claimed"]) for c in claims if c["artifact"] == art})
        for claimed_total in claimed_totals:
            if claimed_total > declared_total:
                unverified.append(
                    "产品正文说存在 %d 条未承载声明，我们独立清点整件只有 %d 条——"
                    "差额是我们的视野，不许记成模组多写了" % (claimed_total, declared_total))

        absent_total = sum(absent.values())
        residue_total = sum(len(v) for v in residue.values())
        product_only_total = sum(product_only.values())
        accounted = sum(carried.values()) + sum(refused.values()) + absent_total + residue_total
        identity = "成立" if accounted == declared_total else "不成立（差 %d）" % (
            declared_total - accounted)
        # 残差必须分档，否则会把「崩了」写成「静默少做」：
        #   silent  —— 进了运行期、有缺口，逐条没进携带也没带码拒绝：这是「少东西」本身
        #   crashed —— 加载器自己崩了，六类没判：响亮的失败，不是静默
        #   not_run —— 没有判决行：没跑起来，不许算成被拒绝
        if verdict in ("PASS", "PASS_THEN_RUN_REFUSED"):
            # 进了运行期的件，逐条账要对齐才有意义。当前产品的注入台账把**内置垫片**的
            # 落点重复记在每个 mod 上（45 件里 19 件都是 `injection APPLIED=40 LOCATED=0
            # REFUSED=4`，行尾 `source=BUILTIN`），模组自己的注入点一条没进台账；
            # 而我们的 declared 是按 mixin 注解位点数的。双方记账单元不同，减法出来的
            # 差额既不是「少东西」也不是「没少」，只能记「未对齐」。
            if residue_total:
                cvr = "/".join("%s=%d" % (c, builtin.get(c, 0)) for c in CATEGORIES if builtin.get(c, 0))
                if cvr:
                    bucket = "unaligned"
                    unverified.append(
                        "条目级未对齐（%d 条）：产品台账里混着**内置垫片**的落点（%s 条，"
                        "行尾 source=BUILTIN），它们不属于这个制品的声明；模组自己的注入点"
                        "没有逐条行。减法差额记未验证，既不记缺口，也不记「没少」"
                        % (residue_total, cvr))
                else:
                    bucket = "silent"
            else:
                bucket = "-"
        elif verdict == "CRASHED":
            bucket = "crashed" if residue_total else "-"
        elif verdict == "NOT_STARTED":
            bucket = "not_run" if residue_total else "-"
        else:
            bucket = "reconciled" if residue_total == 0 else "silent"
        report.append(dict(
            artifact=art, verdict=verdict, code=code, clause=clause,
            declared=declared_total, carried=sum(carried.values()),
            refused=sum(refused.values()),
            equation="成立" if residue_total == 0 else "不成立", residue=residue_total,
            bucket=bucket,
            counts=counts, carried_by=carried, refused_by=refused, absent_by=absent,
            landing_rows=sum(landing_rows.values()),
            carried_by_landing_all={landing: n for c in CATEGORIES
                                    for landing, n in carried_by_landing[c].items()},
            product_only=product_only_total, product_only_codes=product_only_codes,
            identity=identity,
            absent_list=absent_list, absent_total=absent_total, builtin_by=builtin,
            named=named, claimed=claimed,
            residue_by=residue, unverified=unverified,
            claims=[c for c in claims if c["artifact"] == art],
        ))

    out_tsv = os.path.join(args.run, "integrity.tsv")
    with open(out_tsv, "w", encoding="utf-8", newline="") as f:
        writer = csv.writer(f, delimiter="\t", lineterminator="\n")
        writer.writerow(["artifact", "verdict", "code", "declared", "carried", "refused",
                         "absent", "product_only", "identity", "equation", "residue",
                         "bucket", "clause", "landings", "carried_by_landing"]
                        + ["declared_" + c for c in CATEGORIES]
                        + ["carried_" + c for c in CATEGORIES]
                        + ["refused_" + c for c in CATEGORIES]
                        + ["absent_" + c for c in CATEGORIES])
        for r in report:
            writer.writerow([r["artifact"], r["verdict"], r["code"], r["declared"], r["carried"],
                             r["refused"], r["absent_total"], r["product_only"],
                             r["identity"], r["equation"], r["residue"], r["bucket"],
                             r["clause"], r["landing_rows"],
                             ";".join("%s=%d" % (landing, n) for landing, n in
                                      sorted(r["carried_by_landing_all"].items()))]
                            + [r["counts"][c] for c in CATEGORIES]
                            + [r["carried_by"][c] for c in CATEGORIES]
                            + [r["refused_by"][c] for c in CATEGORIES]
                            + [r["absent_by"][c] for c in CATEGORIES])

    lines = []
    lines.append("# 装载完整性：declared == carried + refused + absent")
    lines.append("")
    lines.append("## 每件一行")
    lines.append("")
    lines.append("| 制品 | verdict | 码 | declared | carried | refused | absent | 产品侧独有 | "
                 "四项等式 | 残差分档 | 产品点名 | 落点 | 落点携带 | 不成立的部分 |")
    lines.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |")
    for r in report:
        parts = ["%s %d" % (c, len(r["residue_by"][c])) for c in CATEGORIES if r["residue_by"][c]]
        lines.append("| %s | %s | %s | %d | %d | %d | %d | %d | %s | %s | %s | %d | %s | %s |" % (
            r["artifact"], r["verdict"], r["code"] or "-", r["declared"], r["carried"],
            r["refused"], r["absent_total"], r["product_only"], r["identity"],
            r["bucket"],
            ("%d/%d" % (r["named"], r["claimed"])) if r["claimed"] else "-",
            r["landing_rows"],
            ("；".join("%s ×%d" % (landing, n) for landing, n in
                      sorted(r["carried_by_landing_all"].items()))) or "-",
            "；".join(parts) if parts else "-"))
    lines.append("")
    lines.append("## 六类汇总")
    lines.append("")
    lines.append("| 类别 | declared | carried | refused | absent | 静默缺口 | 崩溃未判 |")
    lines.append("| --- | --- | --- | --- | --- | --- | --- |")
    digests = []
    for c in CATEGORIES:
        d = sum(r["counts"][c] for r in report)
        ca = sum(r["carried_by"][c] for r in report)
        rf = sum(r["refused_by"][c] for r in report)
        rs = sum(len(r["residue_by"][c]) for r in report if r["bucket"] == "silent")
        rc = sum(len(r["residue_by"][c]) for r in report if r["bucket"] == "crashed")
        ab = sum(r["absent_by"][c] for r in report)
        lines.append("| %s | %d | %d | %d | %d | %d | %d |" % (c, d, ca, rf, ab, rs, rc))
        digests.append("%s=%d" % (c, rs))
    lines.append("| 合计 | %d | %d | %d | %d | %d | %d |" % (
        sum(r["declared"] for r in report), sum(r["carried"] for r in report),
        sum(r["refused"] for r in report), sum(r["absent_total"] for r in report),
        sum(r["residue"] for r in report if r["bucket"] == "silent"),
        sum(r["residue"] for r in report if r["bucket"] == "crashed")))
    lines.append("")
    absent_all = sum(r["absent_total"] for r in report)
    silent = sum(r["residue"] for r in report if r["bucket"] == "silent")
    unaligned = sum(r["residue"] for r in report if r["bucket"] == "unaligned")
    crashed = sum(r["residue"] for r in report if r["bucket"] == "crashed")
    not_run = sum(r["residue"] for r in report if r["bucket"] == "not_run")
    residue_all = sum(r["residue"] for r in report)
    po_codes = {}
    for r in report:
        for code in r["product_only_codes"]:
            po_codes[code] = po_codes.get(code, 0) + 1
    po_all = sum(r["product_only"] for r in report)
    lines.append("三项等式：`declared == carried + refused + absent + 未验证`"
                 "（%d == %d + %d + %d + %d）。"
                 % (sum(r["declared"] for r in report), sum(r["carried"] for r in report),
                    sum(r["refused"] for r in report), absent_all, residue_all))
    lines.append("")
    lines.append("另有 **%d 条产品侧台账行没有对应声明单元**（六类之外的 metadata/unknown，或某一类里产品"
                 "记的条数超过声明数：内置垫片落点、整批重复记账）——它们**不入三项等式**，单列在此。"
                 "按码：%s。"
                 % (po_all, " / ".join("%s×%d" % (code, n) for code, n in sorted(po_codes.items()))))
    lines.append("")
    lines.append("**缺席（模组自己说可以没有：`require=0` 的注入点 / `\"required\": false` 的配置里的成员）"
                 "= %d 条**——不进 carried、不进 gaps、不进我方债与拒绝计数：它不是我们没做到，是模组没要。"
                 % absent_all)
    lines.append("")
    lines.append("**崩溃未判（加载器自己崩了、六类没判，响亮的失败不是静默）= %d 条**" % crashed)
    lines.append("")
    lines.append("**条目级未对齐（进了运行期，但双方记账单元不同，减法不作数）= %d 条**"
                 % unaligned)
    lines.append("")
    lines.append("**没跑起来（没有判决行，不许算成被拒绝）= %d 条**" % not_run)
    lines.append("")
    gaps = [(r, c, unit) for r in report for c in CATEGORIES for unit in r["residue_by"][c]
            if r["bucket"] == "silent"]
    lines.append("## 逐条点名：静默少做（%d 条）" % len(gaps))
    lines.append("")
    if not gaps:
        lines.append("没有：进了运行期的件里，声明的每一项都落在「携带」或「带码拒绝」之一。")
    for r, c, unit in gaps:
        lines.append("- %s / %s / `%s`" % (r["artifact"], c, unit))
    lines.append("")
    lines.append("## 缺席（模组自己说可以没有，%d 条）" % absent_all)
    lines.append("")
    if not absent_all:
        lines.append("没有：这批制品里没有一条「声明允许缺席、而产品既没携带也没拒绝」的项。")
    for r in report:
        for c in CATEGORIES:
            for item in r["absent_list"][c]:
                lines.append("- %s / %s / `%s`" % (r["artifact"], c, item))
    crashes = [r for r in report if r["bucket"] == "crashed"]
    lines.append("")
    lines.append("## 崩溃未判（%d 件）" % len(crashes))
    lines.append("")
    for r in crashes:
        lines.append("- %s：%s code=%s，声明 %d 条一条没判" % (
            r["artifact"], r["verdict"], r["code"] or "INTERNAL_DEFECT", r["declared"]))
    lines.append("")
    lines.append("## 未验证（%d 条）" % sum(len(r["unverified"]) for r in report))
    lines.append("")
    lines.extend("- %s：%s" % (r["artifact"], item) for r in report for item in r["unverified"])
    lines.append("")
    lines.append("## 产品自述的未承载明细（逐件）")
    lines.append("")
    lines.append("| 制品 | 类别 | 注解 | 产品说存在 | 正文点名 | 首个 |")
    lines.append("| --- | --- | --- | --- | --- | --- |")
    for r in report:
        for claim in r["claims"]:
            lines.append("| %s | %s | %s | %s | %s | `%s` |" % (
                r["artifact"], claim["category"], claim["annotation"], claim["claimed"],
                claim["named"], claim["first"]))
    out_md = os.path.join(args.run, "integrity.md")
    with open(out_md, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")

    totals = {}
    for r in report:
        totals[r["verdict"]] = totals.get(r["verdict"], 0) + 1
    print("verdicts " + " ".join("%s=%d" % kv for kv in sorted(totals.items())))
    print("declared=%d carried=%d refused=%d residue=%d unverified=%d" % (
        sum(r["declared"] for r in report), sum(r["carried"] for r in report),
        sum(r["refused"] for r in report), sum(r["residue"] for r in report),
        sum(len(r["unverified"]) for r in report)))
    print("integrity.tsv=" + out_tsv)
    print("integrity.md=" + out_md)
    return EXIT_OK


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
