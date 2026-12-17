#!/usr/bin/env bash
# Host JVM tests for ApkTrial pure-Kotlin components.
# Requires JAVA_HOME (JDK 17) and kotlinc 1.9.0 in PATH.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-/tmp/apktrial-host-tests}"
JAR="${2:-/tmp/apktrial-host-test.jar}"
cd "$ROOT"
kotlinc \
  app/src/main/java/com/apktrial/app/data/toolchain/OfflineMavenResolver.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/AndroidResourceCompiler.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/ProjectAnalyzer.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/NativeBuildSupport.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/ApkValidator.kt \
  tests/host/HostTests.kt \
  -include-runtime -d "$JAR"
java -jar "$JAR" "$OUT" "$ROOT"
