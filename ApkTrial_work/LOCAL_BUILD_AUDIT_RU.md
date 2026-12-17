# Локальная сборка ApkTrial на Android — аудит 2026-11-05

## Исходная конфигурация

Проверены `build.gradle`, `app/build.gradle`, `settings.gradle`, исходники `app/src/main/java` и вложенный toolchain. Проект использует AGP 8.2.0, Gradle Wrapper 8.5, Kotlin Android plugin 1.9.0, `compileSdk 34`, `minSdk 24`, `targetSdk 34`, Compose compiler extension 1.5.1 и versionCode 43/versionName 1.1.

## Разрешённые зависимости

Gradle-команда `./gradlew :app:dependencies --configuration debugCompileClasspath --no-daemon` завершилась успешно. BOM разрешил Compose 1.5.4 и Material3 1.1.2.

| Артефакт | Разрешённая версия | Лицензия | Статус для on-device |
|---|---:|---|---|
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8` | 1.9.0 | Apache-2.0 | Нужен как часть compiler/runtime classpath |
| `androidx.core:core`, `core-ktx` | 1.12.0 | Apache-2.0 | Нужны AAR/JAR и POM |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 2.7.0 | Apache-2.0 | Нужны транзитивные lifecycle/coroutines |
| `androidx.activity:activity-compose` | 1.8.2 | Apache-2.0 | Нужны activity, savedstate, lifecycle и Compose |
| `androidx.compose:compose-bom` | 2023.10.01 | Apache-2.0 | Это constraints/POM, не библиотека с кодом |
| `androidx.compose.ui:ui`, `ui-graphics`, `ui-tooling-preview` | 1.5.4 | Apache-2.0 | Нужны Android-варианты и транзитивные runtime/foundation |
| `androidx.compose.material3:material3` | 1.1.2 | Apache-2.0 | Нужны AAR/JAR и POM |
| `androidx.compose.material:material-icons-extended` | 1.5.4 | Apache-2.0 | Нужны extended/core/ripple |
| `androidx.datastore:datastore-preferences` | 1.0.0 | Apache-2.0 | Нужны datastore/core/preferences и coroutines |
| `com.google.code.gson:gson` | 2.10.1 | Apache-2.0 | Нужен JAR |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.7.1 | Apache-2.0 | Нужны Android и core-jvm |
| `androidx.annotation`, `savedstate`, `collection`, `versionedparcelable`, `arch.core` | версии разрешены Gradle | Apache-2.0 | Транзитивные зависимости; должны быть в offline Maven cache |

Размеры AAR/JAR нельзя честно назвать «подготовленными для телефона»: в проект они не вложены, а Gradle task `dependencies` скачивает метаданные, не гарантируя наличие всех бинарных артефактов в APK. В кэше фактически найден только `kotlin-stdlib-1.9.0.jar` размером 1 708 006 байт из перечисленных основных артефактов. Остальные размеры нужно получить после отдельного online-prefetch всех разрешённых конфигураций.

## Компиляторы

Связка Kotlin 1.9.0 + Compose compiler 1.5.1 согласована по версии. Для запуска на Android нужен отдельный проверенный набор:

- `kotlin-compiler-embeddable:1.9.0` и его runtime/compiler dependencies;
- Compose compiler plugin 1.5.1;
- полная classpath-модель Kotlin compiler, а не один JAR;
- тест запуска `K2JVMCompiler`/`KotlinToJVMBytecodeCompiler` на реальном ARM64 устройстве.

В исходном toolchain этих файлов нет. `ecj.dex` компилирует только Java и не заменяет Kotlin compiler или Compose plugin. Проверка запуска Kotlin compiler на Android не выполнена.

## Что изменено в исходниках

1. `app/src/main/java/com/apktrial/app/data/LocalBuildEngine.kt`: проверяются AAPT2, `android.jar`, D8, Kotlin compiler и Compose compiler; добавлены реальные вызовы native AAPT2 и `com.android.tools.r8.D8.main`. При отсутствующем компоненте возвращается точный список, APK не объявляется собранным.
2. `app/src/main/java/com/apktrial/app/ui/MainViewModel.kt`: режим `BuildMode.LOCAL` теперь не отправляет ZIP в GitHub. Он останавливается до сетевых шагов и показывает список отсутствующих компонентов. В режиме `GITHUB` прежний путь не менялся.

## Что проверено

- Gradle dependency resolution: **успешно**.
- Статическая проверка наличия вложенных файлов: `libaapt2.so` — ELF AArch64, `d8.jar` — ZIP с `classes.dex` и `classes2.dex`, `android-34.jar`, ECJ/apksig/smali/baksmali — присутствуют.
- Контрольная `./gradlew :app:assembleDebug` без SDK layout: **остановлена до компиляции**, точная ошибка: `SDK location not found. Define a valid SDK location ...`.
- Повторная контрольная попытка с минимальным локальным SDK layout: **остановлена до компиляции** проверкой лицензий/пакетов AGP: `License for package Android SDK Build-Tools 34 not accepted`, `License for package Android SDK Platform 34 not accepted`. APK не создавался.
- Проверка на реальном Android-телефоне: **не выполнена**. Доступа к устройству, `adb`, установке APK и запуску приложения нет.
- Установка поверх версии 1.0: **не проверена**.

## Честный вывод

Облачная контрольная сборка `:app:assembleDebug` **успешно завершена** после установки JDK 17, SDK Platform 34 и Build Tools 34.0.0 и исправления двух исходных ошибок Kotlin (`AiProviderCatalog`, `Star`). Получен один APK: `com.apktrial.app`, versionCode 43, versionName 1.1, размер 48 804 588 байт, SHA-256 `813945bba60dfcb63aeb8cc14320d999c13e3f9ee1716169246bdb978608a9c7`.

APK прошёл `unzip -t`, `zipalign -c -p -v 4` и проверку `apksigner`: APK Signature Scheme v2 — **true**, один подписант. В каталоге результата оставлен ровно один APK.

Это подтверждает сборку на облачном x86_64 компьютере, но не доказывает Kotlin/Compose-сборку на телефоне. Для on-device APK по-прежнему не хватает доказанного запуска Kotlin compiler/Compose compiler на ARM64, полного AndroidX offline-пакета и проверки установки/запуска на конкретном телефоне.

Нельзя заявлять успешную сборку ApkTrial, пока не будет получен реальный лог запуска на телефоне и установленный APK. Секреты, keystore и пароли в исходники не добавлялись.

## Дополнение: локальная сборка, этап 2 (2026-12-15)

- ZIP/APK упаковка переведена на потоковую запись через `RandomAccessFile` и временные файлы; ресурсы больше не копируются целиком в RAM.
- `LocalPipeline.buildUnsignedApk()` передаёт `File`-источники напрямую в потоковый ZIP-писатель.
- Проверены ZIP CRC/читаемость и выравнивание `.so` по 16 КБ и `resources.arsc` по 4 байтам.
- Установка инструментов стала staging-based; версия toolchain — 3.
- Полная локальная сборка Kotlin/Compose по-прежнему заблокирована отсутствующим проверенным offline Kotlin/Compose toolchain и не подключённым runner/signing flow. Это ограничение явно отражается в диагностике.


## Дополнение: Stage 8 (2026-12-16)

- Добавлен ProjectAnalyzer с read-only анализом Gradle/Java/Kotlin/Compose/SDK/dependencies.
- Локальный build preflight анализирует выбранный ZIP до проверки toolchain; временная распаковка ограничена по числу записей и объёму и удаляется после анализа.
- ZIP path traversal и повторяющиеся записи отклоняются.
- Это анализ/предварительная диагностика, а не полноценная компиляция Android-проекта. Kotlin/Compose runner и полный resource build по-прежнему отсутствуют.
