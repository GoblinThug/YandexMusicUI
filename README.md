# YaMusic 1.3.0 (Minecraft 26.3 / Fabric)

Яндекс Музыка в Minecraft: вход через браузер, любимое и «Моя волна», стеклянный плеер.

## Вход

1. Открой плеер в игре.
2. Нажми **Войти через Яндекс** — откроется страница Яндекса, код уже в буфере.
3. Войди в аккаунт, вставь/подтверди код и нажми **Разрешить**.
4. Вернись в Minecraft — вход подхватится сам.

## Свои иконки

**В исходниках (попадут в jar):**  
`src/main/resources/assets/yamusic/textures/icons/`  
`play.png`, `pause.png`, `prev.png`, `next.png`, `heart.png`, `heart_on.png`, `cross.png`, `eye.png`, `eye_off.png`, `speaker.png`, `logout.png` → потом `.\gradlew.bat build`.

**Опционально в игре (перекрывает вшитые):**  
`config/yamusic/icons/` — те же имена файлов.

## Виджет

В мире нажми **Alt** ещё раз — режим переноса (красная рамка). ЛКМ перетащи виджет, снова **Alt** или **Esc** — выход.

## Сборка

JDK 25:

```powershell
.\gradlew build
```

Jar: `build/libs/yamusic-1.3.0.jar`

Для полных треков нужна подписка Яндекс Плюс.
