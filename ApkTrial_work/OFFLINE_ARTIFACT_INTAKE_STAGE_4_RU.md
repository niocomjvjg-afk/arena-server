# ApkTrial — Stage 4: подключение присланных офлайн-артефактов

Дата: 15.12.2026  
Версия приложения в исходниках: 1.2 (versionCode 44)

## Что принято из Download.zip

### Сохранено как исходные JVM-артефакты Kotlin

- `kotlin-compiler-embeddable-1.9.0.jar`
- `kotlin-stdlib-1.9.0.jar`
- `kotlin-script-runtime-1.9.0.jar`
- `kotlin-reflect-1.6.10.jar`
- `kotlin-daemon-embeddable-1.9.0.jar`
- `kotlinx-coroutines-core-jvm-1.5.0.jar`
- `trove4j-1.0.20200330.jar`
- `annotations-13.0.jar`

Они встроены в `app/src/main/assets/offline-artifacts/kotlin/`. Это оригинальные JVM JAR-файлы, а не Android DEX. Они не передаются в `DexClassLoader` напрямую.

### Сохранено отдельно как кандидаты зависимостей

- `activity-compose-1.10.0.aar`
- `core-1.19.1.aar`
- `datastore-preferences-1.3.0.aar`
- `lifecycle-runtime-2.11.1.aar`
- `material-icons-core-android-1.6.8.aar`
- `material3-android-1.5.0.aar`
- `runtime-1.13.1.aar`
- `gson-2.15.0.jar`

Они сохранены в `offline-artifacts/candidates/`, но не активированы как classpath: версии не соответствуют текущему `app/build.gradle`, а полная транзитивная цепочка и Maven metadata не представлены.

## Что намеренно не подключено

- `ComposeX+-+Jetpack+Compose+UI_1.3.1_APKPure.xapk` — сторонний установочный пакет приложения, не компилятор Compose и не Maven-библиотека для сборки ApkTrial.
- `plexus-compiler-test-1.5.1.jar` — тестовый артефакт Plexus, не `androidx.compose.compiler:compiler:1.5.1`.

## Изменения в приложении

- Добавлен `OfflineArtifactStore`: копирует встроенные артефакты в приватное хранилище приложения без сети.
- Перед публикацией проверяет размер и SHA-256 каждого файла.
- Использует временную папку и атомарную замену набора; при ошибке сохраняет предыдущую копию.
- Проверяет относительные пути манифеста против path traversal.
- Установка выполняется из `MainViewModel` в `Dispatchers.IO`, не блокируя первый кадр UI.
- Локальная диагностика теперь отличает сырой Kotlin JVM JAR от Android-исполняемого DEX и сообщает точные недостающие компоненты.
- Повышена версия исходников до 1.2 / versionCode 44.

## Текущее реальное состояние локальной сборки

**Полная сборка произвольных Kotlin/Java/Compose Android-проектов пока НЕ готова.** Присланный комплект закрывает основную часть JVM-файлов Kotlin Compiler, но не содержит:

1. `androidx.compose.compiler:compiler:1.5.1` (`compiler-1.5.1.jar`).
2. Конвертированных в совместимый Android DEX Kotlin compiler/runtime JAR и проверенного Android runner.
3. Полного AndroidX compile classpath, включая Compose UI, UI Graphics, UI Tooling Preview, Material3/Runtime, Activity/Lifecycle и транзитивные зависимости.
4. Maven POM/module metadata и полного offline dependency graph.
5. Проверенного Android-совместимого source-build executor для связки AAPT2 → Kotlin/Java → D8 → APK → zipalign → apksig.

Существующие встроенные инструменты для анализа/перепаковки DEX и APK остаются отдельным функционалом. Наличие `d8.jar` не означает, что Kotlin source compiler уже работает.

## Проверки

- `Download.zip` прочитан целиком; CRC архива прошёл.
- Все 16 включённых файлов имеют размер и SHA-256 в `ARTIFACT_MANIFEST.json`.
- XAPK и Plexus test JAR исключены из активного toolchain по назначению.
- Полная Android/Gradle-сборка не подтверждена в этой среде; поэтому результат не помечается как готовый APK.
