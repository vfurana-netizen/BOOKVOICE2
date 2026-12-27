# BOOKVOICE

Android-прототип для чтения книг FB2 вслух.

## В этой сборке
- Импорт FB2 через системный выбор файла.
- Базовая офлайн-озвучка через Android TextToSpeech.
- Фоновый сервис воспроизведения и уведомление с управлением.
- Заготовка виджета рабочего стола 1×1.
- Нет рекламы и подписочной логики.

## Пока не реализовано
- Онлайн-нейросетевая озвучка.
- Выбор и настройка мужских/женских голосов внутри приложения.
- Полноценный разбор FB2 по главам, сноскам и форматированию.
- Точная позиция чтения внутри предложения.
- Проверка поведения виджета и фонового режима на реальном телефоне.
- Премиальный интерфейс.

Это ранний прототип, не финальный релиз. Доступные голоса зависят от установленного на Android движка синтеза речи и загруженных голосовых данных.

## Облачная сборка
GitHub Actions собирает debug APK и публикует его как артефакт workflow.

## Build status
The Android workflow builds BOOKVOICE and the ARM64 Edge Neural TTS companion, then packages both APKs with installation instructions into one ZIP artifact.
The companion engine is built for ARM64 and distributed alongside the main app in the combined ZIP.
