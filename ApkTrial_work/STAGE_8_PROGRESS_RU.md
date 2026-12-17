# ApkTrial Stage 8 — анализ проекта перед локальной сборкой

Дата: 2026-12-16

## Что добавлено

1. Добавлен `app/src/main/java/com/apktrial/app/data/toolchain/ProjectAnalyzer.kt`.
2. Анализатор определяет:
   - Java/Kotlin/mixed исходники и их количество;
   - Compose и Compose Compiler extension;
   - версии AGP, Kotlin plugin и Gradle Wrapper;
   - compileSdk/minSdk/targetSdk;
   - строковые Maven-зависимости;
   - локальные JAR/AAR;
   - несколько модулей, version catalogs, composite builds, KSP/KAPT и NDK/CMake.
3. Добавлен безопасный анализ ZIP:
   - распаковка только во временный cache-каталог;
   - отклонение абсолютных путей, `..`, повторяющихся записей;
   - лимит 20 000 записей;
   - лимит 256 МиБ на файл и 768 МиБ на распакованный архив;
   - очистка временной распаковки в `finally`.
4. `LocalBuildEngine` предоставляет `analyzeProjectZip(...)`.
5. Локальный путь `MainViewModel.runLocalBuild(...)` теперь сначала анализирует выбранный ZIP, затем проверяет toolchain и показывает результаты анализа вместе с конкретным ограничением сборки.

## Ограничения, намеренно не скрытые

- Анализатор не исполняет Gradle-скрипты и не скачивает/разрешает зависимости.
- `hasJavaOnlyCompileSubset` означает только узкий Java-компиляционный поднабор; это не подтверждение готовности полного APK pipeline.
- Kotlin/Compose source compilation остаётся выключенной: Kotlin Compiler 1.9.0 и Compose Compiler 1.5.1 поставляются как JVM JAR, а не проверенный Android/ART runner.
- Полная Android ResourceCompiler для сборки нового APK из проекта не реализована.
- Нет подтверждённой полной Android SDK/Build Tools поставки для on-device source build.
- Полная сборка ApkTrial APK и запуск на физическом Android ARM64 устройстве в этой среде не выполнялись.

## Реально выполненные проверки

- `ProjectAnalyzer.kt` скомпилирован отдельно `kotlinc` — успешно.
- Анализ настоящего дерева Stage 6: распознаны 40 Kotlin-файлов, Compose, Compose Compiler 1.5.1, AGP 8.2.0, Kotlin 1.9.0, Gradle 8.5, compileSdk 34 и minSdk 24.
- Анализ синтетического Java-only проекта — успешно.
- Анализ ZIP с вложенным корнем — успешно; временная распаковка удалена.
- ZIP path traversal (`../escape.txt`) отклонён.
- `LocalBuildEngine.kt` + `ProjectAnalyzer.kt` скомпилированы вместе с тестовыми Android/toolchain stubs — успешно. Это не Android Gradle build.
- Полная Gradle/AGP сборка приложения не выполнена: Gradle distribution 8.5 не включён в проектный ZIP, а в среде нет установленного Gradle executable; сеть для скачивания не использовалась.
- Проверка физического Android ARM64 runtime не выполнена.

## Следующий инженерный блок

Следующий этап должен закрыть не анализ, а реальное выполнение:
1. определить технически допустимый способ исполнения Kotlin compiler на Android Runtime;
2. проверить этот способ на реальном ARM64 устройстве;
3. сформировать точный offline dependency graph для текущего `app/build.gradle`;
4. реализовать Android resource linking, DEX, APK alignment/signing и end-to-end fixture build.
