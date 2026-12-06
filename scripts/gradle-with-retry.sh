#!/usr/bin/env bash
# 跑一次 gradle，只在**依赖解析 / 网络**失败上重试；编译错一次就停，不重试。
#
# 为什么需要它：2026-12-04 那一发 `Compile and static check` 的失败原文是
#
#   > Could not resolve org.junit:junit-bom:6.1.3.
#     > Could not GET 'https://repo.maven.apache.org/maven2/org/junit/junit-bom/6.1.3/junit-bom-6.1.3.pom'.
#       > Received status code 429 from server: Too Many Requests
#
# 429 不是判据、不是制品、不是代码——是我们同一分钟内多个 run 一起打 Maven Central 打出来的。
# 把它原样记成「编译红」，报表上就分不出「我们写错了」和「上游让我们慢点」。
#
# 三种结局（与项目口径一致，一种都不许静默）：
#   做了        `GRADLE ok attempts=N exit=0`
#   不能做      `GRADLE failed attempts=N exit=<gradle 的码> reason=not-resolve`（编译错，立刻停）
#   做了一部分  `CI_INPUTS_FAILED kind=resolve-429 attempts=N …`（重试到上限仍是解析失败，退出 3）
#
# 退出码：0 = gradle 成功；3 = 重试到上限仍在依赖解析上失败（`kind=resolve-429` /
# `kind=resolve-network`）；其它 = gradle 自己的退出码，原样透出（编译错不吞）。
#
# 重试参数：`UNIMUTE_GRADLE_ATTEMPTS`（默认 3）、`UNIMUTE_GRADLE_BACKOFF`（默认 30 秒）。
set -uo pipefail

if [ "$#" -eq 0 ]; then
  echo "用法: gradle-with-retry.sh <gradle 参数…>（例如 --no-daemon --max-workers=2 compileJava）" >&2
  exit 2
fi

attempts=${UNIMUTE_GRADLE_ATTEMPTS:-3}
backoff=${UNIMUTE_GRADLE_BACKOFF:-30}
mkdir -p build
attempt=1
while :; do
  log="build/gradle-attempt-${attempt}.log"
  echo "GRADLE_ATTEMPT n=${attempt} of=${attempts} log=${log}"
  # 这两条是 Gradle 自己的 HTTP 重试旋钮（429/连接中断时按指数退避再试），
  # 外层循环管的是「整次解析还是失败」这一档；两层都要，只有一层时第一次 429 就整个作业红了。
  ./gradlew --no-daemon \
    -Dorg.gradle.internal.repository.max.tentatives=5 \
    -Dorg.gradle.internal.repository.initial.backoff=2000 \
    "$@" 2>&1 | tee "$log"
  code=${PIPESTATUS[0]}
  if [ "$code" -eq 0 ]; then
    echo "GRADLE ok attempts=${attempt} exit=0"
    exit 0
  fi

  # 只有这些形态才算「依赖解析/网络」：429、连接被重置、读超时、TLS 握手、连不上。
  # `Could not find` 是坐标不存在（真错），不在这一档里——那种重试三次还是同一个错。
  if ! grep -qE 'status code 429|Too Many Requests|Could not GET|Connection reset|Read timed out|Remote host terminated|Connect timed out|SSL handshake' "$log"; then
    echo "GRADLE failed attempts=${attempt} exit=${code} reason=not-resolve log=${log}"
    exit "$code"
  fi

  kind=resolve-network
  if grep -qE 'status code 429|Too Many Requests' "$log"; then
    kind=resolve-429
  fi

  if [ "$attempt" -ge "$attempts" ]; then
    echo "CI_INPUTS_FAILED kind=${kind} attempts=${attempt} exit=${code} log=${log} —— 本发红在依赖解析（Maven 429/网络），不是判据"
    echo "::error::CI_INPUTS_FAILED kind=${kind} —— 本发红在依赖解析（Maven 429/网络），不是判据；原文见 ${log}"
    exit 3
  fi

  echo "CI_INPUTS_FAILED kind=${kind} attempt=${attempt} retrying-in=${backoff}s log=${log}"
  attempt=$((attempt + 1))
  sleep "$backoff"
done
