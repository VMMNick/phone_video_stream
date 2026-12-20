# PhoneStream — камера телефону в OBS Studio

Android-застосунок, що передає відео й звук з телефону в OBS Studio **через USB-кабель або Wi-Fi**.
На ПК ставиться плагін для OBS з джерелом «Камера телефону». Без плагіна потік можна відкрити стандартним «Медіаджерелом».

## Завантажити

Посилання завжди ведуть на найновішу версію:

| Що | Посилання |
|---|---|
| Застосунок для телефону (Android 8.0+) | [PhoneStream.apk](https://github.com/VMMNick/phone_video_stream/releases/latest/download/PhoneStream.apk) |
| Плагін для OBS (Windows, OBS 31 і новіші) з `install.bat` і `uninstall.bat` | [PhoneStream-OBS-windows-x64.zip](https://github.com/VMMNick/phone_video_stream/releases/latest/download/PhoneStream-OBS-windows-x64.zip) |
| Усі версії й опис змін | [Релізи](https://github.com/VMMNick/phone_video_stream/releases) |

Встановлення: APK на телефон, а на ПК розпакуйте zip, закрийте OBS і запустіть `install.bat`. Далі в OBS виберіть «Джерела» → «+» → «Камера телефону (PhoneStream)». Видалення: `uninstall.bat` з того ж архіву.

```
Телефон (Android)                                   ПК (Windows)
┌──────────────────────────────┐                    ┌──────────────────────────┐
│ Camera2 → MediaCodec (H.264) │                    │ OBS Studio               │
│      → MPEG-TS → TCP :9000   │ ── USB (adb) ────▶ │  Медіаджерело            │
│                              │ ── Wi-Fi ────────▶ │  tcp://…:9000, mpegts    │
└──────────────────────────────┘                    └──────────────────────────┘
```

## Швидкий старт

### 1. Встановіть застосунок
- Відкрийте папку `android/` в Android Studio і натисніть **Run** (телефон підключено з увімкненим налагодженням USB), **або**
- зберіть APK: `cd android && ./gradlew assembleDebug` → `android/app/build/outputs/apk/debug/app-debug.apk`.

### 2а. Через USB-кабель
1. На телефоні: *Налаштування → Про телефон* → 7 разів торкніться «Номер збірки», потім *Для розробників → Налагодження USB*.
2. Підключіть кабель і запустіть на ПК [`pc/usb-android.bat`](pc/usb-android.bat). Він виконує `adb forward tcp:9000 tcp:9000`.
   Якщо `adb` немає в PATH, розпакуйте [Platform-Tools](https://developer.android.com/tools/releases/platform-tools) у `pc/platform-tools`. (З Android Studio `adb` уже є в `%LOCALAPPDATA%\Android\Sdk\platform-tools`.)
3. В OBS адреса: `tcp://127.0.0.1:9000`.

### 2б. Через Wi-Fi
Телефон і ПК мають бути в одній мережі. Застосунок показує адресу на кшталт `tcp://192.168.0.105:9000`; торкніться її, щоб скопіювати.

### 3. Плагін для OBS (рекомендовано)
Плагін додає в OBS джерело **«Камера телефону (PhoneStream)»**: обираєте зі списку «USB-кабель» або телефон, знайдений у Wi-Fi, і все. Адреси, скрипти й `adb forward` не потрібні.

1. Зберіть плагін: `obs-plugin\build-windows.ps1` (потрібні Visual Studio 2026 Build Tools з C++ і Git), отримаєте папку `obs-plugin\release\PhoneStream-OBS`.
2. Закрийте OBS і запустіть `install.bat` з цієї папки (попросить права адміністратора, щоб додати правило брандмауера для пошуку телефонів).
3. OBS → **Джерела → + → Камера телефону (PhoneStream)** → оберіть телефон.

Для USB плагін сам знаходить `adb` з Android Studio (`%LOCALAPPDATA%\Android\Sdk\platform-tools`) або з PATH.

### 3б. Без плагіна: Медіаджерело
1. **Джерела → + → Медіаджерело**.
2. Зніміть прапорець **«Локальний файл»**.
3. **Вхід:** `tcp://127.0.0.1:9000` (USB) або `tcp://IP-телефону:9000` (Wi-Fi).
4. **Формат входу:** `mpegts`.
5. Для меншої затримки: **Мережева буферизація = 0 МБ**, увімкніть **«Використовувати апаратне декодування»**,
   а в полі **«Параметри FFmpeg»** (якщо є у вашій версії OBS) впишіть `fflags=nobuffer`.
6. Увімкніть **«Перезапускати відтворення, коли джерело стає активним»**, щоб OBS сам перепідключався.

Потім натисніть **«Почати трансляцію»** у застосунку. Стрім працює і з вимкненим екраном (є сповіщення з кнопкою «Зупинити»).

## Можливості першої версії
- 720p / 1080p, 30 / 60 fps (60 fps, якщо камера підтримує), основна або фронтальна камера.
- Апаратне кодування H.264, ключовий кадр щосекунди, підключення OBS у будь-який момент.
- Кілька глядачів одночасно; повільний клієнт не накопичує затримку (кадри відкидаються до наступного ключового).
- Звук з мікрофона телефону (AAC, 48 кГц) у тому ж потоці, синхронно з картинкою. Вимикається в налаштуваннях застосунку. Звук приймає і плагін, і «Медіаджерело» OBS.

## Структура
Докладно: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

```
android/
  app/              точка входу, Hilt, тема
  feature/stream/   екран (Compose) + ViewModel
  core/domain/      моделі, інтерфейси, use case'и (чистий Kotlin)
  core/streaming/   MPEG-TS муксер + TCP-сервер (чистий Kotlin, юніт-тести)
  core/media/       Camera2, MediaCodec, StreamEngine, Foreground Service
  core/data/        налаштування (DataStore), мережеві адреси
  build-logic/      convention-плагіни Gradle
obs-plugin/         плагін OBS (C, CMake): джерело «Камера телефону»
pc/                 скрипти для USB на Windows (для варіанту без плагіна)
```

## Розробка
```bash
cd android
./gradlew test                 # юніт-тести
./gradlew :app:lintDebug       # Android Lint
./gradlew assembleDebug        # APK
```
