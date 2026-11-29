# 语料判决表解析器：吃 corpus-run.sh 写下的 artifacts.tsv + raw/ 日志，吐一张「每件一行」的表。
# 可单独重跑旧日志（同一份 raw/ 换 sha 标签即可），不需要 JVM。
import os, re, sys, json, zipfile

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

out, raw, sha, mode, total, missing = sys.argv[1:7]
total, missing = int(total), int(missing)

# 码 → 性质。未知码记为 UNKNOWN，不猜。
NATURE = {
    'CAPABILITY_GAP': '我方债',
    'MOD_DEFECT': '模组缺陷',
    'LOADER_DEFECT': '加载器缺陷',
    'MOD_CONFLICT': '冲突',
}
# 已知会把正常模组判死的码：出现在 MOD_DEFECT 里就是「可疑误报」，单独一栏，不并入模组缺陷。
SUSPECT = {
    'ENTRYPOINT_METHOD_ABSENT': '构造器查找用 getDeclaredMethods（findMethod 不查 <init>）',
    'DEPENDENCY_MISSING': 'jar 自带 META-INF/jarjar 时不该判缺',
    'TRACE_INVALID': '归因在传递中丢；内核拒绝时 inputs 必空',
    'MOD_METADATA_AMBIGUOUS': '双描述符按设计拒绝（记能力边界，不算误报）— 见此码时人工判',
}

def modids(path):
    ids = []
    try:
        z = zipfile.ZipFile(path)
    except Exception:
        return ids
    try:
        if 'fabric.mod.json' in z.namelist():
            j = json.loads(z.read('fabric.mod.json').decode('utf-8', 'replace'))
            if j.get('id'): ids.append(j['id'])
    except Exception:
        pass
    for cand in ('META-INF/mods.toml', 'META-INF/neoforge.mods.toml'):
        if cand in z.namelist():
            t = z.read(cand).decode('utf-8', 'replace')
            for m in re.finditer(r'^\s*modId\s*=\s*"([^"]+)"', t, re.M):
                ids.append(m.group(1))
    return sorted(set(ids))

arts = []
for line in open(os.path.join(out, 'artifacts.tsv'), encoding='utf-8'):
    g, name, path, present, loaders, desc = line.rstrip('\n').split('\t')
    arts.append(dict(group=g, name=name, path=path, present=present == '1',
                     loaders=loaders, desc=desc,
                     ids=modids(path) if present else []))

def parse(text):
    lines = [l.rstrip('\n') for l in text.splitlines()]
    exit_code = None
    for l in lines:
        m = re.fullmatch(r'EXIT=(\d+)', l)
        if m: exit_code = int(m.group(1))
    verdict_lines = [l for l in lines if re.match(r'^(PASS|REFUSED)\b', l)]
    refusals = [l for l in lines if l.startswith('refusal ')]
    gaps_mod = {}
    for l in lines:
        m = re.match(r'^mod\s+(\S+)', l)
        if m:
            g = re.search(r'gaps=(\d+)', l)
            if g: gaps_mod[m.group(1)] = int(g.group(1))
    refused_ids = set()
    for l in refusals:
        m = re.search(r'subject=([^\s]+)', l)
        if m: refused_ids.add(m.group(1).split('->')[0].strip())
    tally = {}
    for l in lines:
        if l.startswith('tally '):
            for k, v in re.findall(r'([A-Z_]+)=(\d+)', l): tally[k] = int(v)
    crash = 'Exception in thread "main"' in text
    return dict(exit=exit_code, verdict=verdict_lines, refusals=refusals,
                gaps=gaps_mod, refused_ids=refused_ids, tally=tally, crash=crash)

def codes_of(refusals):
    out = []
    for l in refusals:
        m = re.search(r'refusal\s+(\w+)/([\w]+)', l)
        if m: out.append((m.group(1), m.group(2), l))
    return out

logs = {}
if mode == 'set':
    p = os.path.join(raw, 'set.txt')
    if os.path.exists(p):
        logs['__set__'] = parse(open(p, encoding='utf-8', errors='replace').read())
else:
    for a in arts:
        if not a['present']: continue
        tag = re.sub(r'[^A-Za-z0-9._-]', '_', a['name'])
        p = os.path.join(raw, tag + '.txt')
        if os.path.exists(p):
            logs[a['name']] = parse(open(p, encoding='utf-8', errors='replace').read())

set_parsed = logs.get('__set__')
rows = []
for a in arts:
    if not a['present']:
        rows.append(dict(a, status='NOT_DOWNLOADED', first='-', refusals='-', nature='-', exit='-', crash='-', note='本地无此 jar'))
        continue
    if mode == 'each':
        p = logs.get(a['name'])
    else:
        p = set_parsed
    if p is None:
        rows.append(dict(a, status='NOT_STARTED', first='-', refusals='-', nature='-', exit='-', crash='-', note='没有运行日志'))
        continue
    if not p['verdict']:
        rows.append(dict(a, status='NOT_STARTED', first='(无判决行)', refusals='-', nature='-',
                         exit=p['exit'], crash='yes' if p['crash'] else 'no',
                         note='没跑起来（不是被拒绝）'))
        continue
    # 归属：整组模式下只认点名到自己的拒绝行 / 缺口行
    ids = set(a['ids'])
    mine = [l for l in p['refusals'] if any(re.search(r'subject=\s*%s\b' % re.escape(i), l) for i in ids)]
    my_gaps = sum(v for k, v in p['gaps'].items() if k in ids)
    if mode == 'set' and not mine and my_gaps == 0:
        status = 'PASS(no-refusal)' if p['verdict'] and p['verdict'][0].startswith('PASS') else 'NO-LINE'
        rows.append(dict(a, status=status, first=p['verdict'][0][:60], refusals=0, nature='-',
                         exit=p['exit'], crash='yes' if p['crash'] else 'no', note='整组里没有点名到它'))
        continue
    cc = codes_of(mine)
    buckets = {}
    suspect = []
    for nat, code, line in cc:
        buckets[nat] = buckets.get(nat, 0) + 1
        if nat == 'MOD_DEFECT' and code in SUSPECT:
            suspect.append('%s(%s)' % (code, SUSPECT[code]))
    gap_line_missing = my_gaps > 0 and buckets.get('CAPABILITY_GAP', 0) == 0
    nat_txt = ' '.join('%s=%d' % (NATURE.get(k, k), v) for k, v in sorted(buckets.items())) or '-'
    if suspect:
        nat_txt += ' 可疑误报=' + str(len(suspect))
    first = p['verdict'][0]
    status = 'PASS' if first.startswith('PASS') and not mine and my_gaps == 0 else (
             'PARTIALLY' if my_gaps > 0 and not mine else 'REFUSED')
    note = ('gaps=%d' % my_gaps) if my_gaps else ''
    if gap_line_missing:
        note = (note + ' | ' if note else '') + '缺口行缺失（表头 gaps>0 而 tally CAPABILITY_GAP=0，按运行缺陷记）'
    if suspect: note = (note + ' | ' if note else '') + '; '.join(sorted(set(suspect)))
    rows.append(dict(a, status=status, first=first[:60], refusals=len(mine), nature=nat_txt,
                     exit=p['exit'], crash='yes' if p['crash'] else 'no', note=note))

cols = ['group', 'name', 'loaders', 'status', 'first', 'refusals', 'nature', 'exit', 'crash', 'ids', 'note']
path = os.path.join(out, 'corpus-%s-%s.tsv' % (sha, mode))
with open(path, 'w', encoding='utf-8') as f:
    f.write('# 语料判决表 sha=%s mode=%s 生成=corpus-run.sh\n' % (sha, mode))
    f.write('# 判据：无判决行=NOT_STARTED（没跑起来，不是被拒）；码按性质分栏；条数降而性质坏=回归\n')
    f.write('\t'.join(cols) + '\n')
    for r in rows:
        r2 = dict(r); r2['ids'] = ','.join(r['ids']); 
        f.write('\t'.join(str(r2.get(c, '')) for c in cols) + '\n')

# 控制台表
w = max([len(r['name']) for r in rows] + [8])
print()
print('%-*s %-12s %-6s %-6s %-4s %-4s %s' % (w, 'artifact', 'status', 'refus', 'exit', 'crash', 'gaps', 'nature / note'))
for r in rows:
    print('%-*s %-12s %-6s %-6s %-4s %-4s %s%s' % (
        w, r['name'][:w], r['status'], r['refusals'], r['exit'], r['crash'],
        r['note'] and '' or '', r['nature'] if r['nature'] != '-' else '', ('  ' + r['note']) if r['note'] != '-' else ''))

from collections import Counter
c = Counter(r['status'] for r in rows)
print()
print('语料 %d 件（本地缺失 %d）；状态分布：%s' % (total, missing, dict(c)))
# 通过率的分子/分母按既定口径：PASS(clean) + 非我方问题；缺口件不进分子
n_pass = c.get('PASS', 0)
print('通过率口径：分子 = PASS(clean) + 非我方问题（四类）；缺口件不进分子。本表 PASS=%d / %d = %.1f%%（未计入非我方问题判定，需人工逐条判）'
      % (n_pass, total, 100.0 * n_pass / total if total else 0))
print('表: %s' % path)
