# VoiceSpace

Android-приложение для записи разговоров и локальной расшифровки. Вход через Google или Telegram в системном браузере; сервер авторизации находится в `server/`.

## Возможности

- Запись с потоковой расшифровкой, импорт аудио и библиотека записей.
- Локальное распознавание GigaAM v3 и уточнение спикеров Nemotron. Аудио не отправляется на сервер.
- Загрузка моделей (~353 МБ) с докачкой и проверкой SHA-256.
- Отдельное хранилище записей для каждого аккаунта. Ранее созданные локальные записи хранятся отдельно.

Для записи и расшифровки сначала скачайте модели в приложении. Живая запись и импорт ограничены одним часом, импорт — 256 МБ. Для расшифровки и уточнения спикеров требуется свободное место под временное аудио (около 115 МБ на час). Качество и скорость зависят от аудио и устройства.

## Сборка

Нужны JDK 17+, Android SDK 36 и путь `sdk.dir` в `local.properties`.

Настройте `auth.properties` по примеру `auth.properties.example`, указав HTTPS-адрес сервера авторизации. Настройка Google/Telegram и запуск сервера описаны в [server/README.md](server/README.md), размещение — в [server/deploy/README.md](server/deploy/README.md).

```powershell
.\gradlew.bat assembleDebug lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.voicespace.app/.MainActivity
```

Секреты OAuth хранятся только на сервере. После изменения адреса авторизации пересоберите APK.

## Лицензии

Лицензии библиотек, моделей и иллюстраций находятся в `app/src/main/assets/licenses/` и доступны в приложении. Происхождение шрифтов описано в [design/FONTS.md](design/FONTS.md).

Источники моделей: [GigaAM ONNX](https://huggingface.co/istupakov/gigaam-v3-onnx) (MIT) и [Nemotron ONNX](https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX) (OpenMDW-1.1). Конкретные ревизии, файлы и контрольные суммы закреплены в `SpeechModels.java`.
