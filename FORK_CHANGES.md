# Что изменено относительно upstream

База: `Meteoric-Potential-Unipessoal-Lda/tvcleanzer`, коммит `f95f3fd`
(приложение `1.3.217`, TV-лаунчер `1.94`). Версия 2 форка — кольцо с реальным
прогрессом и настройками оформления.

## 1. Экран запуска на ТВ

| Файл | Изменение |
| --- | --- |
| `launcher/src/com/tvcleanzer/launcher/SplashView.java` | Переписан. Нет плитки с иконкой, логотипа, надписей `TVCleanzer` / `LAUNCHER`, строки об авторе, **нет слова «Загрузка…» и процентов**. Вместо полосы — кольцо: тонкая окружность-трек + дуга `360° × progress`, либо 24 сегмента, загорающихся по мере прогресса. `setProgress()` монотонна, `shown` сглаживается только к последнему реальному значению (`τ = 140 мс`), **таймерного автоподползания нет**. Точка на конце дуги пульсирует, но не добавляет прогресс. Фон: чёрный / градиент темы / приглушённое свечение акцента. Цвет: акцент темы / белый. |
| `launcher/src/com/tvcleanzer/launcher/HomeActivity.java` | Добавлен `boot(float)` и 10 реальных контрольных точек: 0.02 (создан экран), 0.06 (иерархия окон), 0.12 (настройки/приёмники), 0.42 (`AppEntry.loadAll`), 0.56 (`Inputs.load`), 0.66 (список HOME-приложений), 0.78 (`build()`), 0.86 (данные в UI), 0.92 (обои), 1.00 (готово). Промежуточные значения публикуются из фонового потока через `main.post`. `maybeHideSplash()` даёт ≥650 мс на 100 % перед затуханием. |
| `launcher/src/com/tvcleanzer/launcher/Prefs.java` | `bootBg` (0 чёрный / 1 фон темы / 2 акцент), `bootColor` (0 акцент / 1 белый), `bootStyle` (0 кольцо / 1 пунктирное). Значения клампятся существующим `clamp()`. |
| `launcher/src/com/tvcleanzer/launcher/SettingsActivity.java` | В «Внешний вид» добавлен заголовок **«Экран загрузки»**, переключатель заставки и 3 выбора оформления. |
| `launcher/src/com/tvcleanzer/launcher/ConfigReceiver.java` | Принимает `--ei bootBg / bootColor / bootStyle` от Windows-приложения. |
| `launcher/src/com/tvcleanzer/launcher/StateProvider.java` | Отдаёт `bootBg`, `bootColor`, `bootStyle`, `splash` в `settings`, чтобы Windows-приложение читало текущие значения с ТВ. |
| `launcher/res/values/styles.xml` | `home_bg` → `#FF000000`: чёрный первый кадр холодного старта. |
| `tools/l10n/launcher/*.json`, `tools/l10n/keys.json`, `tools/l10n/tr_*.json` | Удалены строки «Загрузка…» и «Чёрный экран с индикатором загрузки»; добавлены 11 новых строк × 29 языков. |
| `launcher/src/.../T.java`, `lib/l10n/strings.dart` | Сгенерированы заново штатными `gen_launcher.py` / `gen.py` (376 и 1096 строк). |

## 2. Настройки оформления в Windows-приложении

| Файл | Изменение |
| --- | --- |
| `lib/models/launcher_look.dart` | Поля `bootBg`, `bootColor`, `bootStyle` (по умолчанию 0), добавлены в конструктор, `copyWith`, `extras`, `toJson`, `fromMap`. В `extras` уходят `--ei bootBg … --ei bootColor … --ei bootStyle …`. |
| `lib/screens/launcher_screen.dart` | Новая группа **«Экран загрузки»** с тремя `_pills`: фон, цвет, вид индикатора. Отправляется на ТВ вместе с остальным «видом» через `_setLook`. |

## 3. Только Windows

Удалено: `android/`, `ios/`, `integration_test/`, `test_driver/`, `test_shots/`,
`docs/store/`, `tools/store_frames/`, `tools/store_shots.sh`,
`tools/make_release_key.sh`, `launcher/build.sh`.

| Файл | Изменение |
| --- | --- |
| `pubspec.yaml` | Убраны `integration_test`, `flutter_native_splash` и блок мобильной заставки; `flutter_launcher_icons` — только Windows. |
| `.github/workflows/windows.yml` | Один job `windows-latest`: APK из исходников → Windows runner → тесты → `flutter build windows` → zip с exe и APK. |
| `tools/build_launcher.ps1`, `build-windows.ps1` | PowerShell-сборка APK и всего форка на Windows (`-Bootstrap` скачивает минимальный Android SDK). |
| `launcher/AndroidManifest.xml`, `lib/services/adb_package_manager.dart` | `versionCode` 194 → 195, `bundledLauncherVersion` 194 → 195: приложение предлагает «Обновить лаунчер» владельцам официальной версии; `installLauncher()` сам переустанавливает при несовпадении подписей, сохраняя избранное. |
| `launcher/signing/README.md`, `launcher.jks` | Dev-ключ подписи в репозитории, чтобы локальная сборка и CI давали совместимые APK. |
| `preview/splash-preview.html` | Превью кольца: 10 тем, 3 настройки оформления, реальные этапы прогресса, без текста и процентов. |

## 4. Что НЕ менялось намеренно

* Имя пакета лаунчера `com.tvcleanzer.launcher`, его иконка и баннер в списке приложений ТВ.
* Вся остальная логика лаунчера, код `lib/`, база `assets/packages.json`, тесты `test/`.
* Версия Windows-приложения в `pubspec.yaml`.
* `autoUpdateLauncher()` — при несовпадении подписей просто ничего не делает; обновление
  запускается кнопкой (с сохранением списков).

## 5. Проверено

* `javac --release 8` + aapt2/d8/zipalign/apksigner (Android SDK 34, JDK 21): APK собран,
  `apksigner verify` проходит, `versionCode=195`.
* В `classes.dex` нет строк «Загрузка…» и «Чёрный экран с индикатором загрузки», есть
  «Экран загрузки», «Пунктирное кольцо», `bootBg`/`setBootBg`.
* Оба генератора локализаций на неизменённом upstream выдают байт-в-байт те же файлы,
  то есть перегенерация после правок корректна.
* Превью проверено в headless Chromium: кольцо, пунктирное кольцо, фон темы и белый цвет
  отрабатывают; прогресс идёт только по этапам.
* PowerShell-скрипты, workflow и Dart-код в Linux не запускались (нужны Windows и Flutter);
  PowerShell повторяет проверенную bash-сборку команда в команду.
