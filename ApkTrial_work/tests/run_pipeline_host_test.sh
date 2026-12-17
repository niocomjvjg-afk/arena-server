#!/usr/bin/env bash
# Host end-to-end APK pipeline test: ECJ 3.39 Java 17 -> AAPT2 -> D8 -> ApkZip -> apksig.
# Requires JDK 17, kotlinc 1.9.0, Linux aapt2 and apksigner (Android build-tools 34.0.0).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${1:-/tmp/apktrial-pipeline-test}"
JAR="/tmp/apktrial-pipeline-test.jar"
BUILD_TOOLS="${BUILD_TOOLS:-/tmp/android-sdk/build-tools/34.0.0}"
cd "$ROOT"
kotlinc \
  app/src/main/java/com/apktrial/app/data/ApkZip.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/OfflineMavenResolver.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/AndroidResourceCompiler.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/ProjectAnalyzer.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/NativeBuildSupport.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/ApkValidator.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/ManifestMerger.kt \
  app/src/main/java/com/apktrial/app/data/toolchain/LocalPipeline.kt \
  tests/host/BuildPipelineHostTest.kt \
  -include-runtime -d "$JAR"
java -jar "$JAR" "$ROOT" "$WORK" "$BUILD_TOOLS/lib/apksigner.jar" "$BUILD_TOOLS/aapt2" "$BUILD_TOOLS/apksigner"
