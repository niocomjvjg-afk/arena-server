# ApkTrial Stage 7 — промежуточное исправление Build Engine

Дата: 2026-12-16

## Изменения

1. Исправлена ошибка компиляции в `app/src/main/java/com/apktrial/app/data/LocalBuildEngine.kt`: ранее использовалась необъявленная переменная `composeCompiler`.
2. Путь Compose Compiler 1.5.1 теперь вычисляется из `OfflineArtifactStore.directory(context)/compose/compiler-1.5.1.jar`.
3. Compose Compiler учитывается как присутствующий только если offline artifact store сообщает об установленном и проверенном пакете, файл существует и не пустой.
4. `canCompileAndroidSources` принудительно остаётся `false`: Stage 6 не содержит подтверждённого Android-совместимого Kotlin compiler runner и полного AndroidX compile classpath. Наличие обычных JVM JAR не должно включать ложный статус готовности.

## Проверки, реально выполненные в этой среде

- ZIP Stage 6 распакован; проект содержит 146 файлов.
- `LocalBuildEngine.kt` с исправлением скомпилирован отдельно `kotlinc` с минимальными заглушками Android Context и зависимых сервисов — успешно. Это проверка синтаксиса и типов изменённого файла, не полная Android-сборка.
- SHA-256 и размеры всех файлов из `TOOLCHAIN_MANIFEST.json` и `ARTIFACT_MANIFEST.json`: 18 из 18 совпали.
- XML-файлы приложения: 11 из 11 успешно разобраны XML-парсером.
- `libaapt2.so`: ELF64 AArch64, статически слинкован, маркирован `for Android 34`.
- Gradle/AGP assembleDebug: не запускался — в среде нет установленного Gradle и wrapper distribution Gradle 8.5 не включён в архив; сетевую загрузку не выполняли.
- Реальный APK ApkTrial не собран.
- Запуск AAPT2/D8/Kotlin compiler на физическом Android ARM64 устройстве не проверен.

## Ограничения, которые остаются

- Нет проверенного Android DEX runner для Kotlin compiler 1.9.0; `kotlin-compiler-embeddable-1.9.0.jar` и Compose compiler — JVM JAR, а не DEX.
- Нет полного AndroidX compile classpath и разрешённого Maven dependency graph для всех координат `app/build.gradle`.
- Kotlin compiler/Compose compiler пока не интегрированы в реальный source-build pipeline.
- Встроенный AAPT2 ARM64 найден, но запуск и его CLI-поведение внутри Android не проверены на устройстве.
- `gradlew` wrapper указывает на Gradle 8.5, но дистрибутив Gradle 8.5 не встроен; первый запуск wrapper требует сети, если дистрибутив заранее не установлен.

## Статус

Это промежуточная Stage 7 с исправленной ошибкой исходника и более честной диагностикой готовности. Она **не является готовой автономной Android IDE/APK Builder** и не должна рекламироваться как способ собирать произвольные Kotlin/Compose Android-проекты офлайн.
