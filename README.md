# TVCleanzer для Windows и Android TV

Форк [TVCleanzer](https://github.com/Meteoric-Potential-Unipessoal-Lda/tvcleanzer). Приложение для Windows управляет телевизором через ADB, а отдельный APK заменяет домашний экран Android TV.

| Компонент | Версия | Файл |
| --- | --- | --- |
| Приложение для Windows x64 | `1.3.222` (сборка `244`) | `TVCleanzer-1.3.222-windows-x64.zip` |
| Лаунчер для Android TV | `1.99-win` (`versionCode 199`) | `TVCleanzer-Launcher.apk` |

## Скачать и установить

Файлы для скачивания находятся в [релизе v1.3.222](https://github.com/tsukifumineko/tvcleanzer/releases/tag/v1.3.222). Сборки из ветки `main` доступны в [GitHub Actions](https://github.com/tsukifumineko/tvcleanzer/actions/workflows/windows.yml). Откройте успешный запуск и скачайте артефакт **TVCleanzer-Windows-x64**. Для скачивания артефакта войдите в GitHub.

- **Windows x64.** Распакуйте весь архив и запустите `TVCleanzer.exe` из папки `TVCleanzer`. Оставьте DLL и папку `data` рядом с EXE.
- **Android TV.** Установите `TVCleanzer-Launcher.apk` на ТВ с Android 5.0 (API 21) или новее. Нажмите «Домой» и, если система предложит выбор, назначьте **TVCleanzer Launcher** домашним экраном.
- **Управление с ПК.** Включите отладку ADB на ТВ, подключите ПК и телевизор к одной сети и подтвердите подключение на телевизоре. Windows-приложение может установить встроенный APK и менять настройки лаунчера.

Android проверяет подпись при обновлении пакета `com.tvcleanzer.launcher`. Если уже установлен лаунчер с другой подписью, при ручной установке сначала удалите его. Удаление сбрасывает локальные настройки. Сборка GitHub Actions сверяет сертификат нового APK с сертификатом APK из репозитория.

## Оформление лаунчера

«Витрина» объединяет избранное, приложения и HDMI на одном домашнем экране. Фон меняется при выборе приложения. Светлое и тёмное стекло оформляет отдельные плитки и элементы управления. Избранные приложения показаны прямо на фоне, с подписью под каждой карточкой. Прозрачность регулируется от 0% до 80% с шагом 20%. На ТВ настройка находится в разделе **Внешний вид**, в Windows — **Лаунчер → Фон и анимация**.

Для верхней панели доступны три варианта оформления. Экран запуска показывает прогресс по мере готовности лаунчера. Можно выбрать круг, сегментированное кольцо или полосу, настроить фон, цвет и размер, сократить анимацию либо отключить заставку.

На ТВ эти параметры находятся в **Настройки → Внешний вид → Экран загрузки**, на ПК — на вкладке **Лаунчер**. См. [предпросмотр заставки](preview/splash-preview.html) и [описание изменений форка](FORK_CHANGES.md).

## Сборка из исходников

Для Windows-сборки нужны Flutter stable, Visual Studio 2022 с компонентом «Разработка классических приложений на C++», JDK 17+ и Android SDK. Параметр `-Bootstrap` устанавливает компоненты Android SDK, если их ещё нет.

```powershell
powershell -ExecutionPolicy Bypass -File .\build-windows.ps1 -Bootstrap
```

Скрипт собирает APK, встраивает его в Windows-приложение и сохраняет оба файла в `dist\`. С флагом `-SkipLauncher` он использует APK из `assets\launcher\`. Чтобы собрать только APK:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\build_launcher.ps1 -Bootstrap
```

[Windows build (fork)](https://github.com/tsukifumineko/tvcleanzer/actions/workflows/windows.yml) собирает оба файла при пуше в `main` или при ручном запуске. Пуш ветки `release/v<версия>` или одноимённого тега `v<версия>` также публикует ZIP и APK в GitHub Releases.
