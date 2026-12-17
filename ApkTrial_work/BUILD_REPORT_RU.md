# Отчёт о сборке APK ApkTrial Version 10.1 (обновление 2026-12-17)

Среда: Linux x86_64, JDK 17, Gradle 8.5, AGP 8.2.0, Kotlin 1.9.0, Compose Compiler 1.5.1, Android SDK 34, build-tools 34.0.0.

## Результат

- Команда: `gradle --no-daemon assembleDebug`
- Итог: **BUILD SUCCESSFUL in 8m 55s**
- APK: `app/build/outputs/apk/debug/app-debug.apk` (копия: `ApkTrial-debug.apk`)
- Размер: **127 360 985 байт** (около 121,5 МиБ; увеличился из-за `java-17-system.zip` и `jrt-fs`)
- SHA-256 APK: `2e2fb7161cb65470a0755bd568d7c4d4892b30ed6f9835e6a765c89e16957242` (см. `APK_SHA256.txt`)

## Проверка APK

- `apksigner verify --verbose` — **Verifies**, схема v2 подтверждена.
- В APK присутствуют: `AndroidManifest.xml`, `resources.arsc`, `classes.dex` … `classes8.dex`, `lib/arm64-v8a/libaapt2.so`, `assets/toolchain/*` (включая новый `java-17-system.zip`), `assets/offline-artifacts/*`, `assets/signing/debug.p12`.
- `META-INF/services/java.nio.file.spi.FileSystemProvider` содержит `jdk.internal.jrtfs.JrtFileSystemProvider`.
- Класс `JrtFileSystemProvider` присутствует в одном из DEX-файлов APK.
- `assets/toolchain/TOOLCHAIN_MANIFEST.json` — версия 6, 7 файлов с размерами и SHA-256.

## Изменения, вошедшие в сборку

- AAPT2 Resources перенесён до Kotlin/Java: `R.java` компилируется ECJ и доступен исходникам приложения.
- Java 17 на устройстве: `java-17-system.zip` (минимальный JDK 17 `java.base`) + `jrt-fs.jar` в APK + `--system` в ECJ; fallback Java 8 на API 24–25.
- Гибкие структуры: без gradle/gradlew, произвольные модули, multi-module app + library, version catalogs, custom sourceSets, исключение тестов, локальные AAR/JAR, слияние манифестов, проект без res.
- `ToolchainStore.VERSION = 6`.

## Ограничения

- Установка APK и запуск на ARM64-устройстве не выполнялись.
- Запуск `aapt2`, `ecj.dex`, `d8.jar`, `apksig.dex`, `java-17-system.zip`/`jrt-fs` внутри ART не проверялся.
- Kotlin/Compose на устройстве требуют DEX-версий Kotlin Compiler 1.9.0 и Compose Compiler 1.5.1.
