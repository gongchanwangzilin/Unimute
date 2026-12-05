#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""判据两向各一条用例——证明这个核对器在「该成立」和「该响」两个方向上都会动。

只有一向的判据通常是从没触发过的那个方向：只会判「全绿」的核对器，在真的少东西时
照样打全绿。所以这里两向都跑，且**唯一变量就是那一行台账**。

    正：声明 2 条注入，台账一条 APPLIED、一条 REFUSED → 缺口 0，等式成立
    反：同样的声明 2 条，台账只说 1 条 APPLIED、0 条拒绝 → 缺口 1，等式不成立，且点名是哪一条

退出码：0=两向都对；1=判据坏了（正例报缺口，或反例不报缺口）。
"""

import csv
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))

DECLARED = [
    ("fixture.jar", "injection", "a/B.class#m()V@Inject[at0]", "no", ""),
    ("fixture.jar", "injection", "a/B.class#n()V@Redirect[at0]", "no", ""),
]
# 缺席的一档：声明里写着 `require=0`——模组自己说这里可以没有。
DECLARED_ABSENT = [
    ("fixture.jar", "injection", "a/B.class#m()V@Inject[at0]", "yes",
     "@Inject require=0（注解原文）：目标类在、注入点一处都没匹配也合格（fail soft）"),
]
HEADER = ["artifact", "category", "unit", "evidence", "absent", "absent_reason"]


def write_fixture(root, product_rows, run_rows, declared=None):
    os.makedirs(os.path.join(root, "inventory"), exist_ok=True)
    declared = DECLARED if declared is None else declared
    with open(os.path.join(root, "inventory", "declared.tsv"), "w",
              encoding="utf-8", newline="") as f:
        w = csv.writer(f, delimiter="\t", lineterminator="\n")
        w.writerow(HEADER)
        for artifact, category, unit, absent, reason in declared:
            w.writerow([artifact, category, unit, "fixture 证据", absent, reason])
    with open(os.path.join(root, "product.tsv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, delimiter="\t", lineterminator="\n",
                           fieldnames=["artifact", "level", "category", "status", "code",
                                       "clause", "subject", "detail"])
        w.writeheader()
        for row in product_rows:
            w.writerow(row)
    with open(os.path.join(root, "claims.tsv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, delimiter="\t", lineterminator="\n",
                           fieldnames=["artifact", "category", "annotation", "claimed",
                                       "named", "first"])
        w.writeheader()
    with open(os.path.join(root, "run.tsv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, delimiter="\t", lineterminator="\n",
                           fieldnames=["group", "artifact", "rc", "verdict", "first_code",
                                       "verdict_lines", "raw"])
        w.writeheader()
        for row in run_rows:
            w.writerow(row)


def read_integrity(root):
    with open(os.path.join(root, "integrity.tsv"), encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f, delimiter="\t"))


def run_join(root):
    proc = subprocess.run([sys.executable, os.path.join(HERE, "join.py"), "--run", root],
                          capture_output=True, text=True)
    if proc.returncode != 0:
        sys.stderr.write(proc.stdout + proc.stderr)
        raise SystemExit("join.py 退出码 %d" % proc.returncode)


def case_positive(tmp):
    """该携带的都携带了：一条 APPLIED、一条 REFUSED，等式必须成立、缺口必须为 0。"""
    root = os.path.join(tmp, "positive")
    write_fixture(root, [
        dict(artifact="fixture.jar", level="artifact", category="artifact", status="APPLIED",
             code="", clause="", subject="fixture.jar", detail="PASS fixture.jar mods=fixture"),
        dict(artifact="fixture.jar", level="item", category="injection", status="APPLIED",
             code="", clause="", subject="a/B.class#m()V", detail="injection APPLIED m()V"),
        dict(artifact="fixture.jar", level="item", category="injection", status="REFUSED",
             code="MIXIN_TARGET_MEMBER_UNRESOLVED", clause="CLS-006", subject="a/B.class#n()V",
             detail="refusal CLS-006/MIXIN_TARGET_MEMBER_UNRESOLVED"),
    ], [dict(group="fixture", artifact="fixture.jar", rc="1", verdict="PASS", first_code="-",
             verdict_lines="1", raw="fixture")])
    run_join(root)
    rows = read_integrity(root)
    row = rows[0]
    ok = row["equation"] == "成立" and row["residue"] == "0"
    print("[正] declared=%s carried=%s refused=%s equation=%s residue=%s -> %s" % (
        row["declared"], row["carried"], row["refused"], row["equation"], row["residue"],
        "OK" if ok else "FAIL"))
    return ok


def case_negative(tmp):
    """该响的一向：声明 2 条，台账只携带 1 条、0 条拒绝 → 必须点名剩下那 1 条。"""
    root = os.path.join(tmp, "negative")
    write_fixture(root, [
        dict(artifact="fixture.jar", level="artifact", category="artifact", status="APPLIED",
             code="", clause="", subject="fixture.jar", detail="PASS fixture.jar mods=fixture"),
        dict(artifact="fixture.jar", level="item", category="injection", status="APPLIED",
             code="", clause="", subject="a/B.class#m()V", detail="injection APPLIED m()V"),
    ], [dict(group="fixture", artifact="fixture.jar", rc="0", verdict="PASS", first_code="-",
             verdict_lines="1", raw="fixture")])
    run_join(root)
    row = read_integrity(root)[0]
    ok = row["equation"] == "不成立" and row["residue"] == "1"
    print("[反] declared=%s carried=%s refused=%s equation=%s residue=%s -> %s" % (
        row["declared"], row["carried"], row["refused"], row["equation"], row["residue"],
        "OK" if ok else "FAIL"))
    if ok:
        with open(os.path.join(root, "integrity.md"), encoding="utf-8") as f:
            text = f.read()
        named = "a/B.class#n()V@Redirect[at0]" in text
        print("     缺口逐条点名 -> %s" % ("OK" if named else "FAIL"))
        return named
    return False


def case_refused_is_accounted(tmp):
    """整件被拒：拒绝必须落在 refused 栏里，不许既不算携带也不算拒绝。"""
    root = os.path.join(tmp, "refused")
    write_fixture(root, [
        dict(artifact="fixture.jar", level="artifact", category="artifact", status="REFUSED",
             code="DEPENDENCY_MISSING", clause="CLS-006", subject="fixture.jar",
             detail="REFUSED fixture.jar code=DEPENDENCY_MISSING detail=…"),
    ], [dict(group="fixture", artifact="fixture.jar", rc="1", verdict="REFUSED",
             first_code="DEPENDENCY_MISSING", verdict_lines="1", raw="fixture")])
    run_join(root)
    row = read_integrity(root)[0]
    ok = (row["equation"] == "成立" and row["residue"] == "0"
          and row["refused"] == "2" and row["carried"] == "0")
    print("[拒] declared=%s carried=%s refused=%s equation=%s -> %s" % (
        row["declared"], row["carried"], row["refused"], row["equation"],
        "OK" if ok else "FAIL"))
    return ok


def case_no_verdict_is_not_refused(tmp):
    """没有判决行：六个 0 不许读成「等式成立」。"""
    root = os.path.join(tmp, "nov")
    write_fixture(root, [], [dict(group="fixture", artifact="fixture.jar", rc="1",
                                  verdict="NOT_STARTED", first_code="-",
                                  verdict_lines="0", raw="fixture")])
    run_join(root)
    row = read_integrity(root)[0]
    ok = row["verdict"] == "NOT_STARTED" and row["equation"] == "不成立" and row["residue"] == "2"
    print("[无判决行] verdict=%s equation=%s residue=%s -> %s" % (
        row["verdict"], row["equation"], row["residue"], "OK" if ok else "FAIL"))
    return ok


def case_absent_is_in_the_equation(tmp):
    """声明写着 `require=0`、产品一条都没提：这一条是缺席，不是缺口，三项等式必须成立。"""
    root = os.path.join(tmp, "absent")
    write_fixture(root, [
        dict(artifact="fixture.jar", level="artifact", category="artifact", status="APPLIED",
             code="", clause="", subject="fixture.jar", detail="PASS fixture.jar mods=fixture"),
    ], [dict(group="fixture", artifact="fixture.jar", rc="0", verdict="PASS", first_code="-",
             verdict_lines="1", raw="fixture")], DECLARED_ABSENT)
    run_join(root)
    row = read_integrity(root)[0]
    ok = (row["equation"] == "成立" and row["residue"] == "0" and row["absent"] == "1")
    print("[缺席] declared=%s carried=%s refused=%s absent=%s equation=%s residue=%s -> %s" % (
        row["declared"], row["carried"], row["refused"], row["absent"], row["equation"],
        row["residue"], "OK" if ok else "FAIL"))
    return ok


def case_absent_needs_the_declaration(tmp):
    """同样的产品输出，声明里**没写**可以缺席：这一条必须留成未验证，不许折进 absent。"""
    root = os.path.join(tmp, "absentno")
    write_fixture(root, [
        dict(artifact="fixture.jar", level="artifact", category="artifact", status="APPLIED",
             code="", clause="", subject="fixture.jar", detail="PASS fixture.jar mods=fixture"),
    ], [dict(group="fixture", artifact="fixture.jar", rc="0", verdict="PASS", first_code="-",
             verdict_lines="1", raw="fixture")], DECLARED[:1])
    run_join(root)
    row = read_integrity(root)[0]
    ok = (row["equation"] == "不成立" and row["residue"] == "1" and row["absent"] == "0")
    print("[缺席需声明] declared=%s absent=%s equation=%s residue=%s -> %s" % (
        row["declared"], row["absent"], row["equation"], row["residue"], "OK" if ok else "FAIL"))
    return ok


def case_landing_carries_many_declarations(tmp):
    """一个落点携带 M 条声明：carried 必须记 M，不是 1。

    同一方法上三条 `@Inject` 的 `@At` 落在同一处——产品台账只报一个落点，
    但模组写下了三条声明。把三条压成一条，等于替模组删掉它没删的声明。
    """
    root = os.path.join(tmp, "landing-many")
    declarations = [
        ("fixture.jar", "injection", "a/B.class#m()V@Inject[at%d]" % i, "no", "")
        for i in range(3)
    ]
    write_fixture(root, [
        dict(artifact="fixture.jar", level="artifact", category="artifact", status="APPLIED",
             code="", clause="", subject="fixture.jar", detail="PASS fixture.jar mods=fixture"),
        dict(artifact="fixture.jar", level="item", category="injection", status="APPLIED",
             code="", clause="", subject="a/B.class#m()V", detail="injection APPLIED m()V"),
    ], [dict(group="fixture", artifact="fixture.jar", rc="0", verdict="PASS", first_code="-",
             verdict_lines="1", raw="fixture")], declarations)
    run_join(root)
    row = read_integrity(root)[0]
    ok = (row["equation"] == "成立" and row["carried"] == "3" and row["landings"] == "1"
          and row["carried_by_landing"] == "a/B.class#m()V=3")
    print("[落点携带M条] declared=%s carried=%s landings=%s carried_by_landing=%s equation=%s -> %s" % (
        row["declared"], row["carried"], row["landings"], row["carried_by_landing"],
        row["equation"], "OK" if ok else "FAIL"))
    return ok


def case_landing_carries_one_declaration(tmp):
    """同样的落点，只是声明只有一条：carried 必须是 1。唯一变量是声明条数。"""
    root = os.path.join(tmp, "landing-one")
    write_fixture(root, [
        dict(artifact="fixture.jar", level="artifact", category="artifact", status="APPLIED",
             code="", clause="", subject="fixture.jar", detail="PASS fixture.jar mods=fixture"),
        dict(artifact="fixture.jar", level="item", category="injection", status="APPLIED",
             code="", clause="", subject="a/B.class#m()V", detail="injection APPLIED m()V"),
    ], [dict(group="fixture", artifact="fixture.jar", rc="0", verdict="PASS", first_code="-",
             verdict_lines="1", raw="fixture")],
        [("fixture.jar", "injection", "a/B.class#m()V@Inject[at0]", "no", "")])
    run_join(root)
    row = read_integrity(root)[0]
    ok = (row["equation"] == "成立" and row["carried"] == "1" and row["landings"] == "1"
          and row["carried_by_landing"] == "a/B.class#m()V=1")
    print("[落点携带1条] declared=%s carried=%s landings=%s carried_by_landing=%s equation=%s -> %s" % (
        row["declared"], row["carried"], row["landings"], row["carried_by_landing"],
        row["equation"], "OK" if ok else "FAIL"))
    return ok


def main():
    tmp = tempfile.mkdtemp(prefix="unim106-selfcheck-")
    try:
        results = [case_positive(tmp), case_negative(tmp),
                   case_refused_is_accounted(tmp), case_no_verdict_is_not_refused(tmp),
                   case_absent_is_in_the_equation(tmp),
                   case_absent_needs_the_declaration(tmp),
                   case_landing_carries_many_declarations(tmp),
                   case_landing_carries_one_declaration(tmp)]
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    if all(results):
        print("selfcheck OK：该成立的成立、该响的响了、该记缺席的记了、没声明的不许折进缺席、"
              "一个落点携带 M 条声明记 M 条（8 条用例）")
        return 0
    print("selfcheck FAIL：判据本身有问题，本次报表不许采信")
    return 1


if __name__ == "__main__":
    sys.exit(main())
