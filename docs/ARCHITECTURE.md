# Архітектура

## Стек і чому саме він

| Шар | Вибір | Чому |
|---|---|---|
| Мова | Kotlin, Coroutines/Flow | Стандарт Android; потоки камери, кодера й мережі поєднуються через Flow. |
| UI | Jetpack Compose + Material 3, одна Activity | Декларативний UI, стан одним потоком (UDF). |
| Архітектура | Clean Architecture + MVVM, багатомодульний проєкт | Домен не залежить від Android; кожен шар тестується окремо. |
| DI | Hilt (KSP) | Рекомендований Google, перевірка графа на етапі компіляції. |
| Камера | Camera2 | Камера малює прямо у вхідну Surface кодера; можна зафіксувати fps. CameraX VideoCapture пише лише у файл. |
| Кодування | MediaCodec, апаратний H.264 | Baseline без B-кадрів, CBR, GOP 1 с, `KEY_LOW_LATENCY`. Майже не навантажує CPU. |
| Контейнер | MPEG-TS (власний муксер) | Потоковий формат, FFmpeg/OBS читає його з будь-якого місця; ~200 рядків без нативних бібліотек. |
| Транспорт | TCP, телефон — сервер | Єдиний варіант, що проходить через `adb forward` (USB-тунель тільки TCP) і однаково працює по Wi-Fi. |
| Фон | Foreground Service (type `camera`) + WifiLock + WakeLock | Стрім не обривається при вимкненому екрані. |
| Налаштування | Jetpack DataStore | Асинхронне сховище замість SharedPreferences. |
| Збірка | Gradle Kotlin DSL, version catalog, convention-плагіни в `build-logic` | Одне місце для версій і спільних налаштувань модулів. |
| Тести | JUnit 4, kotlinx-coroutines-test, Turbine | Муксер і сервер тестуються на JVM без телефону. |

### Відкинуті варіанти
- **RTMP** — в OBS немає вбудованого RTMP-сервера, потрібен би був nginx-rtmp/MediaMTX на ПК.
- **SRT / WebRTC / RTP** — UDP, не проходить через USB-тунель adb.
- **NDI** — потрібен плагін OBS і NDI SDK з ліцензією, по USB не працює.
- **Свій плагін OBS** — найменша затримка, але C/C++ і збірка під кожну версію OBS. Можливий наступний етап.

## Версії (грудень 2026)

AGP 9.3.0 (вбудована підтримка Kotlin; найновіша, яку підтримує Android Studio Quail 3 2026.1.3), Gradle 9.9.4, Kotlin 2.4.21, KSP 2.3.16, Hilt 2.61,
Compose BOM 2026.12.00, compileSdk 37.2, targetSdk 36, minSdk 26 (Android 8+).

- Kotlin 2.4, а не 2.5: Hilt 2.61 поки читає метадані Kotlin лише до 2.4. Оновимо, щойно вийде сумісний Hilt.
- compileSdk 37.2 вимагають актуальні AndroidX/Compose. targetSdk лишається 36, доки застосунок не перевірено на Android 17.

## Модулі і залежності

```
            :app
           /  |  \
 :feature:stream  :core:data
      |    \          |
      |   :core:media |
      |    /     \    |
   :core:domain   :core:streaming
```

- `:core:domain` (JVM) — `StreamSettings`, `StreamStatus`, `NetworkEndpoint`; інтерфейси `StreamRepository`, `SettingsRepository`, `NetworkInfoRepository`; use case'и. Не знає про Android.
- `:core:streaming` (JVM) — `TsMuxer` (PAT/PMT, PES, PCR, CRC32), `TcpStreamServer` (клієнти стартують з ключового кадру, повільні відкидаються до наступного), фасад `H264StreamServer`.
- `:core:media` (Android) — `StreamEngine` (Camera2 + `H264Encoder` + сервер), `StreamingService`, реалізація `StreamRepository`, `CameraPreviewController` для UI.
- `:core:data` (Android) — DataStore-налаштування, список IP-адрес з оновленням при зміні мережі.
- `:feature:stream` — `StreamViewModel` (StateFlow `StreamUiState`, дії `StreamAction`), Compose-екран.
- `:app` — `Application` з Hilt, `MainActivity`, тема.

## Потік даних

```
Camera2 ──Surface──▶ MediaCodec (H.264, Annex-B)
   │                       │ кадр + PTS + isKey
   └──Surface──▶ превʼю    ▼
                     TsMuxer ──188-байтові пакети──▶ TcpStreamServer ──▶ OBS (FFmpeg)
                           ▲
AudioRecord ──PCM──▶ MediaCodec (AAC-LC) ──ADTS + PTS──┘
```

`StreamEngine` тримає весь стан на одному потоці камери. Кожна зміна (старт/стоп, зміна камери чи роздільності,
поява/зникнення превʼю) проходить через `reconfigure()`, яка перебудовує конвеєр під бажаний стан.
Муксер живе разом із сервером, тому мітки часу безперервні навіть після перезапуску кодера.

Керування камерою (`CameraControls`: зум, фокус у точці з фіксацією, корекція й фіксація експозиції, стабілізація)
не перезапускає конвеєр: `applyControls()` лише перебудовує повторюваний запит Camera2. Точку дотику на превʼю
`CameraControlMath.kt` переводить у координати сенсора з урахуванням повороту, дзеркала фронтальної камери, обрізки 16:9 і зуму.

Якість зв'язку: `TcpStreamServer.stats()` дає заповнення черг і кількість скинутих відставань, `LinkQualityMeter`
робить з цього «добрий / слабкий / поганий» за останні 10 с. Заряд, температуру й сигнал Wi-Fi дає `AndroidDeviceStatusRepository`.
Усе це показується лише на екрані телефону.

## Протокол
- TCP-порт 9000 (налаштовується в `StreamSettings`).
- Потік: MPEG-TS, одна програма, відео PID 0x100 (H.264, stream_type 0x1B), звук PID 0x101 (AAC-LC у ADTS, stream_type 0x0F, 48 кГц моно), PMT PID 0x1000.
- Синхронізація: мітки часу камери переводяться на годинник `System.nanoTime()` (з `SENSOR_INFO_TIMESTAMP_SOURCE`), звук бере мітки з `AudioRecord.getTimestamp()` на тому ж годиннику й переприв'язується кожні ~5 с.
- PAT/PMT і SPS/PPS повторюються перед кожним ключовим кадром (раз на секунду).
- При підключенні нового клієнта кодер одразу видає ключовий кадр.
- PIN (необов'язково, `PinAuth.kt` і `pin-auth.c`): телефон спершу шле `PHONESTREAM/1 AUTH <nonce>\n`, клієнт відповідає
  `PHONESTREAM/1 PIN <hex SHA-256("<nonce>:<pin>")>\n`, телефон — `PHONESTREAM/1 OK\n` і далі MPEG-TS, або `DENIED` / `LOCKED` і закриває з'єднання.
  Після 5 неправильних PIN поспіль телефон 30 с відповідає `LOCKED`. Без PIN потік починається одразу, як раніше.

## Плагін OBS (`obs-plugin/`)

На основі офіційного obs-plugintemplate (CMake, GPL-2.0). Мова C, без Qt.

| Файл | Що робить |
|---|---|
| `phone-source.c` | Джерело `phonestream_source` (async video, без буфера): список пристроїв, потік прийому, перепідключення. |
| `ts-demux.c` | Мінімальний демуксер MPEG-TS (відео й звук): збирає PES у кадр і віддає його одразу, щойно прийшов останній байт. |
| `discovery.c` | Слухає UDP 9001, тримає список телефонів, що оголошувались за останні 6 с. |
| `adb.c` | Шукає `adb` (поруч із плагіном, SDK Android Studio, ANDROID_HOME, PATH) і робить `adb forward`. |
| `net.c` | TCP/UDP через Winsock або BSD sockets. |
| `pin-auth.c`, `sha256.c` | Перевірка PIN на початку з'єднання (див. «Протокол»). |
| `decoder-mf.c` | Windows: декодери, вбудовані у Windows (Media Foundation, H.264 і AAC). |
| `decoder-ffmpeg.c` | Linux і macOS: ті самі декодери через FFmpeg `avcodec`. |

Декодування (інтерфейс `decoder.h`): на Windows це Microsoft H.264 і AAC декодери з Media Foundation
(режим низької затримки, вихід NV12), тому плагін не залежить від версії FFmpeg усередині OBS і працює з OBS 31 і новішими.
На інших системах той самий інтерфейс реалізовано через FFmpeg. Кадри йдуть в OBS з міткою часу «зараз».
Звук → `obs_source_output_audio`. Мітка часу звуку = PTS телефону + зсув годинників, який плагін вимірює на кожному показаному кадрі (згладжено), тож звук іде синхронно з картинкою.
Перевірка декодерів без OBS: `tools/decode-test` декодує записаний `.ts` і друкує, що вийшло.

### Пошук телефонів у Wi-Fi
Поки йде трансляція, телефон щосекунди шле широкомовний UDP-пакет на порт 9001:
`PHONESTREAM/1 name=<назва телефону> port=9000`. IP плагін бере з адреси відправника.
Установник додає правило брандмауера Windows для цього порту.

### Установник
`installer/PhoneStream.nsi` (NSIS) збирає `PhoneStream-Setup.exe`: копіює плагін у `%ProgramData%\obs-studio\plugins\phonestream`,
додає правило брандмауера й запис у «Параметри → Програми» з деінсталятором. `build-windows.ps1` сам завантажує NSIS 3.13 (перевіряє SHA-256).

### Підпис APK
Реліз підписується власним ключем, що лежить поза репозиторієм. `android/keystore.properties` (не потрапляє в git) вказує на нього:
`storeFile`, `storePassword`, `keyAlias`, `keyPassword`. Без цього файлу (наприклад, у CI) реліз підписується debug-ключем.

## Наступні етапи
1. Апаратне декодування в плагіні (D3D11VA).
2. Збірка плагіна й установника в GitHub Actions.
3. Стерео й вибір мікрофона (зовнішній, Bluetooth).
