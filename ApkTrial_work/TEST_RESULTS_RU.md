# Результаты тестов ApkTrial Version 10 FINAL

Дата: 2026-12-17
Среда: Linux x86_64, JDK 17 (Temurin), Kotlin 1.9.0 (`kotlinc`), Gradle 8.5, Android SDK 34, build-tools 34.0.0.
Физическое Android ARM64-устройство: **отсутствует**.

## 1. Host JVM-тесты (реально выполнены)

Команда: `bash tests/run_host_tests.sh`
Результат: **23 из 23 пройдено, 0 ошибок.**

| № | Тест | Результат |
|---|---|---|
| 1 | Java-only проект: `ProjectAnalyzer` | PASS |
| 2 | Java-only compile subset | PASS |
| 3 | Kotlin-only проект: язык KOTLIN, не Java subset | PASS |
| 4 | Kotlin + Java: язык MIXED | PASS |
| 5 | Kotlin + Compose: Compose и compiler 1.5.1 | PASS |
| 6 | AndroidX: зависимость `androidx.core:core:1.12.0` найдена | PASS |
| 7 | Maven BOM `platform(...)` задаёт версию | PASS |
| 8 | Транзитивная зависимость | PASS |
| 9 | AAR: `classes.jar` в classpath | PASS |
| 10 | AAR: `res/`, `assets/`, `jni/arm64-v8a` извлечены | PASS |
| 11 | AAR: `AndroidManifest.xml`, `R.txt` прочитаны | PASS |
| 12 | SHA-256 артефакта записан | PASS |
| 13 | Конфликт версий обнаружен | PASS |
| 14 | Exclusions работают | PASS |
| 15 | Scope `test` пропущен | PASS |
| 16 | Отсутствующая зависимость — ошибка | PASS |
| 17 | Несовпадение `.sha256` — ошибка | PASS |
| 18 | Валидный APK: структура, DEX magic, выравнивание | PASS |
| 19 | `resources.arsc` выровнен на 4 байта | PASS |
| 20 | Смещённый `resources.arsc` отклонён | PASS |
| 21 | Неверный DEX magic отклонён | PASS |
| 22 | Повреждённый ZIP отклонён | PASS |
| 23 | Фикстуры kotlin-only / kotlin-java / compose / androidx | PASS |

## 2. Сборка самого ApkTrial (Gradle 8.5 + AGP 8.2.0 + Kotlin 1.9.0 + Compose 1.5.1 + API 34)

- Компиляция Kotlin (`:app:compileDebugKotlin`) прошла без ошибок.
- Итог `gradle assembleDebug`: см. `BUILD_REPORT_RU.md` и файл `APK_SHA256.txt`.

## 3. Матрица тестов из задания

| № | Сценарий | Статус в этой среде |
|---|---|---|
| 1 | Java-only проект | Host: анализ и Maven/APK-компоненты PASS. Полный ECJ→D8 на устройстве не запускался (нет ARM64). |
| 2 | Kotlin-only проект | Host: анализ PASS. Kotlin Compiler DEX на ART не проверен (нет DEX-версии и устройства). |
| 3 | Kotlin + Java | Host: анализ MIXED PASS. Полная сборка на устройстве не проверена. |
| 4 | Kotlin + Compose | Host: анализ Compose 1.5.1 PASS. Запуск plugin на ART не проверен. |
| 5 | Проект с AndroidX | Host: анализ + Maven resolver PASS. Реальные AndroidX AAR в `maven-repo` не поставлены в этой сборке (только исходные кандидаты). |
| 6 | Транзитивные Maven-зависимости | Host: PASS (синтетический offline repo). |
| 7 | Несколько ресурсов | AAPT2 compile/link реализован; запуск ARM64 AAPT2 не проверен. |
| 8 | Multidex | Логика D8/валидации classes2.dex реализована; на устройстве не проверена. |
| 9 | Повреждённый ZIP | Host: PASS. |
| 10 | Отсутствующие зависимости | Host: PASS. |
| 11 | Повреждённый toolchain | Логика `ToolchainStore.ensureInstalled` сохранена и вызывается перед сборкой; unit-тест без Android Context не выполнялся. |
| 12 | Сборка APK и проверка подписи | Сборка APK самого ApkTrial и проверка подписи через `apksigner` — см. `BUILD_REPORT_RU.md`. |

## 4. Что не проверено

- Запуск `aapt2`, `ecj.dex`, `d8.jar`, `apksig.dex` внутри Android Runtime на ARM64.
- Запуск Kotlin Compiler 1.9.0 и Compose Compiler 1.5.1 на ART.
- Установка и запуск собранного APK ApkTrial на устройстве.
- Сборка тестовых APK проектов №1–8 на реальном устройстве.
