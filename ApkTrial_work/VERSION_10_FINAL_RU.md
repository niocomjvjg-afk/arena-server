# ApkTrial Version 10 FINAL

Дата: 2026-12-17

## База

- Основной базой взят архив **Stage 8** (`ApkTrial-stage-8-project-analyzer-2026-12-16.zip`).
- Архив **Version 10** (`ApkTrial-version-10-offline-resource-maven-pipeline-2026-12-17.zip`) в рабочей папке отсутствовал. Его изменения (`AndroidResourceCompiler`, `OfflineMavenResolver`) реализованы заново и включены в этот проект.
- Stage 9 (`compileJavaSourcesToDex`) восстановлен внутри `LocalBuildEngine.kt` на базе существующих `LocalPipeline` и `ToolchainStore`.
- Существующие экраны, настройки, AI-помощник, импорт APK, облачная сборка и toolchain не удалены.

## Что реализовано

### 1. Java → DEX (Stage 9)
`LocalBuildEngine.compileJavaSourcesToDex(context, projectDirectory, outputDirectory, minApi, log)`:
- проверяет проект через `ProjectAnalyzer`;
- принимает только Java-only проект;
- отклоняет Kotlin, mixed, Compose, Maven/JAR/AAR-зависимости и неподдерживаемые функции;
- проверяет `android.jar`, `d8.jar`, `ecj.dex`;
- безопасно находит `.java` (без выхода за корень, без `build`, `.git`, скрытых папок);
- компилирует через ECJ (`-1.7`, Java 7 — выше не заявлено);
- собирает DEX через D8;
- проверяет сигнатуру `dex\n035..039\0` и поддерживает multidex;
- публикует результат атомарно, старая сборка сохраняется при ошибке;
- удаляет временные файлы.

### 2. Kotlin Compiler 1.9.0
`KotlinSourceCompiler.kt`:
- проверяет совместимость Kotlin 1.9.0 ↔ Compose 1.5.1 ↔ AGP 8.2.0 ↔ Gradle 8.5 ↔ API 34;
- принимает только DEX-архивы (`classes.dex` внутри ZIP), сырые JVM JAR отклоняются с явной ошибкой;
- загружает compiler, stdlib, script-runtime, reflect, daemon, trove4j, coroutines, annotations одним `DexClassLoader`;
- вызывает `K2JVMCompiler.exec(PrintStream, String[])`;
- stdlib для classpath компилятора берётся из исходного JVM JAR (его читает JavaFileManager), а код самого компилятора — из DEX;
- ошибки компилятора возвращаются как есть, фиктивного SUCCESS нет.

### 3. Compose Compiler 1.5.1
- проверяется версия (`1.5.1` для Kotlin `1.9.0`);
- проверяется наличие plugin descriptor в архиве;
- плагин передаётся через `-Xplugin=...`;
- требуется `androidx.compose.runtime` в offline Maven repository;
- ограничение ART: K2JVMCompiler загружает плагин через `URLClassLoader` (.class). DEX-плагин может не загрузиться без встроенной регистрации плагина в compiler classloader. Это не проверено на устройстве и не скрывается.

### 4. Offline Maven Resolver
`OfflineMavenResolver.kt`:
- структура `group/artifact/version/artifact-version.pom|jar|aar`;
- parent POM, свойства, dependencyManagement;
- BOM (`platform(...)` + import scope);
- транзитивные зависимости, exclusions, scopes;
- конфликты версий (nearest-wins) с предупреждением;
- AAR: `classes.jar`, `res/`, `assets/`, `jni/<abi>/`, `AndroidManifest.xml`, `R.txt`, `libs/*.jar`;
- SHA-256 артефакта и проверка sidecar `.sha256`;
- отсутствующий POM/артефакт — ошибка;
- сеть не используется.

### 5. Android Resource Compiler
`AndroidResourceCompiler.kt`:
- реальный `aapt2 compile --dir <res> -o <zip>` для каждого каталога ресурсов;
- реальный `aapt2 link` с `-I android-34.jar`, `--manifest`, `--java`, `--custom-package`, min/target SDK, `-A` для assets;
- несколько resource/asset каталогов;
- проверка результата: ZIP, `AndroidManifest.xml`, `resources.arsc`, наличие `R.java`;
- реальный код возврата и вывод инструмента в ошибке.

### 6. Единый конвейер APK
`LocalApkBuilder.kt` — 11 этапов:
1. Анализ проекта
2. Разрешение зависимостей
3. Kotlin
4. Compose
5. Java (ECJ, только `.java`)
6. Android Resources (AAPT2)
7. DEX (D8 получает только `.class`, включая `R.class`)
8. APK assembly
9. Выравнивание ZIP
10. Подписание (apksig, v1 для minSdk<24, v2)
11. Проверка результата (структура, DEX magic, multidex, выравнивание, подпись через `ApkVerifier`)

### 7. Подпись
- Встроенный debug-ключ: `assets/signing/debug.p12` (PKCS12, alias `apktrial`, пароль `apktrial`).
- Пользовательский ключ: `filesDir/signing/custom.p12` + `custom.p12.password`.

### 8. Интерфейс
- Дизайн сохранён.
- В панели сборки показываются 11 реальных этапов со статусами: ожидание, выполнение, готово, пропущено, ошибка.
- Прогресс берётся из номера этапа, а не из выдуманных процентов.
- Ошибка содержит название этапа и реальный текст ошибки.

## Проверка в этой среде

- JDK 17, Gradle 8.5, Android SDK 34, build-tools 34.0.0.
- `gradle assembleDebug` — см. `TEST_RESULTS_RU.md`.
- Host-тесты (JVM) — см. `TEST_RESULTS_RU.md`.
- Реальное ARM64-устройство отсутствует: запуск AAPT2, ECJ, D8, Kotlin Compiler, Compose plugin и apksig внутри ART не проверялся.

## Обновление 2026-12-17 (Java 17, локальные AAR, слияние манифестов)

- ECJ обновлён с 4.3.1 до **3.39.0** (DEX: `ecj.dex`, версия toolchain 5). Поддерживается синтаксис до Java 22.
- `LocalPipeline.compileJava` компилирует исходники как **Java 17 -> байткод target 8** (`--source 17 --target 1.8`, stripped `android.jar` без `java/` и `javax/`), который принимает D8 и desugar. Если на Runtime нет JDK system modules, выполняется явный fallback на Java 8 с сообщением в лог.
- Поддержаны **локальные AAR** проекта (`libs/*.aar`, `libs/*/*.aar`): `classes.jar`, `libs/*.jar`, `res/`, `assets/`, `jni/<abi>/`, `AndroidManifest.xml`, `R.txt`.
- Добавлен `ManifestMerger`: слияние `uses-permission`, `uses-feature` и компонентов `<application>` из манифестов AAR с переписыванием `.Name` в полное имя пакета библиотеки.
- `collectSources` собирает `.java` и `.kt` из любых каталогов исходников проекта (включая `src/main/kotlin` и custom sourceSets), кроме `build`, `.git`, скрытых и `node_modules`.
- Проверено на host: ECJ 3.39.0 компилирует `record`, `var`, lambda, switch-expression в байткод major 52.
