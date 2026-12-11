# Что изменено относительно upstream

База: `Meteoric-Potential-Unipessoal-Lda/tvcleanzer`, коммит `f95f3fd`
(приложение `1.3.217`, TV-лаунчер `1.94`). Версия 2 форка — кольцо с реальным
прогрессом и настройками оформления.

## 1. Экран запуска на ТВ

| Файл | Изменение |
| --- | --- |
| `launcher/src/com/tvcleanzer/launcher/SplashView.java` | Реальный монотонный прогресс: компактное кольцо или 24 сегмента, без текста, процентов и декоративной пульсации. Размер и режим движения настраиваются; «Выключены» показывает только реальные контрольные точки без сглаживания/затухания. Фон, цвет и стиль остаются настраиваемыми. |
| `launcher/src/com/tvcleanzer/launcher/HomeActivity.java` | `boot(float)` публикует 10 контрольных точек и не имитирует прогресс по таймеру. Когда главный экран и обои готовы, заставка скрывается без искусственной паузы; 7-секундный аварийный тайм-аут и ручное скрытие не объявляют загрузку завершённой. |
| `launcher/src/com/tvcleanzer/launcher/Prefs.java` | `bootBg`, `bootColor`, `bootStyle`, `bootSize` (компактный / обычный / крупный) и `bootMotion` (обычные / короткие / выключены). Значения ограничиваются существующим `clamp()`. |
| `launcher/src/com/tvcleanzer/launcher/SettingsActivity.java` | В «Внешний вид» добавлен раздел «Экран загрузки», переключатель заставки и выбор фона, цвета, вида, размера и режима движения кольца. |
| `launcher/src/com/tvcleanzer/launcher/ConfigReceiver.java` | Принимает все настройки экрана загрузки от Windows-приложения. |
| `launcher/src/com/tvcleanzer/launcher/StateProvider.java` | Отдаёт фон, цвет, стиль, размер, движение и `splash` в `settings`, чтобы Windows-приложение читало текущие значения с ТВ. |
| `launcher/res/values/styles.xml` | `home_bg` → `#FF000000`: чёрный первый кадр холодного старта. |
| `tools/l10n/keys.json`, `tools/l10n/tr_*.json` | Добавлены «Размер кольца», «Компактный», «Крупный» и «Короткие»; переведены на 29 языков. |
| `launcher/src/.../T.java`, `lib/l10n/strings.dart` | Сгенерированы заново штатными `gen_launcher.py` / `gen.py` (380 строк лаунчера и 1100 строк приложения). |

## 2. Настройки оформления в Windows-приложении

| Файл | Изменение |
| --- | --- |
| `lib/models/launcher_look.dart` | Поля `bootBg`, `bootColor`, `bootStyle`, `bootSize`, `bootMotion` проходят через конструктор, `copyWith`, `extras`, `toJson` и `fromMap`. |
| `lib/screens/launcher_screen.dart` | Группа **«Экран загрузки»** теперь настраивает фон, цвет, вид, размер и движение индикатора; выбор синхронизируется с ТВ через `_setLook`. |

## 3. Только Windows

Удалено: `android/`, `ios/`, `integration_test/`, `test_driver/`, `test_shots/`,
`docs/store/`, `tools/store_frames/`, `tools/store_shots.sh`,
`tools/make_release_key.sh`, `launcher/build.sh`.

| Файл | Изменение |
| --- | --- |
| `pubspec.yaml` | Убраны `integration_test`, `flutter_native_splash` и блок мобильной заставки; `flutter_launcher_icons` — только Windows. |
| `.github/workflows/windows.yml` | CI на Windows Server 2022: тесты, анализ, сборка приложения; проверяет SHA-256 и пакует готовый подписанный APK без его пересборки. |
| `tools/build_launcher.ps1`, `build-windows.ps1` | PowerShell-сборка APK и всего форка на Windows (`-Bootstrap` скачивает минимальный Android SDK). |
| `launcher/AndroidManifest.xml`, `lib/services/adb_package_manager.dart` | `versionCode` 194 → 195, `bundledLauncherVersion` 194 → 195: приложение предлагает «Обновить лаунчер» владельцам официальной версии; `installLauncher()` сам переустанавливает при несовпадении подписей, сохраняя избранное. |
| `launcher/signing/README.md`, `launcher.jks` | Dev-ключ подписи в репозитории, чтобы локальная сборка и CI давали совместимые APK. |
| `preview/splash-preview.html` | Превью кольца: 10 тем, 5 настроек оформления, выбор размера и движения, реальные этапы прогресса, без текста и процентов. |

## 4. Что НЕ менялось намеренно

* Имя пакета лаунчера `com.tvcleanzer.launcher`, его иконка и баннер в списке приложений ТВ.
* Вся остальная логика лаунчера и Windows-приложения; изменения в `lib/` и `test/` ограничены настройками экрана загрузки и их проверкой.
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
