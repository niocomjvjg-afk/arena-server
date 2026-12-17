# Результаты тестов ApkTrial Version 10.1 (обновление 2026-12-17)

Среда: Linux x86_64, JDK 17, Kotlin 1.9.0 (`kotlinc`), Gradle 8.5, AGP 8.2.0, Android SDK 34, build-tools 34.0.0.
Физическое Android ARM64-устройство: **отсутствует**.

## 1. Host JVM-тесты (`bash tests/run_host_tests.sh`)

Результат: **29 из 29 пройдено, 0 ошибок.**

Базовые 23 проверки (ProjectAnalyzer, OfflineMavenResolver, ApkValidator, фикстуры kotlin-only / kotlin-java / compose / androidx) плюс новые:

| № | Тест | Результат |
|---|---|---|
| 24 | Проект без `build.gradle` и `gradlew`: распознан по `AndroidManifest.xml` | PASS |
| 25 | Multi-module `app` + `lib`: application и library модули найдены | PASS |
| 26 | Исходники `src/test` исключены из компиляции (Java=2, только main) | PASS |
| 27 | Version catalog `gradle/libs.versions.toml`: AGP 8.2.0, Kotlin 1.9.0, SDK 34/24/34 | PASS |
| 28 | `libs.bundles.networking`, `libs.core`, `libs.gson` -> Maven-координаты | PASS |
| 29 | Library-модуль и version catalog не считаются неподдерживаемыми | PASS |

## 2. Host end-to-end сборка APK (`bash tests/run_pipeline_host_test.sh`)

Результат: **16 из 16 пройдено, 0 ошибок.**
Собран реальный APK из фикстуры `tests/fixtures/multimodule-catalog`:

- AAPT2 compile/link: ресурсы `app` и `lib`, assets, `R.java`, merged manifest с `uses-permission` библиотеки.
- ECJ 3.39: Java 17 (`record`, `sealed`, `switch`-выражение, `var`, pattern `instanceof`, lambda) -> `.class` major 52, с `R.class` на classpath и **встроенным** `java-17-system.zip` в роли JDK system modules (`--system`).
- D8 8.2.2: `classes.dex` (min-api 24, `--release`).
- ApkZip: `resources.arsc` выровнен на 4 байта, `.so` — на 16384.
- Подпись: apksig (debug key из `assets/signing/debug.p12`), проверка `ApkVerifier` и `apksigner verify` — PASS.
- `aapt2 dump badging`: package `com.example.multi`, activity `MainActivity`, permission `android.permission.INTERNET`.
- `aapt2 dump resources`: объединены `string/app_name` (app) и `string/lib_name` (library).
- `assets/lib_asset.txt` из library-модуля попал в APK.
- Тестовый исходник `src/test/.../MainActivityTest.java` в сборку не попал.

APK теста: `/tmp/apktrial-pipeline-test/multi-java17-local.apk` (в репозиторий не входит, пересобирается скриптом).

## 3. Сборка самого ApkTrial

- `gradle --no-daemon assembleDebug` — результат в `BUILD_REPORT_RU.md` и `APK_SHA256.txt`.
- Подпись `app-debug.apk` проверена `apksigner verify`.

## 4. Матрица сценариев

| № | Сценарий | Статус в этой среде |
|---|---|---|
| 1 | Java-only проект | Host: анализ PASS; реальный APK через ECJ 3.39 Java 17 -> AAPT2 -> D8 -> apksig PASS (host-версии инструментов). На ARM64 не запускалось. |
| 2 | Kotlin-only проект | Host: анализ PASS. Kotlin Compiler DEX на ART не проверен (нет DEX-версии компилятора и ARM64). |
| 3 | Kotlin + Java | Host: анализ MIXED PASS. Полная сборка на устройстве не проверена. |
| 4 | Kotlin + Compose | Host: анализ Compose 1.5.1 PASS. Запуск plugin на ART не проверен. |
| 5 | Проект с AndroidX | Host: анализ + Maven resolver PASS. Реальные AndroidX AAR должны быть разложены в `filesDir/maven-repo`. |
| 6 | Транзитивные Maven-зависимости | Host: PASS (синтетический offline repo). |
| 7 | Несколько ресурсов и library-модуль | Host: PASS (реальный AAPT2, app + lib res/assets). На ARM64 AAPT2 не проверялся. |
| 8 | Multidex | Логика D8/валидации classes2.dex реализована; на устройстве не проверялась. |
| 9 | Повреждённый ZIP | Host: PASS. |
| 10 | Отсутствующие зависимости | Host: PASS. |
| 11 | Повреждённый toolchain | Логика `ToolchainStore.ensureInstalled` сохранена, версия manifest 6. Unit-тест без Android Context не выполнялся. |
| 12 | Сборка APK и проверка подписи | Host: PASS (16/16, см. раздел 2); сборка ApkTrial и `apksigner verify` — см. `BUILD_REPORT_RU.md`. |
| 13 | Проект без Gradle/gradlew | Host: анализ PASS. |
| 14 | Multi-module `app` + library, version catalog | Host: анализ и реальная сборка APK PASS. |

## 5. Что не проверено

- Запуск `aapt2`, `ecj.dex`, `d8.jar`, `apksig.dex` внутри Android Runtime на ARM64.
- Загрузка `java-17-system.zip` (`--system`) и `jrt-fs` provider на ART (API 26+).
- Запуск Kotlin Compiler 1.9.0 и Compose Compiler 1.5.1 на ART.
- Установка и запуск собранных APK на устройстве.
