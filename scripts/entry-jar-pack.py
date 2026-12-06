#!/usr/bin/env python
"""把入口 jar 从 stage 目录打成最终产物，并对**落盘后的那一份**自证。

为什么单独成文件：打包这一步以前写在 `entry-jar.sh` 的 heredoc 里，于是「改名失败」与「核对对象」
都没法单独验。这里把三件事收在一处，且都不许静默：

1. `os.replace(tmp, out)` 失败必须抛出去（Windows 上目标 jar 被一个在跑的游戏 JVM 占着就会
   `PermissionError`；吞掉它的后果是「脚本说打好了、盘上还是上一次的旧 jar」）；
2. 落盘之后按 **最终路径** 重新打开一次，核对条目数与大小——核的对象只能是最终产物，
   任何中间态（`.tmp`）被核对过等于没核对；
3. 打印 `ENTRY_JAR_SHA256=<hex>` 供调用方与随后的依赖核对对齐：核对器验的就是这个字节。

用法：python scripts/entry-jar-pack.py --stage <目录> --out <jar>
退出码：0 成功；2 参数错；3 打包或落盘失败；4 落盘后的自证不一致。
"""
import argparse
import hashlib
import os
import sys
import zipfile

def manifest_for(version, mc_version):
    """manifest 里的版本只有一个来源：调用方从 `build.gradle` 的 `version = '…'` 解析出来的那一个。

    `Implementation-Version` 是 `Class#getPackage().getImplementationVersion()` 的回答，也是玩家在窗口
    标题上看到的那串——两处各写一份，迟早会出现「标题说 beta1、产物自证说 0.1.0」。
    """
    return (
        "Manifest-Version: 1.0\r\n"
        "Main-Class: dev.unimute.boot.UnimuteEntry\r\n"
        "Implementation-Title: unimute\r\n"
        "Implementation-Version: %s\r\n"
        "Unimute-Loader: unimute\r\n"
        "Unimute-Minecraft-Version: %s\r\n"
        "\r\n"
    ) % (version, mc_version)


def shim_json_for(version, mc_version):
    return '{"loader":"unimute","version":"%s","mc_version":"%s"}\n' % (version, mc_version)


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--stage", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--mc-version", required=True)
    options = parser.parse_args()

    stage, out = options.stage, options.out
    version, mc_version = options.version, options.mc_version
    if not os.path.isdir(stage):
        print("stage 目录不存在：%s" % stage, file=sys.stderr)
        return 2

    entries = sorted(
        os.path.relpath(os.path.join(root, name), stage).replace(os.sep, "/")
        for root, _, names in os.walk(stage)
        for name in names
    )
    entries = [entry for entry in entries if entry != "META-INF/MANIFEST.MF"]

    tmp = out + ".tmp"
    try:
        with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as jar:
            jar.writestr("META-INF/MANIFEST.MF", manifest_for(version, mc_version))
            jar.writestr("META-INF/unimute-shim.json", shim_json_for(version, mc_version))
            for entry in entries:
                jar.write(os.path.join(stage, entry), entry)
        tmp_size = os.path.getsize(tmp)
    except OSError as broken:
        print("打临时 jar 失败：%s（%s）" % (tmp, broken), file=sys.stderr)
        return 3

    # 改名失败不许吞：Windows 上目标被占用就是这个形态，吞掉之后盘上留着旧 jar，
    # 而脚本后面每一步都还以为「刚打好了一份新的」。
    try:
        os.replace(tmp, out)
    except OSError as blocked:
        print("落盘失败：%s（%s）。目标 jar 可能正被一个在跑的进程占着；"
              "此时盘上的还是旧产物，本次打包不算成功。" % (out, blocked), file=sys.stderr)
        return 3

    # 自证：按最终路径重新打开，条目数与大小都要对得上，否则这次「打包」没有发生。
    try:
        with zipfile.ZipFile(out) as jar:
            written = len(jar.namelist())
        disk_size = os.path.getsize(out)
    except OSError as unreadable:
        print("落盘后的 jar 读不出来：%s（%s）" % (out, unreadable), file=sys.stderr)
        return 4
    if written != len(entries) + 2 or disk_size != tmp_size:
        print("落盘后自证不一致：%s 条目=%d（应为 %d）、大小=%d（应为 %d）"
              % (out, written, len(entries) + 2, disk_size, tmp_size), file=sys.stderr)
        return 4

    print("entry jar: %s (%d 字节, %d 个条目)" % (out, disk_size, written))
    print("ENTRY_JAR_SHA256=%s" % sha256_of(out))
    return 0


if __name__ == "__main__":
    sys.exit(main())
