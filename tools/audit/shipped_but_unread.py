#!/usr/bin/env python3
"""发出去但没人读的产物审计（shipped-but-unread auditor）。

背景：`unimute-loader.jar` 里带了一份 `META-INF/unimute/maps/srg-intermediary-*.tiny`，
而 `src/main/java` 里没有任何代码按类路径读它——地图表在发行物里睡了很久，代价是整条发布链卡了
几小时。这类缺陷的共同形态是：**打包步骤加了东西，消费侧一个字节都没变。**

这个脚本把「发行物里的非 class 资源」与「`src/main/java` 里的读取点」逐条对上，分三档：

- `READ`   —— 找到读取点，给出 `文件:行` 与那条实参原文；
- `MAYBE`  —— 只匹配到目录前缀或文件名，读不读得到取决于运行期拼出来的名字，需要人复核；
- `UNREAD` —— 一处类路径读取都没有。文件系统上的读取**不算**：发行物里只有 jar 条目，
  `libs/maps/...` 那一路在玩家机器上永远是空。

四种搜索形态各扫一遍（这是判定「谁会读它」的全部依据）：

1. 文件名 / 文件主干字面量；
2. 目录前缀字面量（含 `static final String DIR = "a/b/"` 这类常量）；
3. `getResource*` 的字面量实参；
4. 常量拼接：`getResourceAsStream(PREFIX + file)`，常量先代入再判前导静态部分。

只读仓库，不写仓库里的任何文件；TSV 由 `--tsv` 指定（默认打印到 stdout）。

用法：
    python tools/audit/shipped_but_unread.py
    python tools/audit/shipped_but_unread.py --tsv handoffs/audit-shipped-unread.tsv
    python tools/audit/shipped_but_unread.py --root <别的 worktree> --bucket UNREAD
"""

from __future__ import annotations

import argparse
import dataclasses
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import javasrc  # noqa: E402

TOOL_VERSION = "0.1.0"

# 发行物 = scripts/loader-dist.sh 打出来的 unimute-loader.jar。四处来源各有所有权：
# ① Gradle 打 src/main/resources/**（普通资源）；
# ② Gradle 的 processResources 把 contracts/ 下两份契约复制进资源根（build.gradle:211-216）；
# ③ loader-dist 把 libs/maps/*.tiny|*.tsrg 拷进 META-INF/unimute/maps/（scripts/loader-dist.sh:337-382）；
# ④ loader-dist 自己生成三个文件：unimute-build.properties / META-INF/unimute-shim.json /
#    META-INF/unimute-maps.properties（loader-dist.sh:290-368）。
CONTRACT_COPIES = ("clauses.json", "version-identity.json")
MAP_RESOURCE_DIR = "META-INF/unimute/maps"
MAP_SOURCE_DIR = "libs/maps"
GENERATED_ENTRIES = (
    "unimute-build.properties",
    "META-INF/unimute-shim.json",
    "META-INF/unimute-maps.properties",
)

# 运行期数据：缺了它会在游戏里出错，或者让我们的自证不再成立。
RUNTIME_PREFIXES = (
    "META-INF/unimute/maps/",
    "META-INF/unimute-maps.properties",
    "semantic/",
    "symtab/",
    "contracts/",
    "dev/unimute/host/",
)

TEXT_LIMIT = 512 * 1024
EXTENSIONS = (".symtab.gz", ".provenance.json", ".properties", ".tsv", ".tiny", ".tsrg", ".json",
              ".txt", ".cfg", ".map", ".gz")


def layer_of(path: str) -> str:
    """按 AGENTS.md 的层归属表给建议归属（只用于报告，不改任何东西）。"""
    path = path.replace("\\", "/")
    for prefix in ("src/main/java/", "src/test/java/"):
        if path.startswith(prefix):
            path = path[len(prefix):]
    rules = (
        (("contracts/", "schema/", "dev/unimute/contract/", "dev/unimute/check/", "dev/unimute/decision/",
          "dev/unimute/failure/", "records/**"), "L1 契约与诊断"),
        (("dev/unimute/convert/", "dev/unimute/depend/"), "L2 转换与元数据"),
        (("dev/unimute/preflight/host/", "dev/unimute/preflight/selector/", "dev/unimute/ir/"), "L3 映射与宿主索引"),
        (("dev/unimute/inject/", "dev/unimute/preflight/MixinPreflight", "dev/unimute/preflight/InjectionTargetRegistry"), "L4 注入"),
        (("dev/unimute/host/", "dev/unimute/adapt/", "net/fabricmc/", "net/minecraftforge/",
          "org/spongepowered/", "org/apache/"), "L5 宿主与 API"),
        (("dev/unimute/boot/", "scripts/"), "L6 引导与启动器"),
    )
    for prefixes, layer in rules:
        if any(path.startswith(prefix) for prefix in prefixes):
            return layer
    return "未归属"


def _shipped_skips(loader_dist: str) -> list[str]:
    """打包器自己跳过的文件名 glob。

    `#347` 之后 loader-dist 里有 `official-srg-*) … skipped=unused-lane … continue`：那份表留在
    `libs/maps/` 但**不进 jar**。审计如果照目录枚举，就会把「已经处置掉的东西」继续报成 UNREAD。
    """
    return re.findall(r"^\s*([\w.*-]+)\)\s*echo\s+\"LOADER_DIST_MAPS\s+skipped=", loader_dist, re.MULTILINE)


def _glob_matches(pattern: str, name: str) -> bool:
    if pattern.endswith("*"):
        return name.startswith(pattern[:-1])
    return name == pattern


def tree_sha(root: str) -> str:
    """被审计的那棵树是谁：`记录 sha` 少了这一列，结论第二天就会在前进过的 main 上被当成现状。"""
    import subprocess

    try:
        sha = subprocess.run(["git", "-C", root, "rev-parse", "HEAD"], capture_output=True, text=True,
                             timeout=20).stdout.strip()
        dirty = subprocess.run(["git", "-C", root, "status", "--porcelain"], capture_output=True, text=True,
                               timeout=20).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return "unknown"
    if not sha:
        return "unknown"
    return sha + ("+dirty" if dirty else "")


@dataclasses.dataclass
class Shipped:
    cp_path: str          # classpath 路径，不带前导斜杠，例如 dev/unimute/host/at/index.txt
    on_disk: str | None   # 仓库里的来源路径（生成文件为 None）
    note: str             # 它是怎么进 jar 的

    @property
    def name(self) -> str:
        return self.cp_path.rsplit("/", 1)[-1]

    @property
    def directory(self) -> str:
        return self.cp_path.rsplit("/", 1)[0] + "/" if "/" in self.cp_path else ""

    @property
    def stem(self) -> str:
        name = self.name
        for extension in EXTENSIONS:
            if name.endswith(extension):
                return name[: -len(extension)]
        return name.rsplit(".", 1)[0]

    @property
    def runtime(self) -> bool:
        return self.cp_path.startswith(RUNTIME_PREFIXES)


@dataclasses.dataclass
class Verdict:
    bucket: str               # READ / MAYBE / UNREAD
    form: str                 # 命中的形态
    where: str                # 证据位置：文件:行 或目标资源本身
    evidence: str             # 证据原文
    fix: str                  # 建议修法
    layer: str


def _read_text(path: str) -> str:
    try:
        if os.path.getsize(path) > TEXT_LIMIT:
            return ""
        with open(path, "rb") as handle:
            raw = handle.read()
    except OSError:
        return ""
    if b"\x00" in raw[:2048]:
        return ""
    return raw.decode("utf-8", "replace")


def enumerate_shipped(root: str) -> tuple[list[Shipped], list[str]]:
    """枚举发行物里的非 class 资源，并核对打包路径的来源没变。"""
    shipped: list[Shipped] = []
    warnings: list[str] = []
    resources = os.path.join(root, "src", "main", "resources")
    for current, _dirs, files in os.walk(resources):
        for file_name in sorted(files):
            if file_name.endswith(".class"):
                continue
            absolute = os.path.join(current, file_name)
            cp_path = os.path.relpath(absolute, resources).replace("\\", "/")
            shipped.append(Shipped(cp_path, absolute, "gradle jar：src/main/resources"))

    build_gradle = _read_text(os.path.join(root, "build.gradle"))
    if "processResources" not in build_gradle:
        warnings.append("build.gradle 里找不到 processResources：contracts 的两份契约是否还在发行物里，未验证")
    for name in CONTRACT_COPIES:
        on_disk = os.path.join(root, "contracts", name)
        if os.path.isfile(on_disk):
            shipped.append(Shipped("contracts/" + name, on_disk, "build.gradle processResources"))
        else:
            warnings.append("contracts/%s 不在仓库里：发行物清单少一项" % name)

    loader_dist = _read_text(os.path.join(root, "scripts", "loader-dist.sh"))
    skips = _shipped_skips(loader_dist)
    maps_dir = os.path.join(root, MAP_SOURCE_DIR)
    if os.path.isdir(maps_dir):
        for file_name in sorted(os.listdir(maps_dir)):
            if not (file_name.endswith(".tiny") or file_name.endswith(".tsrg")):
                continue
            skipped = next((pattern for pattern in skips if _glob_matches(pattern, file_name)), None)
            if skipped is not None:
                warnings.append("SKIPPED_BY_PACKAGER %s 匹配 loader-dist 的跳过规则 %r（不进发行物）"
                                % (file_name, skipped))
                continue
            shipped.append(
                Shipped(
                    cp_path=MAP_RESOURCE_DIR + "/" + file_name,
                    on_disk=os.path.join(maps_dir, file_name),
                    note="scripts/loader-dist.sh 拷进 " + MAP_RESOURCE_DIR + "/",
                )
            )
    else:
        warnings.append("%s 不在仓库里：映射表是否还进发行物，未验证" % MAP_SOURCE_DIR)

    for entry in GENERATED_ENTRIES:
        if entry not in loader_dist:
            warnings.append("scripts/loader-dist.sh 里找不到 %s：这一项是否仍进 jar，未验证" % entry)
        shipped.append(Shipped(entry, None, "scripts/loader-dist.sh 生成"))

    return shipped, warnings


class JavaIndex:
    """src/main/java 的索引：字面量、getResource* 调用、常量表。"""

    def __init__(self, root: str) -> None:
        self.files: list[javasrc.JavaFile] = []
        source_root = os.path.join(root, "src", "main", "java")
        for current, _dirs, files in os.walk(source_root):
            for file_name in sorted(files):
                if not file_name.endswith(".java"):
                    continue
                absolute = os.path.join(current, file_name)
                try:
                    with open(absolute, "r", encoding="utf-8", errors="replace") as handle:
                        source = handle.read()
                except OSError:
                    continue
                relative = os.path.relpath(absolute, root).replace("\\", "/")
                self.files.append(javasrc.parse(relative, source))

        # 常量名 → 值。同名不同值（两个类里各定义一份）不代入，交给人工看，绝不猜。
        self.constants: dict[str, str] = {}
        seen: dict[str, set[str]] = {}
        for file in self.files:
            for constant in file.constants:
                seen.setdefault(constant.name, set()).add(constant.value)
        for name, values in seen.items():
            if len(values) == 1:
                self.constants[name] = next(iter(values))

        self.calls: list[tuple[str, javasrc.ClassResourceCall, str]] = []  # (file, call, resolved)
        self.literals: list[tuple[str, javasrc.Literal]] = []
        for file in self.files:
            for call in file.class_resource_calls:
                argument = call.arg.strip()
                # 一层局部变量展开：`String resource = BUNDLED_DIR + name; loader.getResourceAsStream(resource)`
                expanded = file.assignments.get(argument, argument)
                resolved = javasrc.substitute_constants(expanded, self.constants)
                self.calls.append((file.path, call, resolved))
            for literal in file.literals:
                self.literals.append((file.path, literal))


def _classify(resource: Shipped, index: JavaIndex, shipped: list[Shipped], readable: dict[str, str],
              read_paths: frozenset[str]) -> Verdict:
    path = resource.cp_path
    name = resource.name
    directory = resource.directory

    exact: list[tuple[str, str]] = []            # (file:line, 原文)
    prefix: list[tuple[str, str]] = []           # getResource* 的实参只剩目录前缀
    full_literal: list[tuple[str, str]] = []     # 全路径字面量
    name_literal: list[tuple[str, str]] = []     # 文件名字面量
    dir_literal: list[tuple[str, str]] = []      # 目录前缀字面量（含拼名字的语句原文）
    stem_literal: list[tuple[str, str]] = []     # 带 '-/_' 结尾的主干前缀（目录扫描形态）
    filesystem: list[tuple[str, str]] = []       # 只出现在文件系统调用里的命中

    for file, call, resolved in index.calls:
        static, _dynamic = javasrc.static_prefix(resolved)
        static = static.lstrip("/")
        where = "%s:%d" % (file, call.line)
        text = "%s(%s) resolved=%s" % (call.name, call.arg, resolved)
        if static == path:
            exact.append((where, text))
        elif static and static.endswith("/") and path.startswith(static):
            prefix.append((where, text))

    for file, literal in index.literals:
        value = literal.value.lstrip("/")
        where = "%s:%d" % (file, literal.line)
        text = "%s %s(%s)" % (where, literal.call or "<plain>", literal.value)
        if value == path:
            full_literal.append((where, text))
        elif value == name:
            if javasrc.is_filesystem_call(literal.call):
                filesystem.append((where, text))
            else:
                name_literal.append((where, text))
        elif (value.endswith("/") and path.startswith(value)
              and _covers_directory(value, directory) and _is_path_base(literal.statement)):
            dir_literal.append((where, text + " stmt=" + literal.statement))
        elif resource.stem and (value == resource.stem
                                or (value.endswith(("-", "_")) and resource.stem.startswith(value))):
            # 主干前缀只有在文件枚举/路径拼接的实参里才是「读取点」；
            # `area.setName("unimute-…")` 这种同前缀的 UI 名字不算，否则会把无关资源算成有人读。
            if javasrc.is_filesystem_call(literal.call):
                filesystem.append((where, text))

    # 目录清单式读取：同目录里有一份**自己已经被读到**的清单，清单里点名了这个文件。
    # 用「清单自己是不是 READ」而不是「这个文件里有没有出现这个名字」——provenance.json 里也写着
    # 表名，但它是数据，不是读者，拿它当清单会把两份没人读的文件互相证明成「有人读」。
    index_hits: list[str] = []
    for sibling in shipped:
        if sibling.directory != directory or sibling.cp_path == path:
            continue
        if sibling.cp_path not in read_paths or sibling.cp_path not in readable:
            continue
        if name in readable[sibling.cp_path]:
            index_hits.append("%s 点名 %s" % (sibling.cp_path, name))

    layer = layer_of(path)
    if exact:
        return Verdict("READ", "GET_RESOURCE_EXACT", exact[0][0], _evidence(path, exact), "已有读取点，无需动作", layer)
    if prefix and index_hits:
        where = prefix[0][0]
        return Verdict("READ", "GET_RESOURCE_INDEXED", where,
                       _evidence(path, prefix) + " ／ 清单：" + "、".join(index_hits[:2]),
                       "已有读取点（目录前缀 + 清单点名），无需动作", layer)
    if prefix:
        where, text = prefix[0]
        if any(mark in text for mark in ('"/"', ".json", ".properties", ".tsv")):
            return Verdict("READ", "GET_RESOURCE_DYNAMIC", where, _evidence(path, prefix),
                           "按名字拼装读；人工复核拼出来的名字确实覆盖这一份", layer)
        return Verdict("MAYBE", "DIR_PREFIX_ONLY", where, _evidence(path, prefix),
                       "只有目录前缀；要么补一条按名字读的点，要么断言运行期不会连到它", layer)
    if dir_literal and index_hits:
        where = dir_literal[0][0]
        return Verdict("READ", "GET_RESOURCE_INDEXED", where,
                       _evidence(path, dir_literal) + " ／ 清单：" + "、".join(index_hits[:2]),
                       "已有读取点（目录前缀 + 清单点名），无需动作", layer)
    if dir_literal:
        where, text = dir_literal[0]
        extension_literals = ('".json"', '".properties"', '".tsv"', '".txt"', '".cfg"')
        if "+" in text and any(mark in text for mark in extension_literals):
            return Verdict("READ", "GET_RESOURCE_DYNAMIC", where, _evidence(path, dir_literal),
                           "按名字拼装读；人工复核拼出来的名字确实覆盖这一份", layer)
    if full_literal:
        where = full_literal[0][0]
        return Verdict("READ", "FULL_PATH_LITERAL", where, _evidence(path, full_literal),
                       "全路径字面量命中；复核它走的是类路径而不是工作目录", layer)
    if name_literal:
        where = name_literal[0][0]
        return Verdict("READ", "FILENAME_LITERAL", where, _evidence(path, name_literal),
                       "按文件名读；确认拼出的目录与 jar 内路径一致", layer)
    jar_enum, jar_unmatched = _jar_enum_hits(resource, index)
    if jar_enum:
        where = jar_enum[0][0]
        return Verdict("READ", "JAR_ENUM", where, _evidence(path, jar_enum),
                       "按 jar 条目前缀枚举读（ZipFile + 目录前缀 + 文件名前缀）；改动前缀就要同步这份审计", layer)
    entry_calls = _jar_entry_call_hits(resource, index)
    if entry_calls:
        where = entry_calls[0][0]
        return Verdict("READ", "JAR_ENTRY_CALL", where, _evidence(path, entry_calls),
                       "经单一读取口（MappingTables.find/require）按前缀从 jar 取；前缀变了要同步这份审计", layer)
    if filesystem:
        where = filesystem[0][0]
        return Verdict(
            "UNREAD", "FILESYSTEM_ONLY", where, _evidence(path, filesystem),
            "只有文件系统读取点（开发期路径）。发行物里只有 jar 条目，这条路在玩家机器上读到的是空："
            "要么改成读 classpath " + path + "，要么不要把它打进 jar",
            layer_of(where.split(":")[0]),
        )
    if jar_unmatched:
        where = jar_unmatched[0][0]
        return Verdict("UNREAD", "PREFIX_NOT_READ", where, _evidence(path, jar_unmatched),
                       "这个目录有 jar 读取点，但只认别的前缀：要么给它补一个前缀（读它），"
                       "要么不要把它打进 jar", layer)
    if dir_literal or stem_literal:
        hits = dir_literal + stem_literal
        return Verdict("MAYBE", "PREFIX_LITERAL_ONLY", hits[0][0], _evidence(path, hits),
                       "只匹配到前缀字面量（不是读取点）；按「删掉或补读取点」处置", layer)
    return Verdict("UNREAD", "NONE", path, _evidence(path, []),
                   "打包步骤加了它但没有消费方：删掉这一步，或补一个读取点（写清谁在什么时机读）", layer)


def _covers_directory(value: str, directory: str) -> bool:
    """目录前缀要覆盖到「文件所在目录」或至少两段。

    单段的 `META-INF/` 不算：那是「跳过元数据条目」的守卫，不是「去读这个目录」的入口。
    """
    if value == "META-INF/":
        return False
    if value == directory:
        return True
    return len([segment for segment in value.split("/") if segment]) >= 2


def _jar_entry_call_hits(resource: Shipped, index: JavaIndex) -> list[tuple[str, str]]:
    """单一读取口的形态：`MappingTables.find(TABLE_PREFIX)`。

    表目录与 jar 枚举收在一个类里（`preflight/host/MappingTables`），前缀由调用方当实参传进去
    ——本文件里没有那条前缀字面量。不认这一形态，`official-mojmap-intermediary-*` 会被再次误报成 UNREAD
    （`#343` 之前正是如此）。
    """
    readers: set[str] = set()
    for file in index.files:
        if "ZipFile" not in file.code and "JarFile" not in file.code:
            continue
        for literal in file.literals:
            value = literal.value.lstrip("/")
            if (value.endswith("/") and resource.cp_path.startswith(value)
                    and _covers_directory(value, resource.directory)):
                readers.add(os.path.basename(file.path)[: -len(".java")])
                break
    if not readers:
        return []
    hits: list[tuple[str, str]] = []
    pattern = re.compile(r"\b([A-Z][\w$]*)\.(find|require|load|read|open|source)\s*\(([^()]*)\)")
    for file in index.files:
        if os.path.basename(file.path)[: -len(".java")] in readers:
            continue
        for match in pattern.finditer(file.code):
            if match.group(1) not in readers:
                continue
            resolved = javasrc.substitute_constants(match.group(3), index.constants)
            candidates = [literal for literal in javasrc._STRING_RE.findall(resolved)]
            if not any(candidate and len(candidate) > 3 and
                       (candidate == resource.stem or resource.stem.startswith(candidate))
                       for candidate in candidates):
                continue
            line = file.code.count("\n", 0, match.start()) + 1
            hits.append(("%s:%d" % (file.path, line),
                         "%s:%d %s.%s(%s) resolved=%s" % (file.path, line, match.group(1), match.group(2),
                                                          match.group(3).strip(), resolved)))
    return hits


def _jar_enum_hits(resource: Shipped, index: JavaIndex) -> tuple[list[tuple[str, str]], list[tuple[str, str]]]:
    """自 jar 枚举读取：`new ZipFile(自家 jar)` + 目录前缀 + 文件名前缀，逐条比名字。

    这是 `getResource` 之外唯一合法的「读得到发行物条目」的形态（`ModProjectionTables` 就是这么读映射表的）。
    返回两栏：命中的证据；以及「这个目录有读者、但读者只认别的前缀」的证据——后者是**没被读到**，不是读到。
    """
    markers = ("new ZipFile(", "new JarFile(", "ZipInputStream", "JarInputStream")
    hits: list[tuple[str, str]] = []
    unmatched: list[tuple[str, str]] = []
    for file in index.files:
        if not any(marker in file.code for marker in markers):
            continue
        directory_hit = None
        accepted: list[str] = []
        for literal in file.literals:
            value = literal.value.lstrip("/")
            if (not directory_hit and value.endswith("/") and resource.cp_path.startswith(value)
                    and _covers_directory(value, resource.directory)):
                directory_hit = literal
            if len(value) > 3 and value.endswith(("-", "_")):
                accepted.append(value)
        if not directory_hit:
            continue
        matched = [prefix for prefix in accepted
                   if resource.stem == prefix or resource.stem.startswith(prefix)]
        if matched:
            hits.append((
                "%s:%d" % (file.path, directory_hit.line),
                "%s:%d zip-entries prefix=%r name-prefix=%r" % (
                    file.path, directory_hit.line, directory_hit.value, matched[0]),
            ))
        else:
            unmatched.append((
                "%s:%d" % (file.path, directory_hit.line),
                "%s:%d 读 %r 但只认前缀 %s（本名 %r 一个都不匹配）" % (
                    file.path, directory_hit.line, directory_hit.value,
                    sorted(set(accepted))[:6], resource.name),
            ))
    return hits, unmatched


def _is_path_base(statement: str) -> bool:
    """这条语句在「拼一个路径」吗？

    `String PREFIX = "dev/unimute/host/at/";`、`return "/semantic/shape/" + v + ...` 是；
    `entry.startsWith("META-INF/")` 只是拿它做前缀判断，不是读取——那种不该算成目录读取点。
    """
    if "+" in statement:
        return True
    return "=" in statement.replace("==", "").replace("!=", "")


def _evidence(path: str, hits: list[tuple[str, str]]) -> str:
    body = " ｜ ".join(text for _where, text in hits[:2]) if hits else "零命中"
    return "[%s] %s" % (path, body)


def _read_dispositions(path: str) -> dict[str, str]:
    """人工复核结论：两列 TSV，第一列是 classpath 路径，第二列是处置（删 / 补读取点 / 已修(#NNN) …）。"""
    dispositions: dict[str, str] = {}
    if not path:
        return dispositions
    with open(path, "r", encoding="utf-8") as handle:
        for line in handle:
            line = line.rstrip("\n")
            if not line or line.startswith("#") or "\t" not in line:
                continue
            key, value = line.split("\t", 1)
            dispositions[key.strip()] = value.strip()
    return dispositions


def severity_of(verdict: Verdict, resource: Shipped) -> str:
    if verdict.bucket == "UNREAD":
        return "HIGH" if resource.runtime else "MEDIUM"
    if verdict.bucket == "MAYBE":
        return "MEDIUM" if resource.runtime else "LOW"
    return "INFO"


def main() -> int:
    parser = argparse.ArgumentParser(description="发行物里有没有「发出去但没人读」的资源")
    parser.add_argument("--root", default=os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))
    parser.add_argument("--tsv", default="")
    parser.add_argument("--bucket", default="", help="只打印某一档：READ / MAYBE / UNREAD")
    parser.add_argument("--dispositions", default="",
                        help="人工复核结论：两列 TSV（资源路径<TAB>处置），填进「处置」列")
    parser.add_argument("--version", action="store_true")
    args = parser.parse_args()

    if args.version:
        print("shipped_but_unread " + TOOL_VERSION)
        return 0

    root = os.path.abspath(args.root)
    shipped, warnings = enumerate_shipped(root)
    index = JavaIndex(root)
    readable = {resource.cp_path: _read_text(resource.on_disk) for resource in shipped if resource.on_disk}

    # 两遍：第一遍不认任何清单，拿到「自己就有读取点」的那批；第二遍才允许用它们当目录清单。
    read_paths: frozenset[str] = frozenset()
    for _pass in range(2):
        verdicts = {resource.cp_path: _classify(resource, index, shipped, readable, read_paths)
                    for resource in shipped}
        read_paths = frozenset(path for path, verdict in verdicts.items() if verdict.bucket == "READ")

    rows: list[tuple[str, Shipped, Verdict]] = [
        (severity_of(verdicts[resource.cp_path], resource), resource, verdicts[resource.cp_path])
        for resource in shipped
    ]

    order = {"HIGH": 0, "MEDIUM": 1, "LOW": 2, "INFO": 3}
    rows.sort(key=lambda row: (order[row[0]], row[1].cp_path))

    dispositions = _read_dispositions(args.dispositions)
    sha = tree_sha(root)

    header = ["严重度", "文件:行", "形态", "证据原文", "建议修法", "归属层", "核对时 main sha", "处置"]
    lines = ["\t".join(header)]
    for severity, resource, verdict in rows:
        if args.bucket and verdict.bucket != args.bucket:
            continue
        evidence = verdict.evidence.replace("\t", " ").replace("\n", " ")
        fix = verdict.fix.replace("\t", " ").replace("\n", " ")
        lines.append("\t".join([
            severity,
            verdict.where,
            "%s/%s" % (verdict.bucket, verdict.form),
            evidence,
            fix,
            verdict.layer,
            sha,
            dispositions.get(resource.cp_path, "—"),
        ]))

    counts = {"READ": 0, "MAYBE": 0, "UNREAD": 0}
    for _severity, _resource, verdict in rows:
        counts[verdict.bucket] += 1
    high = sum(1 for severity, _resource, _verdict in rows if severity == "HIGH")
    high_unread = sum(1 for severity, _resource, verdict in rows if severity == "HIGH" and verdict.bucket == "UNREAD")

    text = "\n".join(lines) + "\n"
    if args.tsv:
        target = args.tsv if os.path.isabs(args.tsv) else os.path.join(os.getcwd(), args.tsv)
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(text)
        print("TSV: %s rows=%d" % (target, len(lines) - 1))
    else:
        sys.stdout.write(text)

    print("SHIPPED_AUDIT tree=%s resources=%d read=%d maybe=%d unread=%d HIGH=%d HIGH_UNREAD=%d"
          % (sha, len(rows), counts["READ"], counts["MAYBE"], counts["UNREAD"], high, high_unread))
    for warning in warnings:
        print("WARN " + warning)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
