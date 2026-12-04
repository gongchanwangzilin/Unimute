#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""制品**自己**声明了多少项——独立于产品解析算一遍。

六类，一类一栏，每项一行：
    member       类与成员声明（@Shadow / @Final / @Mutable / @Unique / @Accessor / @Invoker）
    entrypoint   入口点（fabric.mod.json 的 entrypoints、Forge/NeoForge 的 @Mod 类）
    registry     注册项（物品/方块/实体等注册调用点）
    event        事件订阅（@SubscribeEvent 方法、@Mod.EventBusSubscriber 类、Event.register 调用点）
    injection    Mixin 注入点（五类注入注解 × @At 个数）
    resource     资源与数据文件（assets/**、data/**、pack.mcmeta）

**为什么不能反过来用产品的台账当 declared**：等式 `declared == carried + refused`
如果两边同源，就永远成立，也永远证明不了「没少东西」。所以这一侧只读 jar 字节：
描述符按上游约定找（fabric.mod.json 的 mixins / MANIFEST 的 MixinConfigs），
注解从 class 文件里逐条读出来，注册与订阅按调用点逐处数。

输出 TSV：artifact  category  unit  evidence  absent  absent_reason
`unit` 是可对账的身份（类#成员@注解 / 描述符键 / jar 内路径），
`evidence` 是这条结论的字节出处（哪个文件、原文是什么），贴不出这一栏就不许进报表。

用法：
    python tools/completeness/inventory.py --ledger <ledger.tsv> --out <dir> [--only substr]
"""

import argparse
import io
import json
import os
import sys
import zipfile

import cfa

EXIT_OK = 0
EXIT_INPUT = 2

MEMBER_ANNOTATIONS = {
    "Lorg/spongepowered/asm/mixin/Shadow;": "Shadow",
    "Lorg/spongepowered/asm/mixin/Final;": "Final",
    "Lorg/spongepowered/asm/mixin/Mutable;": "Mutable",
    "Lorg/spongepowered/asm/mixin/Unique;": "Unique",
    "Lorg/spongepowered/asm/mixin/gen/Accessor;": "Accessor",
    "Lorg/spongepowered/asm/mixin/gen/Invoker;": "Invoker",
    "Lorg/spongepowered/asm/mixin/Overwrite;": "Overwrite",
}
INJECTION_ANNOTATIONS = {
    "Lorg/spongepowered/asm/mixin/injection/Inject;": "Inject",
    "Lorg/spongepowered/asm/mixin/injection/Redirect;": "Redirect",
    "Lorg/spongepowered/asm/mixin/injection/ModifyArg;": "ModifyArg",
    "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;": "ModifyArgs",
    "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;": "ModifyVariable",
    "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;": "ModifyConstant",
    "Lorg/spongepowered/asm/mixin/injection/ModifyExpressionValue;": "ModifyExpressionValue",
    "Lorg/spongepowered/asm/mixin/injection/WrapOperation;": "WrapOperation",
    "Lorg/spongepowered/asm/mixin/injection/WrapWithCondition;": "WrapWithCondition",
    "Lorg/spongepowered/asm/mixin/injection/ModifyReturnValue;": "ModifyReturnValue",
    "Lorg/spongepowered/asm/mixin/injection/Slice;": "Slice",
}
PSEUDO_ANNOTATION = "Lorg/spongepowered/asm/mixin/Pseudo;"
MOD_ANNOTATION = "Lnet/minecraftforge/fml/common/Mod;"
EVENT_SUBSCRIBE = "Lnet/minecraftforge/eventbus/api/SubscribeEvent;"
EVENT_BUS_SUBSCRIBER = "Lnet/minecraftforge/fml/common/Mod$EventBusSubscriber;"

# 注册调用点的判据：方法名与 owner 同时命中。宁可窄，不许宽——宽了会把
# 「我们自己没取到」算成模组的缺口，那比漏报更贵。
REGISTRY_METHOD_NAMES = ("register", "registerItem", "registerBlock", "registerEntityType",
                         "registerSimple", "registerNoItem", "registerBlockNoItem")
REGISTRY_OWNER_HINTS = ("registry", "registries", "deferredregister", "registryobject")

EVENT_REGISTER_NAMES = ("register", "addCallback", "registerCallback")


def owner_hint(owner):
    low = owner.lower()
    return any(hint in low for hint in REGISTRY_OWNER_HINTS)


def read_entries(jar):
    zf = zipfile.ZipFile(jar)
    return zf.namelist(), zf


def descriptor_text(zf, name):
    if name not in zf.namelist():
        return None
    try:
        return zf.read(name).decode("utf-8", "replace")
    except KeyError:
        return None


def fabric_entrypoints(zf, names):
    text = descriptor_text(zf, "fabric.mod.json")
    if text is None:
        return [], None
    try:
        data = json.loads(text)
    except Exception as exc:
        return [], "fabric.mod.json 解析失败（%s）：这一件按「我们读不懂」记，不算它没声明" % exc
    out = []
    entrypoints = data.get("entrypoints") or {}
    if isinstance(entrypoints, dict):
        for key, values in entrypoints.items():
            if not isinstance(values, list):
                values = [values]
            for index, value in enumerate(values):
                if isinstance(value, str):
                    text_value = value
                elif isinstance(value, dict):
                    text_value = str(value.get("value", ""))
                else:
                    text_value = str(value)
                out.append(("fabric.mod.json#/entrypoints/%s[%d]" % (key, index),
                            "fabric.mod.json#/entrypoints/%s[%d]=\"%s\"" % (key, index, text_value)))
    return out, None


def forge_toml_paths(zf, names):
    out = []
    for prefix in ("META-INF/mods.toml", "mods.toml", "META-INF/neoforge.mods.toml", "neoforge.mods.toml"):
        if prefix in names:
            out.append(prefix)
    return out


def toml_mod_ids(text):
    """读 [[mods]] 的 modId 与 [[mixins]] 的 config。

    只做这两件事，不实现整份 TOML：多读一个键就可能替模组「补」出一条它没写的声明。
    """
    mod_ids = []
    mixin_configs = []
    section = None
    for raw in (text or "").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("["):
            low = line.lower()
            if low.startswith("[[mods]]"):
                section = "mods"
            elif low.startswith("[[mixins]]"):
                section = "mixins"
            else:
                section = None
            continue
        if "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip().lower()
        value = value.strip().strip('"').strip("'")
        if section == "mods" and key == "modid":
            mod_ids.append(value)
        elif section == "mixins" and key == "config":
            mixin_configs.append(value)
    return mod_ids, mixin_configs


def manifest_mixin_configs(zf):
    try:
        text = zf.read("META-INF/MANIFEST.MF").decode("utf-8", "replace")
    except KeyError:
        return []
    out = []
    for line in text.replace("\r\n", "\n").split("\n"):
        if line.lower().startswith("mixinconfigs:"):
            value = line.split(":", 1)[1]
            out.extend(v.strip() for v in value.split(",") if v.strip())
    return out


def fabric_mixin_configs(zf, names):
    text = descriptor_text(zf, "fabric.mod.json")
    if text is None:
        return []
    try:
        data = json.loads(text)
    except Exception:
        return []
    node = data.get("mixins")
    out = []
    if isinstance(node, str):
        out.append(node)
    elif isinstance(node, list):
        out.extend(str(v) for v in node if isinstance(v, str))
    elif isinstance(node, dict):
        for key in ("mixins", "client", "server"):
            values = node.get(key)
            if isinstance(values, str):
                out.append(values)
            elif isinstance(values, list):
                out.extend(str(v) for v in values if isinstance(v, str))
    return out


def mixin_config_meta(zf, config_path):
    """配置里**写了**的两个键：`required` 与 `defaultRequire`。

    只读字面，不替模组补默认值：键不存在时记 `<absent>`，由调用方按上游默认处理并**在理由里写明是哪一层默认**。
    `required=false` 是「目标类不在就跳过整个配置」，`defaultRequire` 是「没写 `require` 的注入点用几」——
    前者管缺席（目标不在），后者管零匹配（目标在、注入点没匹配到），两件事不许折成一个。
    """
    text = descriptor_text(zf, config_path)
    if text is None:
        return {"required": "<absent>", "defaultRequire": "<absent>", "readable": False}
    try:
        data = json.loads(text)
    except Exception:
        return {"required": "<absent>", "defaultRequire": "<absent>", "readable": False}
    return {"required": data.get("required", "<absent>"),
            "defaultRequire": data.get("defaultRequire", "<absent>"),
            "readable": True}


def config_default_require(meta):
    """配置的 `defaultRequire` 折成整数。没写就是上游默认 0（`MixinConfig#defaultRequireValue`）。"""
    value = meta.get("defaultRequire")
    if value == "<absent>":
        return 0, "配置没写 defaultRequire → 按上游默认 0"
    if isinstance(value, bool) or not isinstance(value, int):
        return None, "defaultRequire 不是整数（%r）——记未验证，不折成 0" % (value,)
    if value < 0:
        return None, "defaultRequire 是负数（%d）——由上游折成实际值，这里不猜" % value
    return value, "配置 defaultRequire=%d" % value


def injection_require(ann, cf, default_require, default_note):
    """一条注入注解的**有效** `require`：注解写了就用注解的，没写就用配置的，配置没写就是 0。

    三态必须分开：`0`（上游说这里可以没有）、`>0`（少一处就算失败）、`None`（我们没取到）。
    把 `None` 折成 0，等于替模组声明了一条它没写的宽容——那会让真缺口记成缺席。
    """
    raw = ann.values.get("require")
    if raw is None:
        return default_require, default_note
    value = cf.int_value(raw)
    if value is None:
        return None, "require 的值解不出（常量池里没有那个 Integer）——记未验证，不折成 0"
    if value < 0:
        if default_require is None:
            return None, "require=%d 要用配置默认值，而配置的 defaultRequire 也读不懂" % value
        return default_require, "require=%d（用配置默认值）→ %d" % (value, default_require)
    return value, "require=%d（注解原文）" % value


def mixin_classes(zf, config_path):
    """配置里列出的 Mixin 类 → jar 内 class 条目。

    配置里的类是**点号名**，jar 里的条目是**斜杠名**。拼错这一层是「类永远查不到」的
    经典形态（项目里真踩过：用 `package + "." + name` 去查条目表，一条也命中不了）。
    所以这里斜杠化之后再查，查不到就把条目名带出来，不许静默空格。
    """
    text = descriptor_text(zf, config_path)
    if text is None:
        return [], ["配置不存在: " + config_path]
    try:
        data = json.loads(text)
    except Exception as exc:
        return [], ["%s 解析失败（%s）" % (config_path, exc)]
    package = data.get("package") or ""
    out = []
    problems = []
    for key in ("mixins", "client", "server"):
        values = data.get(key) or []
        if not isinstance(values, list):
            continue
        for value in values:
            if not isinstance(value, str):
                continue
            base = value if "." in value and "/" not in value else value
            dotted = (package + "." + base) if package else base
            entry = dotted.replace(".", "/") + ".class"
            if entry in zf.namelist():
                out.append((entry, config_path + "#/" + key + "[" + value + "]"))
            else:
                problems.append("%s#/%s: %s 在 jar 内没有对应条目（%s）"
                                % (config_path, key, value, entry))
    return out, problems


def annotation_names(annos, table):
    return [table[a.desc] for a in annos if a.desc in table]


def at_count(annotation):
    """一条注入注解里写了几个 @At。

    `@At` 是注解数组元素（tag '['）。零个 @At 的注入是合法的（`@Overwrite` 不算注入），
    按「一处」计——上游对「没写 @At」的注入是硬失败，但**先把它数成一处**，
    这样等式两边都有它，判定交给产品侧的拒绝码。
    """
    value = annotation.values.get("at")
    if isinstance(value, dict) and "array" in value:
        return len(value["array"])
    return 1


def scan_jar(jar, artifact):
    names, zf = read_entries(jar)
    try:
        return _scan_open_jar(zf, names, "")
    finally:
        zf.close()


def _scan_open_jar(zf, names, prefix):
    """扫一层 jar。`prefix` 只在嵌套 jar 里非空（`jar!META-INF/jars/x.jar!/`）。

    嵌套 jar 必须进去扫：Fabric 的 JiJ 在 1.20.1 生态里是常态（45 件里多件带
    `META-INF/jars/*.jar`），产品侧也确实读它们（实测 sodium 的拒绝正文里，
    2 条与 5 条来自制品内嵌的 fabric 模块）。少扫这一层，声明面就比产品的视野小，
    等式会因为「我们没看见」而假成立。

    每项还带一格 `absent`：**模组自己说可以没有**的那一类（`require=0` 的注入点、
    `"required": false` 的配置里的成员）。它不是携带，也不是拒绝，也不是缺口——
    它是「模组没要」，按三项等式单独记一栏；判据只从声明字节里取，不从「我们没对上」反推。
    """
    units = []
    notes = []

    fabric_entries, entry_problem = fabric_entrypoints(zf, names)
    if entry_problem:
        notes.append(entry_problem)
    for key_entry, evidence in fabric_entries:
        units.append(("entrypoint", key_entry, evidence, False, ""))

    config_paths = list(fabric_mixin_configs(zf, names))
    for toml in forge_toml_paths(zf, names):
        text = descriptor_text(zf, toml)
        mod_ids, configs = toml_mod_ids(text)
        for mod_id in mod_ids:
            units.append(("entrypoint", "%s#/mods/modId=%s" % (toml, mod_id),
                          "%s#/mods modId=\"%s\"" % (toml, mod_id), False, ""))
        for config in configs:
            if config in names:
                config_paths.append(config)
            else:
                notes.append("%s#/mixins 指向的配置不存在: %s" % (toml, config))
    config_paths.extend(manifest_mixin_configs(zf))

    # 类 -> 列它的配置。一个类可能被多份配置列；缺席判据按**任一份**说可以缺席即可，
    # 但理由里要把那份配置点名——「哪一份说的」是可复核的那一半。
    config_meta = {}
    entry_configs = {}
    for config_path in sorted(set(config_paths)):
        meta = mixin_config_meta(zf, config_path)
        config_meta[config_path] = meta
        if not meta["readable"]:
            notes.append("mixin 配置读不了: " + config_path)
            continue
        entries, problems = mixin_classes(zf, config_path)
        for note in problems:
            notes.append(note)
        for entry, _where in entries:
            entry_configs.setdefault(entry, []).append(config_path)

    class_entries = [n for n in names if n.endswith(".class") and not n.startswith("META-INF/")]
    parsed = {}
    for entry in class_entries:
        try:
            parsed[entry] = cfa.parse(zf.read(entry))
        except Exception as exc:
            notes.append("类读不了: %s（%s）" % (entry, exc))

    for entry, cf in parsed.items():
        cfgs = sorted(entry_configs.get(entry, []))
        optional_cfgs = [c for c in cfgs if config_meta[c].get("required") is False]
        member_absent = bool(optional_cfgs)
        member_absent_reason = ('配置 %s 写了 "required": false（目标类不在就跳过整个配置）'
                                % optional_cfgs[0]) if optional_cfgs else ""
        if cfgs:
            default_require, default_note = config_default_require(config_meta[cfgs[0]])
            default_note = "%s（%s）" % (default_note, cfgs[0])
        else:
            default_require, default_note = 0, "类不在任何 mixin 配置里 → 按上游默认 0"
        if any(a.desc == PSEUDO_ANNOTATION for a in cf.annotations):
            # `@Pseudo` 也是「模组说目标可以不存在」，但主导者这轮只批了 `require=0` 与 `required=false`。
            # 所以这里只留一条观测、不折进 absent——多认一种形态等于替主导者改口径。
            notes.append("%s: 类上有 @Pseudo（目标可以不存在）——这一种没计入 absent，等主导者裁"
                         % entry)

        if any(a.desc == MOD_ANNOTATION for a in cf.annotations):
            units.append(("entrypoint", "%s#@Mod" % entry,
                          "%s: 类级注解 %s" % (entry, MOD_ANNOTATION), False, ""))
        if any(a.desc == EVENT_BUS_SUBSCRIBER for a in cf.annotations):
            units.append(("event", "%s#@Mod.EventBusSubscriber" % entry,
                          "%s: 类级注解 %s" % (entry, EVENT_BUS_SUBSCRIBER), False, ""))
        for field in cf.fields:
            for name in annotation_names(field["annotations"], MEMBER_ANNOTATIONS):
                units.append(("member", "%s#%s%s@%s" % (entry, field["name"], field["desc"], name),
                              "%s: 字段 %s %s 上注解 @%s" % (entry, field["name"], field["desc"], name),
                              member_absent, member_absent_reason))
        for method in cf.methods:
            for name in annotation_names(method["annotations"], MEMBER_ANNOTATIONS):
                units.append(("member", "%s#%s%s@%s" % (entry, method["name"], method["desc"], name),
                              "%s: 方法 %s%s 上注解 @%s" % (entry, method["name"], method["desc"], name),
                              member_absent, member_absent_reason))
            for ann in method["annotations"]:
                if ann.desc not in INJECTION_ANNOTATIONS:
                    continue
                family = INJECTION_ANNOTATIONS[ann.desc]
                if family == "Slice":
                    continue
                require, require_note = injection_require(ann, cf, default_require, default_note)
                absent = require == 0
                absent_reason = ("@%s %s：目标类在、注入点一处都没匹配也合格（fail soft）"
                                 % (family, require_note)) if absent else ""
                if require is None:
                    notes.append("%s#%s%s@%s: 有效 require 读不懂（%s）——这一项不记 absent"
                                 % (entry, method["name"], method["desc"], family, require_note))
                for index in range(at_count(ann)):
                    units.append(("injection",
                                  "%s#%s%s@%s[at%d]" % (entry, method["name"], method["desc"],
                                                        family, index),
                                  "%s: 方法 %s%s 上 @%s（method=%s，%d 个 @At；%s）"
                                  % (entry, method["name"], method["desc"], family,
                                     json.dumps(ann.values.get("method"), ensure_ascii=False),
                                     at_count(ann), require_note),
                                  absent, absent_reason))
            for name in annotation_names(method["annotations"], {EVENT_SUBSCRIBE: "SubscribeEvent"}):
                units.append(("event", "%s#%s%s@SubscribeEvent" % (entry, method["name"], method["desc"]),
                              "%s: 方法 %s%s 上注解 %s" % (entry, method["name"], method["desc"], EVENT_SUBSCRIBE),
                              False, ""))

        for ref in cf.refs:
            if ref.name in REGISTRY_METHOD_NAMES and owner_hint(ref.owner):
                units.append(("registry", "%s#%s%s->%s#%s%s[%d]"
                              % (entry, ref.in_method, ref.method_desc, ref.owner, ref.name,
                                 ref.desc, ref.ordinal),
                              "%s: 方法 %s%s 调用 %s#%s%s（%s，第 %d 处）"
                              % (entry, ref.in_method, ref.method_desc, ref.owner, ref.name,
                                 ref.desc, ref.opcode, ref.ordinal), False, ""))
            elif ref.name in EVENT_REGISTER_NAMES and "event" in ref.owner.lower():
                units.append(("event", "%s#%s%s->%s#%s%s[%d]"
                              % (entry, ref.in_method, ref.method_desc, ref.owner, ref.name,
                                 ref.desc, ref.ordinal),
                              "%s: 方法 %s%s 调用 %s#%s%s（%s，第 %d 处）"
                              % (entry, ref.in_method, ref.method_desc, ref.owner, ref.name,
                                 ref.desc, ref.opcode, ref.ordinal), False, ""))

    for name in names:
        if name.startswith("assets/") or name.startswith("data/") or name == "pack.mcmeta":
            units.append(("resource", "jar!" + name, "jar 条目 " + name, False, ""))

    for entry in names:
        if entry.startswith("META-INF/jars/") and entry.endswith(".jar"):
            try:
                nested = zipfile.ZipFile(io.BytesIO(zf.read(entry)))
            except Exception as exc:
                notes.append("嵌套 jar 读不了: %s（%s）" % (entry, exc))
                continue
            try:
                sub_units, sub_notes = _scan_open_jar(nested, nested.namelist(),
                                                      prefix + "jar!" + entry + "!/")
            finally:
                nested.close()
            units.extend(sub_units)
            notes.extend(sub_notes)

    if prefix:
        units = [(category, prefix + unit, evidence, absent, reason)
                 for category, unit, evidence, absent, reason in units]

    unique = []
    seen = set()
    for category, unit, evidence, absent, reason in units:
        key = (category, unit)
        if key in seen:
            continue
        seen.add(key)
        unique.append(key + (evidence, absent, reason))
    return unique, notes


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--ledger", default=os.environ.get("UNIMUTE_CORPUS_LEDGER"))
    ap.add_argument("--out", default=os.environ.get("UNIMUTE_OUT"))
    ap.add_argument("--only", default="")
    args = ap.parse_args(argv)
    if not args.ledger or not args.out:
        sys.stderr.write("错误: 需要 --ledger 与 --out\n")
        return EXIT_INPUT

    import csv
    with open(args.ledger, encoding="utf-8", newline="") as f:
        rows = list(csv.DictReader(f, delimiter="\t"))
    if args.only:
        rows = [r for r in rows if args.only.lower() in (r.get("filename") or "").lower()]

    out_dir = os.path.join(args.out, "inventory")
    os.makedirs(out_dir, exist_ok=True)
    declared_path = os.path.join(out_dir, "declared.tsv")
    notes_path = os.path.join(out_dir, "notes.txt")
    totals = {}
    with open(declared_path, "w", encoding="utf-8", newline="") as out, \
            open(notes_path, "w", encoding="utf-8") as notes_out:
        writer = csv.writer(out, delimiter="\t", lineterminator="\n")
        writer.writerow(["artifact", "category", "unit", "evidence",
                         "absent", "absent_reason"])
        for row in rows:
            name = row["filename"]
            path = (row.get("local_path") or "").replace("\\", "/")
            if not os.path.isfile(path):
                notes_out.write("%s\tmissing\n" % name)
                continue
            units, notes = scan_jar(path, name)
            for category, unit, evidence, absent, reason in units:
                writer.writerow([name, category, unit, evidence,
                                 "yes" if absent else "no", reason])
                totals[category] = totals.get(category, 0) + 1
            for note in notes:
                notes_out.write("%s\t%s\n" % (name, note))
            per = {}
            absent_per = {}
            for category, _unit, _evidence, absent, _reason in units:
                per[category] = per.get(category, 0) + 1
                if absent:
                    absent_per[category] = absent_per.get(category, 0) + 1
            print("%-58s %s absent %s" % (
                name, " ".join("%s=%d" % kv for kv in sorted(per.items())),
                " ".join("%s=%d" % kv for kv in sorted(absent_per.items())) or "-"))

    print("declared " + " ".join("%s=%d" % kv for kv in sorted(totals.items())))
    print("declared.tsv=" + declared_path)
    print("notes=" + notes_path)
    return EXIT_OK


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
