# Отчёт о совместимости ApkTrial Version 10 FINAL

## Целевые версии проекта

| Компонент | Версия | Проверка |
|---|---|---|
| Kotlin | 1.9.0 | `KotlinSourceCompiler.KOTLIN_VERSION`; сырой `kotlin-compiler-embeddable-1.9.0.jar` и stdlib 1.9.0 в assets |
| Compose Compiler | 1.5.1 | Официальная совместимость с Kotlin 1.9.0; `compiler-1.5.1.jar` в assets |
| Compose Compiler 1.5.15 | не используется | Рассчитан на Kotlin 1.9.25; хранится отдельно как кандидат |
| Gradle | 8.5 | `gradle-wrapper.properties` |
| AGP | 8.2.0 | `build.gradle` |
| compileSdk / targetSdk | 34 | `app/build.gradle`, `android-34.jar` |
| minSdk | 24 | `app/build.gradle` |

## AndroidX / зависимости ApkTrial

`androidx.core:core:1.12.0`, `core-ktx:1.12.0`, `lifecycle-runtime-ktx:2.7.0`, `activity-compose:1.8.2`, Compose BOM `2023.10.01`, `ui`, `ui-graphics`, `ui-tooling-preview`, `material3`, `datastore-preferences:1.0.0`, `gson:2.10.1`, `material-icons-extended:1.5.4`.

## Встроенный toolchain (`filesDir/toolchain`)

| Файл | Формат | Примечание |
|---|---|---|
| `aapt2` (`jniLibs/arm64-v8a/libaapt2.so`) | ELF ARM64, static | Реальный бинарник; запуск только на ARM64 Android |
| `ecj.dex` | DEX | ECJ 4.3.1, язык Java 7 |
| `d8.jar` | ZIP с `classes.dex` | Запускается через DexClassLoader |
| `apksig.dex` | DEX | Подпись и ApkVerifier |
| `smali.dex`, `baksmali.dex` | DEX | Существующий функционал |
| `android-34.jar` | JVM JAR (classpath) | Используется ECJ и AAPT2 link |

SHA-256 манифест toolchain: `app/src/main/assets/toolchain/TOOLCHAIN_MANIFEST.json` (версия 4). `ToolchainStore.ensureInstalled` переустанавливает повреждённый набор из assets с проверкой размера и SHA-256.

## Kotlin и Compose на ART: архитектура и ограничения

1. `kotlin-compiler-embeddable-1.9.0.jar` — JVM JAR. ART не может загрузить его напрямую. Нужен DEX-архив с `classes.dex`.
2. В проекте есть исходные JVM JAR компилятора и Compose plugin. DEX-версии **не встроены** и не протестированы на устройстве.
3. `KotlinSourceCompiler` отказывается запускать сырые JVM JAR и требует:
   - DEX-файлы Kotlin runtime в `filesDir/kotlin-toolchain`;
   - `PACK_MANIFEST.json` с SHA-256;
   - DEX-архив Compose plugin с service descriptor.
4. Плановая схема запуска:
   - compiler/runtime DEX загружаются одним `DexClassLoader`;
   - вызов `K2JVMCompiler.exec` без `System.exit`;
   - classpath компилятора — JVM `.class` JAR (stdlib, AndroidX `classes.jar`, `android.jar`), потому что `JavaFileManager` читает `.class`;
   - Compose plugin: descriptor читается из JAR, классы плагина должны быть доступны из parent classloader (DexClassLoader). Без встроенной регистрации плагина загрузка через `URLClassLoader` на ART не гарантирована.
5. JVM API, которых нет в ART (например `javax.tools`, часть `java.lang.instrument`), могут помешать запуску компилятора. Это можно подтвердить только реальным тестом на ARM64-устройстве. В отчёте нет заявления «готово», пока такого теста нет.
6. Kotlin daemon на устройстве не используется: компиляция идёт в процессе приложения через `exec()`.

## Compose runtime и AndroidX

- Резолвер передаёт компиляторам реальный classpath: `classes.jar` из AAR, JAR-файлы, `res/`, `assets/`, `jni/`.
- Compose проект требует `androidx.compose.runtime` в локальном Maven repository.
- Собранные AndroidX AAR должны быть разложены в `filesDir/maven-repo/group/artifact/version/...` вместе с POM.
- Кандидаты в `offline-artifacts/candidates/` намеренно не подключены: их версии не совпадают с `app/build.gradle`.

## Ограничения сборки из исходников

- Поддерживается один Android-модуль (`app` или корень).
- NDK/CMake, KSP/KAPT, version catalogs, composite builds, dynamic features и Android library-модули отклоняются на этапе анализа.
- Локальные AAR отклоняются; локальные JAR подключаются в classpath ECJ.
- Манифесты AAR не объединяются с AndroidManifest.xml приложения (ресурсы, assets и jni объединяются).
- ECJ — Java 7: lambda, try-with-resources и другие возможности Java 8+ в Java-исходниках не поддерживаются.
- D8 запускается через `main()`; на устройстве это требует проверки, что ошибка D8 не завершает процесс приложения.
- Подпись v3 не включается: используется v1 (minSdk<24) и v2.
- Установка APK на устройство в этой среде не проверялась.

## Обновление: ECJ 3.39.0 и современная Java

- `ecj.dex` = ECJ 3.39.0, single DEX 2 619 708 байт, SHA-256 `b2e61bea17f545f130657bffec905d8d76f4b92d9f65bbeda426ac2c5e5af557`; исходный `tools/ecj-3.39.0.jar` приложен.
- Режим Java 17: `-source 17 -target 1.8 -classpath <android-34-stripped.jar + deps>`. D8 превращает байткод target 8 в DEX с desugar.
- `android-34-stripped.jar` создаётся автоматически: копия `android-34.jar` без `java/`, `javax/`, `module-info.class`.
- На JVM-host Java 17 работает (проверено). На ART без JDK system modules выполняется fallback на Java 8; это ограничение Android Runtime, а не ECJ.
- Компилятор не поддерживает аннотационные процессоры (KSP/KAPT) и не заменяет Gradle-конфигурацию sourceSets/ flavors/buildTypes.
