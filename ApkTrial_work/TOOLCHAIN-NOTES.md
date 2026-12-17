# Инструменты локальной сборки ApkTrial (заметки для разработчика)

Папка `app/src/main/assets/toolchain/` содержит:

| Файл | Что это | Откуда |
|---|---|---|
| `smali.dex` | сборщик smali → DEX | smali-3.0.10-fat-release.jar, перевод d8 |
| `baksmali.dex` | разборщик DEX → smali | baksmali-3.0.10-fat-release.jar, перевод d8 |
| `apksig.dex` | подпись APK (apksig + apksigner) | исходники apksig-master, собраны javac, перевод d8 |
| `ecj.dex` | компилятор Java (ECJ 4.3.1) | ecj-4.3.1.jar из ecj-master, перевод d8 |
| `android-34.jar` | библиотека Android API 34 для компиляции Java | android-platforms-master/android-34/android.jar |

## Изменения в apksig
В `V1SchemeSigner.java` строка `pkcs7.encodeSignedData(...)` переписана на `sun.security.util.DerOutputStream`
(в JDK 21 сигнатура другая). Это изменение сделано ради сборки на компьютере.

## Известные риски (проверить на устройстве)
- `V1SchemeSigner` в статическом блоке использует `sun.security.x509.AlgorithmId`. На Android эти пакеты
  должны быть в libcore, но это не проверено. Если их нет, подпись упадёт целиком, даже схемой v2.
- Сигнатура `PKCS7.encodeSignedData` на Android может отличаться от JDK 21. Тогда v1-подпись
  (нужна только для minSdk ниже 24) не заработает.
- DEX-инструменты загружаются через DexClassLoader из файлов только для чтения.
  На Android 14+ это надо проверить.
- `d8.jar` ещё не переведён в DEX. Пока компиляция Java → DEX на устройстве не работает.

## Проверено на компьютере
- Декомпиляция DEX в smali (baksmali) и обратная сборка (smali) дают тот же код.
- Правка smali попадает в DEX.
- Сборка APK с сохранением ресурсов и выравниванием `resources.arsc`/`.so`.
- Подпись схемой v2, проверка через apksigner.
- Компиляция Java против android-34.jar через ECJ.
