# Отчёт о сборке APK ApkTrial Version 10 FINAL

Дата: 2026-12-17
Среда: Linux x86_64, JDK 17, Gradle 8.5, AGP 8.2.0, Kotlin 1.9.0, Compose Compiler 1.5.1, Android SDK 34, build-tools 34.0.0.

## Результат

- Команда: `gradle --no-daemon assembleDebug`
- Итог: **BUILD SUCCESSFUL**
- APK: `app/build/outputs/apk/debug/app-debug.apk`
- Размер: около 120 МБ (встроены toolchain DEX, android-34.jar, offline-artifacts и ARM64 AAPT2)
- SHA-256 APK: см. `APK_SHA256.txt`

## Проверка APK

- `apksigner verify --verbose --print-certs` — подпись подтверждена.
- В APK присутствуют: `AndroidManifest.xml`, `resources.arsc`, `classes*.dex`, `lib/arm64-v8a/libaapt2.so`, `assets/toolchain/*`, `assets/offline-artifacts/*`, `assets/signing/debug.p12`.
- Multidex: встроенные библиотеки и Kotlin-код требуют несколько `classesN.dex` — проверено списком записей APK.

## Исправления, нужные для сборки

- Удалён устаревший `android.enableBuildCache=true` из `gradle.properties` (удалён в AGP 7+).
- `org.gradle.jvmargs` уменьшен до `-Xmx1536m` для среды с 4 ГБ RAM; отключён `org.gradle.parallel`.
- В `AiAssistantSheet.kt` исправлены 8 ошибок типов: `expandVertically`/`shrinkVertically` теперь получают `SizeStd` (`FiniteAnimationSpec<IntSize>`), а не `TweenSpec<Float>`.

## Ограничения

- Установка APK и запуск на ARM64-устройстве не выполнялись.
- Сборка тестовых проектов №1–8 на реальном устройстве не выполнялась.
