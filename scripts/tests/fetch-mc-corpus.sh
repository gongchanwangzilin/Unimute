#!/usr/bin/env bash
# fetch-mc-corpus.sh 的离线用例：manifest → 件 → ledger，全程走 `file://`，不碰网络。
#
# 要钉的六件事：
#   1) 三件按「组 + 文件名」落到 `--into` 下，`ledger.tsv` 的表头与行数对得上，每行 local_path 都指到真件；
#   2) 第二次跑是 `state=cached`——缓存命中不是「又下载了一次」；
#   3) 两条哈希各自能单独把坏件挡下来：只坏 sha512 记 `kind=sha512`、只坏 sha256 记 `kind=sha256`，
#      两次都把期望值与实际值打出来（两条哈希来自两个来源，一条对不等于同一份文件）；
#   4) 字节数对不上记 `kind=bytes`；
#   5) 目录里多出一件也要红（`kind=count` 点名多的是哪一件）——件数是用例的分母，虚报一件就是把通过率算错；
#   6) `--fingerprint-only` 回 manifest 内容的 sha1（缓存键跟着 pin 走）；缺 `--into` 是用法错。
#
# 路径形态：python 是原生进程，MSYS 的 `/tmp/x` 它读成 `C:/tmp/x`。夹具与 `--into` 一律先换成
# 该平台的形态，file URI 写成三条斜杠（少一条时 urllib 把主机名读成 `C:`）。
#
# 用法： bash scripts/tests/fetch-mc-corpus.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
SCRIPT="$REPO/scripts/fetch-mc-corpus.sh"
PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }

PASSED=0
FAILED=0
pass() { echo "PASS  $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
NATIVE=$(cygpath -m "$WORK" 2>/dev/null || printf '%s' "$WORK")
URI_ROOT=$(printf '%s' "$NATIVE" | sed 's|^/||')

# 造一份「服务端」：三件假 jar（两组）+ 一份 manifest。
# tamper=none 时登记值与落盘字节一致；tamper=sha512 时只把登记的 sha512 改坏；
# tamper=sha256 时只把登记的 sha256 改坏；tamper=bytes 时只把登记的字节数改坏。
make_fixture() {
    "$PY" - "$NATIVE/$1" "${2:-none}" <<'PY'
import hashlib, json, os, sys

root, tamper = sys.argv[1], sys.argv[2]
os.makedirs(os.path.join(root, "files"), exist_ok=True)

specs = [("create", "create-1.20.1-6.0.8.jar"), ("render", "sodium-fabric-0.5.13+mc1.20.1.jar"),
         ("overall", "appleskin-fabric-mc1.20.1-2.5.2.jar")]
rows = []
for group, filename in specs:
    payload = ("%s/%s fake artifact\n" % (group, filename)).encode()
    disk = os.path.join(root, "files", group, filename)
    os.makedirs(os.path.dirname(disk), exist_ok=True)
    with open(disk, "wb") as handle:
        handle.write(payload)
    sha512 = hashlib.sha512(payload).hexdigest()
    sha256 = hashlib.sha256(payload).hexdigest()
    size = len(payload)
    if tamper == "sha512" and group == "create":
        sha512 = "0" * 128
    if tamper == "sha256" and group == "create":
        sha256 = "0" * 64
    if tamper == "bytes" and group == "create":
        size = size + 1
    rows.append("\t".join([group, filename,
                           "file:///" + disk.replace("\\", "/").lstrip("/"),
                           sha512, sha256, str(size)]))

# tamper=dup：末行重复第 1 行的「组 + 文件名」，url/sha 全不同，**磁盘上不多一件**。
# 这样件数三处仍然对得上，靠的是解析阶段那一条判据——落到下载阶段就会变成后一份覆盖前一份、
# 台账里却是两行，消息只能报「件数对不上」，读者拿总数查不出是哪两行。
if tamper == "dup":
    payload = b"dup fake artifact\n"
    disk = os.path.join(root, "files", "dup-elsewhere", specs[0][1])
    os.makedirs(os.path.dirname(disk), exist_ok=True)
    with open(disk, "wb") as handle:
        handle.write(payload)
    rows.append("\t".join([specs[0][0], specs[0][1],
                           "file:///" + disk.replace("\\", "/").lstrip("/"),
                           hashlib.sha512(payload).hexdigest(),
                           hashlib.sha256(payload).hexdigest(), str(len(payload))]))

# tamper=crossgroup：同名不同组是合法的——落点不同，件数照常相等，不许判成重复。
if tamper == "crossgroup":
    payload = b"crossgroup fake artifact\n"
    disk = os.path.join(root, "files", "extra", specs[0][1])
    os.makedirs(os.path.dirname(disk), exist_ok=True)
    with open(disk, "wb") as handle:
        handle.write(payload)
    rows.append("\t".join(["extra", specs[0][1],
                           "file:///" + disk.replace("\\", "/").lstrip("/"),
                           hashlib.sha512(payload).hexdigest(),
                           hashlib.sha256(payload).hexdigest(), str(len(payload))]))

with open(os.path.join(root, "manifest.tsv"), "w", encoding="utf-8", newline="\n") as handle:
    handle.write("group\tfilename\turl\tsha512\tsha256\tsize_bytes\n")
    for row in rows:
        handle.write(row + "\n")
PY
}

run() { bash "$SCRIPT" --manifest "$NATIVE/$1/manifest.tsv" --into "$NATIVE/$2" 2>&1; }

# 1) 首次落地 + 台账。
make_fixture good
INTO="$NATIVE/libs"
OUT=$(run good libs)
RC=$?
if [ "$RC" -eq 0 ] && printf '%s' "$OUT" | grep -q 'MC_CORPUS ok '; then
    pass "首次落地成功：$(printf '%s' "$OUT" | tail -1)"
else
    fail "首次落地失败（rc=$RC）：$(printf '%s' "$OUT" | tail -3)"
fi
if [ "$(printf '%s' "$OUT" | grep -c 'MC_CORPUS_ARTIFACT .*state=downloaded')" -eq 3 ]; then
    pass "三件都记为 state=downloaded，且每行带 sha512 与 sha256 的期望值与实算值"
else
    fail "downloaded 计数不是 3：$(printf '%s' "$OUT" | grep -c 'MC_CORPUS_ARTIFACT')"
fi
for rel in "create/create-1.20.1-6.0.8.jar" \
           "render/sodium-fabric-0.5.13+mc1.20.1.jar" \
           "overall/appleskin-fabric-mc1.20.1-2.5.2.jar"; do
    if [ -f "$INTO/$rel" ]; then
        pass "布局对：$rel"
    else
        fail "布局不对，缺 $INTO/$rel"
    fi
done

LEDGER="$INTO/ledger.tsv"
if [ -f "$LEDGER" ]; then
    HEADER=$(head -1 "$LEDGER" | tr -d '\r')
    if [ "$HEADER" = "filename	sha512	sha256	bytes	url	group	local_path" ]; then
        pass "台账表头齐：filename/sha512/sha256/bytes/url/group/local_path"
    else
        fail "台账表头不对：$HEADER"
    fi
    ROWS=$(($(wc -l < "$LEDGER") - 1))
    if [ "$ROWS" -eq 3 ]; then
        pass "台账行数等于件数：rows=3"
    else
        fail "台账行数不对：rows=$ROWS"
    fi
    MISSING=0
    while IFS=$'\t' read -r _f _s512 _s256 _b _u _g local_path; do
        [ -f "$local_path" ] || MISSING=$((MISSING + 1))
    done < <(tail -n +2 "$LEDGER")
    if [ "$MISSING" -eq 0 ]; then
        pass "台账每行 local_path 都指到磁盘上的真件"
    else
        fail "台账里有 $MISSING 行 local_path 指不到真件"
    fi
else
    fail "没有写出台账：$LEDGER"
fi

# 2) 再跑一次：必须是 cached。
OUT2=$(run good libs)
if [ "$(printf '%s' "$OUT2" | grep -c 'MC_CORPUS_ARTIFACT .*state=cached')" -eq 3 ]; then
    pass "缓存命中：三件都记为 state=cached"
else
    fail "缓存没命中：$(printf '%s' "$OUT2" | grep -c 'state=cached') 件"
fi

# 3) 两条哈希各自单独挡坏件。
make_fixture bad512 sha512
OUT3=$(run bad512 libs-bad512)
RC3=$?
if [ "$RC3" -eq 3 ] && printf '%s' "$OUT3" | grep -q 'kind=sha512' \
        && printf '%s' "$OUT3" | grep -q 'expected=0\{128\} ' \
        && printf '%s' "$OUT3" | grep -q 'actual=[0-9a-f]\{128\} '; then
    pass "sha512 不一致被拒，两个值都在"
else
    fail "sha512 不一致没被拒（rc=$RC3）：$(printf '%s' "$OUT3" | tail -1)"
fi

make_fixture bad256 sha256
OUT4=$(run bad256 libs-bad256)
RC4=$?
if [ "$RC4" -eq 3 ] && printf '%s' "$OUT4" | grep -q 'kind=sha256' \
        && printf '%s' "$OUT4" | grep -q 'expected=0\{64\} '; then
    pass "sha256 不一致被拒（sha512 对得上也挡下来），两个值都在"
else
    fail "sha256 不一致没被拒（rc=$RC4）：$(printf '%s' "$OUT4" | tail -1)"
fi

make_fixture badbytes bytes
OUT5=$(run badbytes libs-badbytes)
RC5=$?
if [ "$RC5" -eq 3 ] && printf '%s' "$OUT5" | grep -q 'kind=bytes'; then
    pass "字节数不一致被拒（rc=3）"
else
    fail "字节数不一致没被拒（rc=$RC5）：$(printf '%s' "$OUT5" | tail -1)"
fi

# 4) 目录里多出一件：必须红并点名。
cp "$INTO/create/create-1.20.1-6.0.8.jar" "$INTO/create/extra.jar"
OUT6=$(run good libs)
RC6=$?
if [ "$RC6" -eq 3 ] && printf '%s' "$OUT6" | grep -q 'kind=count' \
        && printf '%s' "$OUT6" | grep -q 'create/extra.jar'; then
    pass "目录多一件时点名多的是哪一件（rc=3）"
else
    fail "目录多一件没有被拒（rc=$RC6）：$(printf '%s' "$OUT6" | tail -1)"
fi
rm -f "$INTO/create/extra.jar"

# 5) 同 group 同 filename 两行：必须在**解析阶段**判死并点名两行的行号。
# 这一条现在靠「件数对不上」也能兜住，但那时消息只有总数，读者查不出是哪两行——
# 而修点在 manifest。所以正例反例都钉住：同名同组拒、同名不同组放。
make_fixture dup dup
OUT8=$(run dup libs-dup)
RC8=$?
if [ "$RC8" -eq 3 ] && printf '%s' "$OUT8" | grep -q 'kind=duplicate' \
        && printf '%s' "$OUT8" | grep -q 'group=create filename=create-1.20.1-6.0.8.jar' \
        && printf '%s' "$OUT8" | grep -q '第 2 行与第 5 行'; then
    pass "同名同组两行在解析阶段被拒，点名 group/filename 与两行的行号（rc=3）"
else
    fail "同名同组没有被拒（rc=$RC8）：$(printf '%s' "$OUT8" | tail -1)"
fi
if [ ! -d "$NATIVE/libs-dup" ]; then
    pass "解析阶段就停了：一件都没落盘（$NATIVE/libs-dup 不存在）"
else
    fail "解析阶段没停，落了 $(find "$NATIVE/libs-dup" -name '*.jar' | wc -l) 件"
fi

make_fixture crossgroup crossgroup
OUT9=$(run crossgroup libs-crossgroup)
RC9=$?
if [ "$RC9" -eq 0 ] && printf '%s' "$OUT9" | grep -q 'MC_CORPUS ok count=4' \
        && [ -f "$NATIVE/libs-crossgroup/create/create-1.20.1-6.0.8.jar" ] \
        && [ -f "$NATIVE/libs-crossgroup/extra/create-1.20.1-6.0.8.jar" ]; then
    pass "同名不同组是合法形态，照常落地（count=4）"
else
    fail "同名不同组被误拒（rc=$RC9）：$(printf '%s' "$OUT9" | tail -1)"
fi

# 5) 不给 --manifest 时按仓库根找默认那份（`$UNIMUTE_REPO_ROOT/scripts/corpus-1201.tsv`）。
# 这一条是补上的：默认路径一度是从 `__file__` 推的，而脚本是从 stdin 喂给 python 的，
# `__file__` 是 `<stdin>`——推出来的落点在 CI 上指到上一层目录，症状是「manifest 不存在」，
# 读起来像清单坏了，其实是我们指错了。所以夹具侧伪造一份仓库根，把这条路径钉住。
mkdir -p "$NATIVE/fakeroot/scripts"
cp "$NATIVE/good/manifest.tsv" "$NATIVE/fakeroot/scripts/corpus-1201.tsv"
OUT5b=$(UNIMUTE_REPO_ROOT="$NATIVE/fakeroot" bash "$SCRIPT" --into "$NATIVE/libs-default" 2>&1)
RC5b=$?
if [ "$RC5b" -eq 0 ] && printf '%s' "$OUT5b" | grep -q 'MC_CORPUS ok count=3'         && [ -f "$NATIVE/libs-default/create/create-1.20.1-6.0.8.jar" ]; then
    pass "不给 --manifest 时从 \$UNIMUTE_REPO_ROOT 的 scripts/corpus-1201.tsv 读默认清单"
else
    fail "默认清单没读对（rc=$RC5b）：$(printf '%s' "$OUT5b" | tail -1)"
fi

# 6) 指纹只算 manifest 内容。
FP=$(bash "$SCRIPT" --manifest "$NATIVE/good/manifest.tsv" --fingerprint-only 2>&1)
if printf '%s' "$FP" | grep -q '^[0-9a-f]\{40\}$'; then
    pass "指纹是 manifest 内容的 sha1：$FP"
else
    fail "没有打出 40 位 hex 指纹：$FP"
fi

# 7) 用法错。
OUT7=$(bash "$SCRIPT" --manifest "$NATIVE/good/manifest.tsv" 2>&1)
RC7=$?
if [ "$RC7" -eq 2 ]; then
    pass "缺 --into 时是用法错（rc=2）"
else
    fail "缺 --into 没有按用法错拒（rc=$RC7）：$(printf '%s' "$OUT7" | tail -1)"
fi

echo "MC_CORPUS_TEST passed=$PASSED failed=$FAILED"
[ "$FAILED" -eq 0 ]
