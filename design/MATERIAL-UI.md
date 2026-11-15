# Рабочие экраны: Material Components

Используется зависимость `com.google.android.material:material:1.13.0`, а не имитация веб-библиотеки. Тема `Theme.VoiceSpace.Workspace` наследует `Theme.Material3.Dark.NoActionBar` и применяется только к рабочему экрану и debug preview.

Компоненты: `MaterialToolbar`, `MaterialButton` (filled / outlined / text), `MaterialCardView`, `TabLayout`, `MaterialTextView`, `MaterialAlertDialogBuilder`. Формы, ripple и состояния задаёт библиотека. Сохранены исходный логотип, тёмный фон, локальная библиотека без входа. Убраны декоративная волна, рекламный текст и самодельные фоновые drawable компонентов. Действия записи/импорта закреплены снизу; при крупном шрифте располагаются вертикально, содержимое прокручивается.

## Проверка этой версии

- `gradlew assembleDebug assembleDebugAndroidTest lintDebug` — PASS; итоговый APK содержит ARM64 и x86_64.
- Установка с сохранением данных — PASS на эмуляторе x86_64.
- `-e workspace true` — PASS при 1080×2400 / 420 dpi / шрифт 100% и при 840×1700 / 420 dpi / шрифт 200%.
- Проверены реальные классы MaterialButton/TabLayout, мишень записи ≥48dp, ширина текста, обе вкладки, пустое состояние, список, launcher без авторизации и открытие production-диалога моделей.
- Найденное при 200% переполнение трёх кнопок диалога установленных моделей исправлено стандартным списком Material; повторный запуск — PASS. Это не полный аудит всех диалогов/TalkBack.
- После временного переноса encoder для освобождения места модели восстановлены; `-e install_models true` подтвердил все SHA-256, 352 740 884 байта. Записи не удалялись. Размер экрана и шрифт эмулятора восстановлены.

Свежие снимки: `previews/material-normal/workspace-empty.png`, `workspace-library-fixture.png`, `workspace-transcript-fixture.png`, `workspace-speakers-fixture.png`, `workspace-local.png`, `workspace-model-dialog.png`. Снимки с `fixture` — искусственные UI-данные, не результат распознавания. Проверка крупного шрифта: `previews/workspace-material-empty-font200.png`, `previews/workspace-material-dialog-font200.png`. Снимки старого дизайна в других файлах не подтверждают эту версию.

Проверка на физическом ARM64-устройстве и субъективное принятие дизайна пользователем пока не выполнены.
