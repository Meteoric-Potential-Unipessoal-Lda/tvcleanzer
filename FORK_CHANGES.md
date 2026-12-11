# Что изменено относительно upstream

База: `Meteoric-Potential-Unipessoal-Lda/tvcleanzer`, коммит `f95f3fd`
(приложение `1.3.217`, TV-лаунчер `1.94`). Версия 2 форка — круговой или линейный
индикатор с реальным прогрессом и настройками оформления. Раздел ниже описывает актуальное
обновление v1.3.220 / TV-лаунчер 1.97; разделы 1–5 сохраняют исторический список изменений
предыдущего выпуска.

## 0. Актуальное обновление v1.3.220 / TV-лаунчер 1.97-win

| Файл | Изменение |
| --- | --- |
| `launcher/src/com/tvcleanzer/launcher/Skin.java`, `lib/models/launcher_skin.dart` | Шесть новых согласованных тем — «Лагуна», «Сапфир», «Сакура», «Янтарь», «Нефрит» и «Луна»; всего 16 палитр с одинаковыми ID и цветами в приложении и лаунчере. |
| `AppTile.java`, `Ui.java`, `Pill.java`, `HomeActivity.java` | Тонкая рамка плитки в акценте темы видна в спокойном состоянии и скрывается при фокусе, чтобы не дублировать отдельное выделение. HDMI и другие входы получают тёмное тематическое стекло, фокусную анимацию и мягкое появление. |
| `Prefs.java`, `SettingsActivity.java`, `launcher_look.dart`, `launcher_screen.dart` | Верхняя панель выбирает «Значки», «Мини в углу» или «Текст»; статусы сети, Bluetooth, памяти, ТВ и питания оформляются компактными тёмными капсулами. Все 16 тем в Windows-приложении показаны сеткой сразу, а не спрятаны в горизонтальной прокрутке. Старое сохранённое значение 0 остаётся совместимым и читается как значки. |
| `tools/l10n/*.json`, `lib/l10n/strings.dart`, `launcher/.../T.java` | Переводы новых названий тем и режима «Текст» на 29 языков; таблицы Dart и Java обновлены штатными генераторами. |
| `test/launcher_skin_test.dart`, `test/launcher_068_test.dart` | Проверки набора тем, чтения и сериализации текстового режима панели. |
| `pubspec.yaml`, `launcher/AndroidManifest.xml`, `lib/services/adb_package_manager.dart`, `.github/workflows/windows.yml` | Версии повышены до `1.3.220+242` и `versionCode=197`, `versionName=1.97-win`. Workflow пересобирает APK тем же keystore, сравнивает сертификат с прежней сборкой и проверяет новую версию перед Windows-сборкой. |

Предпросмотр тем в Windows-приложении показывает все 16 палитр, единственную рамку фокуса,
три варианта верхней панели и тематические HDMI-плашки. Предыдущий APK был подписан
`launcher/signing/launcher.jks`; ключ сохранён, а код версии увеличен с 196 до 197.

## 1. Экран запуска на ТВ

| Файл | Изменение |
| --- | --- |
| `launcher/src/com/tvcleanzer/launcher/SplashView.java` | Реальный монотонный прогресс: круг Apple-style с полупрозрачной дорожкой в цвет акцента темы и закруглённой дугой, пунктирное кольцо или горизонтальная полоса. Без текста, процентов и декоративной пульсации; размер, фон, цвет и движение настраиваются. |
| `launcher/src/com/tvcleanzer/launcher/HomeActivity.java` | `boot(float)` публикует 10 контрольных точек и не имитирует прогресс по таймеру. Когда главный экран и обои готовы, заставка скрывается без искусственной паузы; 7-секундный аварийный тайм-аут и ручное скрытие не объявляют загрузку завершённой. |
| `launcher/src/com/tvcleanzer/launcher/Prefs.java` | `bootBg`, `bootColor` (акцент / белый / синий), `bootStyle` (кольцо / пунктир / полоса), `bootSize` и `bootMotion`; значения клампятся в допустимый диапазон. |
| `launcher/src/com/tvcleanzer/launcher/SettingsActivity.java` | В «Внешний вид» добавлен раздел «Экран загрузки», переключатель заставки и выбор фона, цвета, вида и размера индикатора, а также режима движения. |
| `launcher/src/com/tvcleanzer/launcher/ConfigReceiver.java` | Принимает все настройки экрана загрузки от Windows-приложения. |
| `launcher/src/com/tvcleanzer/launcher/StateProvider.java` | Отдаёт фон, цвет, стиль, размер, движение и `splash` в `settings`, чтобы Windows-приложение читало текущие значения с ТВ. |
| `launcher/res/values/styles.xml` | `home_bg` → `#FF000000`: чёрный первый кадр холодного старта. |
| `tools/l10n/keys.json`, `tools/l10n/tr_*.json` | Добавлены переводы для «Полоса», «Размер индикатора» и «Синий» на 29 языков. |
| `launcher/src/.../T.java`, `lib/l10n/strings.dart` | Сгенерированы заново штатными `gen_launcher.py` / `gen.py` (382 строки лаунчера и 1103 строки приложения). |

## 2. Настройки оформления в Windows-приложении

| Файл | Изменение |
| --- | --- |
| `lib/models/launcher_look.dart` | Поля `bootBg`, `bootColor`, `bootStyle`, `bootSize`, `bootMotion` проходят через конструктор, `copyWith`, `extras`, `toJson` и `fromMap`. |
| `lib/screens/launcher_screen.dart` | Группа **«Экран загрузки»** настраивает фон, цвет, круг / пунктир / полосу, размер и движение; выбор синхронизируется с ТВ через `_setLook`. |

## 3. Только Windows

Удалено: `android/`, `ios/`, `integration_test/`, `test_driver/`, `test_shots/`,
`docs/store/`, `tools/store_frames/`, `tools/store_shots.sh`,
`tools/make_release_key.sh`, `launcher/build.sh`.

| Файл | Изменение |
| --- | --- |
| `pubspec.yaml` | Убраны `integration_test`, `flutter_native_splash` и блок мобильной заставки; `flutter_launcher_icons` — только Windows; версия приложения — `1.3.218+240`. |
| `.github/workflows/windows.yml` | CI на Windows Server 2022: тесты, анализ, пересборка Android TV APK из исходников тем же ключом, проверка подписи и versionCode=195, затем сборка приложения. |
| `tools/build_launcher.ps1`, `build-windows.ps1` | PowerShell-сборка APK и всего форка на Windows (`-Bootstrap` скачивает минимальный Android SDK). |
| `launcher/AndroidManifest.xml`, `lib/services/adb_package_manager.dart` | `versionCode` 194 → 195, `bundledLauncherVersion` 194 → 195: приложение предлагает «Обновить лаунчер» владельцам официальной версии; `installLauncher()` сам переустанавливает при несовпадении подписей, сохраняя избранное. |
| `launcher/signing/README.md`, `launcher.jks` | Dev-ключ подписи в репозитории, чтобы локальная сборка и CI давали совместимые APK. |
| `preview/splash-preview.html` | Превью кольца: 10 тем, 5 настроек оформления, выбор размера и движения, реальные этапы прогресса, без текста и процентов. |

## 4. Что НЕ менялось намеренно

* Имя пакета лаунчера `com.tvcleanzer.launcher`, его иконка и баннер в списке приложений ТВ.
* Вся остальная логика лаунчера и Windows-приложения; изменения в `lib/` и `test/` ограничены настройками экрана загрузки и их проверкой.
* `versionCode=195`, `versionName=1.95-win` и ключ подписи Android TV лаунчера сохранены.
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
