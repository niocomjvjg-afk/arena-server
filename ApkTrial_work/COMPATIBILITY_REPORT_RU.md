# Отчёт о совместимости ApkTrial Version 10.1 (обновление 2026-12-17)

## Целевые версии проекта

| Компонент | Версия | Проверка |
|---|---|---|
| Kotlin | 1.9.0 | `KotlinSourceCompiler.KOTLIN_VERSION`; JVM JAR компилятора и stdlib 1.9.0 в assets |
| Compose Compiler | 1.5.1 | Официальная совместимость с Kotlin 1.9.0; `compiler-1.5.1.jar` в assets |
| Compose Compiler 1.5.15 | не используется | Рассчитан на Kotlin 1.9.25; хранится отдельно как кандидат |
| Gradle | 8.5 | `gradle-wrapper.properties` |
| AGP | 8.2.0 | `build.gradle` |
| compileSdk / targetSdk | 34 | `app/build.gradle`, `android-34.jar` |
| minSdk | 24 | `app/build.gradle` |

## Встроенный toolchain (`filesDir/toolchain`, версия 6)

| Файл | Формат | Примечание |
|---|---|---|
| `aapt2` (`jniLibs/arm64-v8a/libaapt2.so`) | ELF ARM64 | Реальный бинарник; запуск только на ARM64 Android |
| `ecj.dex` | DEX | ECJ 3.39.0, синтаксис Java до 22 включительно; SHA-256 `b2e61bea17f545f130657bffec905d8d76f4b92d9f65bbeda426ac2c5e5af557` |
| `d8.jar` | ZIP с `classes.dex` | D8 через DexClassLoader, multidex |
| `apksig.dex` | DEX | Подпись v1/v2/v3 и ApkVerifier |
| `smali.dex`, `baksmali.dex` | DEX | Декомпиляция/сборка smali |
| `android-34.jar` | JVM JAR (classpath) | API 34 для ECJ и AAPT2 link |
| `java-17-system.zip` | ZIP (6 780 097 байт) | Минимальный JDK 17 `java.base`: `lib/modules` (jimage, 20 МБ) + `lib/jrt-fs.jar` + `release`. SHA-256 `b6c3ffc8a9797814379e87d80a39c659154a153d03d42ee822acf26e68f66901` |

`TOOLCHAIN_MANIFEST.json` — версия 6. `ToolchainStore.ensureInstalled` проверяет размер и SHA-256 и переустанавливает повреждённый набор. `java-17-system.zip` распаковывается в `filesDir/toolchain/jdk-17-min`.

`app/libs/jrt-fs.jar` (108 КБ) входит в APK приложения: это JRT filesystem provider, который ECJ вызывает для чтения `lib/modules`. Файл нужен только для `--system` (Java 17); на API 26+ используется `java.nio.file`, на API 24–25 выполняется fallback Java 8.

## Java 17 и современные версии Java

- Компилятор: ECJ 3.39.0 (DEX, `ecj.dex`).
- Режим по умолчанию: `-source 17 -target 1.8 --system <jdk-17-min> -classpath <android-34-stripped-v2.jar + зависимости>`.
- `android-34-stripped-v2.jar` создаётся автоматически: копия `android-34.jar` без `java/`, `javax/crypto/`, `javax/net/`, `javax/security/` и `module-info.class`. Остальные `javax.*` (например `javax.xml`) берутся из android.jar.
- Байткод target 8 (major 52) принимает D8; records, sealed, switch expressions, `var`, pattern `instanceof`, lambdas проверены на host (`class major 52`), затем реально собраны D8 в DEX.
- Если system modules недоступны (например Android 7 / API 24–25 или отсутствует provider), выполняется явный fallback `-1.8 -bootclasspath android.jar` с записью в лог. Java 17 тогда недоступен, сборка не скрывает это.
- На host реальный APK из Java 17-исходников собран и проверен (16/16 тестов).

## Поддерживаемые структуры проектов

- Корень проекта = `src/main`, модуль `app`, модуль с другим именем (`mobile`, `android`, ...) или единственная вложенная папка.
- Проект **без Gradle/gradlew**: только `AndroidManifest.xml` + исходники + ресурсы (minSdk/targetSdk читаются из `<uses-sdk>`).
- **Multi-module**: application-модуль + Android library-модули. Исходники, `res`, `assets`, `jniLibs`, локальные JAR/AAR и манифесты library-модулей объединяются в один APK. `project(':lib')` не требует Maven-артефакта.
- Groovy DSL и Kotlin DSL (`build.gradle` / `build.gradle.kts`), `settings.gradle` / `.kts`.
- **Version catalog** `gradle/libs.versions.toml`: `[versions]`, `[libraries]` (строка или таблица с `module`/`group`/`name`/`version.ref`/`version`), `[bundles]`, `[plugins]`. Работают `libs.versions.xxx.get()`, `implementation(libs.alias)`, `implementation(libs.bundles.xxx)`, `platform(libs.bom)`, `alias(libs.plugins.android.application)`.
- Зависимости: string notation, map notation (`group: 'g', name: 'n', version: 'v'`), `platform("...")`, версии из `gradle.properties`, `ext {}`, `def/val`. `testImplementation`/`androidTestImplementation` и `project(...)` пропускаются.
- Исходники: любые `.java`/`.kt` в модулях и `src/<sourceSet>/java|kotlin`; sourceSets `test*`, `androidTest*`, `*Test`, `buildSrc`, `gradle`, `build` исключаются.
- Ресурсы, assets, jniLibs, манифесты: `src/main`, `src/debug`, `src/release` и custom sourceSets (кроме test).
- Проект без `res`: создаётся пустой `<resources/>`, чтобы AAPT2 всё равно сделал `resources.arsc` и `R.java`.
- Локальные JAR (`libs/*.jar`, `fileTree`) и локальные AAR (`libs/*.aar`): распаковка `classes.jar`, `libs/*.jar`, `res`, `assets`, `jni`, `AndroidManifest.xml`, `R.txt`.
- Слияние манифестов: `uses-permission`, `uses-feature`, компоненты `<application>` из library-модулей и AAR, относительные имена `.Name` -> полное имя пакета библиотеки; подстановка `${applicationId}` / `${namespace}`.
- AAPT2 link с `--auto-add-overlay` для нескольких resource-каталогов.

## Порядок этапов конвейера APK? (LocalApkBuilder)

1. Анализ проекта
2. Разрешение зависимостей (offline Maven + локальные AAR)
3. Android Resources (AAPT2 compile/link -> `R.java` -> ECJ `R.class`) — **до Java/Kotlin**, чтобы исходники видели `R`
4. Kotlin
5. Compose
6. Java (ECJ, `.java` с `R.class` и Kotlin `.class` на classpath)
7. DEX (D8: `.class` -> `classes*.dex`)
8. APK assembly
9. Выравнивание ZIP (`resources.arsc` 4, `.so` 16384)
10. Подпись (apksig; v1 при minSdk<24, v2; apksig добавляет v3)
11. Проверка (структура, DEX magic, multidex, выравнивание, подпись через ApkVerifier)

## Kotlin и Compose на ART: архитектура и ограничения

1. `kotlin-compiler-embeddable-1.9.0.jar` — JVM JAR; ART не загружает его напрямую. Нужен DEX-архив с `classes.dex`.
2. В проекте есть исходные JVM JAR компилятора и Compose plugin. DEX-версии **не встроены** и не протестированы на устройстве.
3. `KotlinSourceCompiler` требует DEX-файлы Kotlin runtime в `filesDir/kotlin-toolchain`, `PACK_MANIFEST.json` с SHA-256 и DEX-архив Compose plugin с service descriptor.
4. Compose plugin: K2JVMCompiler загружает `-Xplugin` через `URLClassLoader` (.class). DEX-плагин на ART может не загрузиться без встроенной регистрации плагина в compiler classloader.
5. JVM API, которых нет в ART (например `javax.tools`, часть `java.lang.instrument`), могут помешать запуску компилятора.
6. Kotlin daemon на устройстве не используется: компиляция идёт в процессе приложения через `exec()`.

## Оставшиеся ограничения

- Kotlin-only / mixed / Compose проекты на устройстве требуют DEX-версий Kotlin Compiler 1.9.0 и Compose Compiler 1.5.1 (в сборку не входят) и проверки на ARM64.
- KSP/KAPT, NDK/CMake, dynamic-feature, composite build (`includeBuild`), динамические версии зависимостей отклоняются на этапе анализа.
- Внешние Maven-зависимости разрешаются только из локального `filesDir/maven-repo` (без сети). AndroidX AAR в сборку не поставляются.
- Flavors/buildTypes не выбираются как в Gradle: собираются все не-test sourceSets; при конфликтующих ресурсах/классах flavor-каталогов возможна ошибка AAPT2/ECJ.
- Плагин/манифест placeholders кроме `${applicationId}`/`${namespace}` не подставляются; полного Gradle Manifest Merger нет.
- Java 9+ на устройстве требует Android 8.0+ (API 26+, `java.nio.file`); на API 24–25 — fallback Java 8.
- D8 на устройстве вызывается через `main()`; на хосте использован `d8.jar` из build-tools 34.0.0.
- Установка APK на устройство в этой среде не проверялась.
