# VoiceSpace: заметки для агента

VoiceSpace записывает разговоры и расшифровывает русскую речь на устройстве: GigaAM v3 (RNNT, ONNX) даёт текст,
Nemotron-3-Diarization (ONNX) размечает спикеров. Android-приложение готово в версии 1.2; следующий этап —
приложение для Windows.

## Что где лежит

| Путь | Что это |
|---|---|
| `app/` | Android-приложение: Java, без Kotlin и без XML-разметки, пакет `com.voicespace.app`, minSdk 26 |
| `server/` | Сервер авторизации (Node.js 24+, SQLite, `jose`): вход через Google и Telegram |
| `bot/` | Telegram-бот: текст от Groq `whisper-large-v3-turbo`, спикеры локально через Nemotron |
| `tests/` | Замеры качества и скорости распознавания, у каждой папки свой README с выводами |
| `design/` | Шрифты и референсы |
| `build/` | Не в git: модели, кэши, APK, рабочие файлы замеров |

## Команды

Оболочка — Git Bash на Windows. `rg` не установлен, используйте `grep` и `find`.

```bash
./gradlew.bat assembleDebug          # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew.bat testDebugUnitTest      # JVM unit-тесты
python -m unittest bot/test_speakers.py
```

Нужны JDK 17, Android SDK 36, `sdk.dir` в `local.properties` и `auth.properties` (образец —
`auth.properties.example`). Оба файла не в git.

Эмулятор и установка:

```bash
E:/AndroidStudio/Sdk/emulator/emulator.exe -avd Medium_Phone -no-snapshot-load
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am start -n com.voicespace.app/.MainActivity
```

- Запускайте эмулятор с `-no-snapshot-load`: при загрузке из снапшота экран зависал, хотя система работала.
- В Git Bash перед `adb shell` с путями вида `/data/...` ставьте `MSYS_NO_PATHCONV=1`.
- Данные отладочной сборки доступны через `adb shell run-as com.voicespace.app`.

## Устройство Android-приложения

- Весь рабочий интерфейс строится кодом в `RecordingsView.java` и перестраивается методом `build()`.
  Вкладки: 0 — главная, 1 — Live-чат, 2 — «Готовые», 3 — настройки. Экраны из настроек — `SettingsPages.java`,
  панель правовой информации — `LegalSheet.java`, логика списка записей — `LibraryPage.java`.
- Цвета, акцент, размер текста и анимации берутся из `AppTheme.java`. Не вписывайте цвета числами: берите
  `AppTheme.BG/SURFACE/INK/MUTED/ACCENT/...`, для текста на акценте — `AppTheme.ON`.
- Подсветка нажатия ставится на строку (`rowSurface()`), а не на карточку. `setAddStatesFromChildren` на
  контейнере не используйте: из-за него подсвечивалась вся карточка.
- Строки лежат в `res/values` (русский) и `res/values-en`: `workspace_strings`, `operation_strings`,
  `settings_strings`, `library_strings`. Каждую новую строку добавляйте в оба языка.
- `RecordingsActivity.java` управляет записью, импортом, воспроизведением и обработкой. Записи хранит
  `RecordingStore.java`: JSON плюс аудио в `files/recordings/<sha256 владельца>/`.
- Запись в фоне: `RecordingService.java` (foreground service типа `microphone`, уведомление, плавающая кнопка
  поверх приложений). Рекордер по-прежнему принадлежит `RecordingsActivity`; служба только удерживает процесс.
  Настройки — страница `SettingsPages.BACKGROUND`, хранятся в SharedPreferences `background`, по умолчанию выключены.
  Для проверки на эмуляторе: `adb shell appops set com.voicespace.app SYSTEM_ALERT_WINDOW allow`.
- Стиль кода плотный, без комментариев без необходимости, без новых зависимостей.

## Распознавание

- Классы `GigaAmRecognizer`, `GigaAmFrontend`, `NemotronDiarizer`, `NemotronFrontend`, `SpeakerAlignment`,
  `AsrBoundary`, `PcmChunks`, `LiveTranscriber`, `RecordedSpeakers` не зависят от Android и работают на обычной
  JVM с ONNX Runtime для десктопа. Так устроены все замеры в `tests/` и определение спикеров в боте.
- От Android зависят `AudioDecoder` (MediaCodec), `PcmRecorder` (AudioRecord), `TranscriptionPipeline`,
  `RecordingStore`, `SpeechModels`, `AuthClient`, `AuthController`.
- Файлы моделей и их SHA-256 закреплены в `SpeechModels.java`. Смена весов требует размещения новых файлов на
  сервере и новых хэшей.
- Локальные копии: `build/research/models` (GigaAM), `build/nemotron` (Nemotron),
  `build/research/onnxruntime-desktop-1.24.3.jar` (совпадает с `onnxruntime-1.24.3.jar` из Maven Central).

Замеры и их выводы:

| Папка | Что измерено |
|---|---|
| `tests/evaluation` | Базовое качество (WER) и ошибка разметки спикеров на десктопе |
| `tests/decode-study` | Правка декодера в 1.2: 1580 → 1414 ошибок в словах на шести отложенных монтажах; на сверке по субтитрам на 11 ошибок хуже |
| `tests/android-speed` | Потоки кодировщика: −26% времени на эмуляторе с 6 ядрами, без изменений на 4; на ARM не проверено |
| `tests/diar-speed` | Разметка спикеров: 96–98% времени — сама нейросеть, заметного ускорения нет |
| `tests/pipeline-speed` | Не закончено: правки декодирования аудио вошли в 1.2 без проверки на устройстве |

Прежде чем менять распознавание, прочитайте README в `tests/`: многие идеи уже проверены и отклонены.
Сравнивайте «до» и «после» парными прогонами и держите отдельный набор данных, который не участвовал в подборе.

## Для приложения на Windows

- Движок распознавания можно взять как есть: классы из списка выше плюс `ai.onnxruntime` для десктопа. Пример
  сборки и запуска без Android — `tests/decode-study/run.py`, `tests/diar-speed/run.py`, `bot/setup.py`,
  `bot/diarizer/DiarCli.java`.
- Заново понадобятся: захват звука с микрофона, декодирование импортируемых файлов (в боте это делает ffmpeg:
  16 кГц, моно, PCM16), хранилище записей, загрузка моделей с проверкой хэшей, интерфейс.
- Формат, который ждут движки: 16 кГц, моно, PCM16 little-endian.
- Вход: приложение создаёт verifier, шлёт S256 challenge на `POST /auth/start`, открывает ссылку в системном
  браузере и опрашивает `POST /auth/exchange`. Подробности — `server/README.md`. Сервер авторизации —
  `https://voice.uneed.bond`.
- Замеры скорости на десктопе уже есть в таблице выше; на Windows кодировщик тоже будет основным расходом.

## Бот и сервер

- Бот: `bot/bot.py`, склейка текста со спикерами — `bot/speakers.py`. Подготовка окружения:
  `pip install -r bot/requirements.txt`, затем `python bot/setup.py` (нужен JDK 17+). Токены — в `bot/.env`
  (`TELEGRAM_BOT_TOKEN`, `GROQ_API_KEY`), образец — `bot/.env.example`.
- На сервере бот стоит в `/opt/voicespace-bot`, служба `voicespace-bot.service`, токены в
  `/opt/voicespace-bot/.env`. Сервер авторизации — `/opt/voicespace-auth`, служба `voicespace-auth.service`.
  Обе работают от пользователя `voicespace`. На том же сервере работают другие проекты: не трогайте ничего
  вне этих папок и служб.
- Развёртывание сервера авторизации описано в `server/deploy/README.md`.

## Git и релизы

- Рабочая ветка — `feature/live-speech-evaluation`, основная — `main`. Репозиторий приватный:
  `github.com/redjex/VoiceSpace`.
- Версия 1.2 — коммит `6abbb72`, релиз `v1.2` с приложенным APK (отладочная подпись; релизной подписи в проекте
  нет). APK в репозиторий не коммитятся, они идут файлами к релизу.
- В рабочей папке лежат незакоммиченные изменения владельца, сделанные до версии 1.2: удалённые `design/*` и
  старые тесты, правки `server/`, `tests/beam-android`, `README.md`, блок Whisper Turbo в `app/build.gradle`,
  папки `tests/whisper-turbo` и `tests/zip-parity`. Не откатывайте и не коммитьте их без прямой просьбы.
- Папка `bot/` и этот файл пока не закоммичены.
- Перед коммитом проверяйте, что в него не попали `.env`, `auth.properties`, `local.properties`, ключи и APK.

## Открытые вопросы

- Правка точности декодера: оставить или откатить (см. `tests/decode-study/README.md`).
- Правило потоков кодировщика не проверено на ARM-телефоне; возврат к двум потокам — одна строка в
  `GigaAmRecognizer.encoderThreads()`.
- Правки декодирования аудио (`AudioDecoder`, `PcmChunks`, `TranscriptionPipeline`) не доведены: импорт файлов
  на устройстве с ними не проверялся.
- Текст в «Правовой информации» составлен по коду и не проверен юристом; политики конфиденциальности и
  пользовательского соглашения нет.
- Бот: путь от сообщения в Telegram до ответа через Groq ни разу не проверен целиком.
- Список значков в `app/src/main/assets/licenses/lucide.txt` не дополнен новыми иконками.
