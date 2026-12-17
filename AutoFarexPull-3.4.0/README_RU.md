# AutoFarexPull — Persistent Relay groundwork

Клиентский Fabric-мод для Minecraft 1.21.11 / Java 21. Один клиент может быть Host или Client. Поддерживаются LAN TCP + UDP Discovery и Relay по WSS.

## Уже реализовано в клиенте 3.4.0

- По умолчанию используется публичный Relay `https://autofarexpull.onrender.com`.
- Адрес Relay сохраняется локально в `config/autofarexpull-relay.txt`; команда изменения: `/afp relay set https://ваш-сервер`.
- Код комнаты и owner token сохраняются отдельно для каждого URL Relay в `config/autofarexpull-relay-sessions.properties`.
- Relay сохраняет комнату при временном отключении Host и показывает состояние online/waiting.
- При возвращении Host Relay повторно отправляет ему JOIN для клиентов, которые всё ещё подключены к этому процессу Relay.

## Изменения в ветке persistent-sessions-3.5.0

- Добавлено хранение реестра комнат в Supabase через серверный REST API. Сохраняются только код комнаты, display name и SHA-256 hash owner token.
- Supabase Secret key используется только на стороне Node.js Relay через переменные окружения Render. Ключ не должен попадать в Minecraft, GitHub или переписку.
- Добавлена SQL-миграция: `render-relay/supabase/migrations/001_create_afp_rooms.sql`.
- Если Supabase env vars не заданы, Relay использует локальный JSON fallback. На Render без Persistent Disk этот fallback не гарантирует сохранность после перезапуска.

### Настройка Supabase

1. Открой Supabase SQL Editor своего проекта.
2. Выполни содержимое файла `render-relay/supabase/migrations/001_create_afp_rooms.sql`.
3. В Render открой Environment для Relay-сервиса и задай:
   - `SUPABASE_URL` = URL проекта вида `https://<project-ref>.supabase.co`
   - `SUPABASE_SECRET_KEY` = Secret key проекта (не Publishable key).
4. Для этого репозитория Root Directory Render: `AutoFarexPull-3.4.0/render-relay`.
5. Build Command: `npm install`; Start Command: `npm start`.
6. После настройки проверь `/health`: JSON должен показывать `"persistence":"supabase"`.

Не присылай Secret key в чат и не добавляй его в GitHub. Он должен находиться только в Render Environment.

## Что ещё НЕ реализовано

Эта ветка пока не является завершённым обновлением AFP. В частности, ещё отсутствуют:

- автоподключение клиента после перезапуска Minecraft или перезапуска Node.js Relay;
- автоматический запуск Host после возвращения в тот же Minecraft-сервер/измерение/область координат;
- сохранение Host login/password для auto-host в безопасном локальном хранилище;
- экран управления Relay и сессией в «Специальных возможностях».

Важно: сохранение записи комнаты в Supabase переживает рестарт Relay, но WebSocket-соединения не переживают рестарт процесса. Для полного восстановления клиентов нужен клиентский reconnect loop и корректная повторная аутентификация с Host. Эти части будут добавлены отдельно; текущий код их не имитирует.

## Команды текущего клиента

```text
/afp host <login> <password>
/afp discover
/afp connect <ip> <login> <password>
/afp relay connect <room> <login> <password>
/afp relay set https://ваш-сервер
/afp relay status
/afp stasisat
/afp pull
/afp clients
/afp disconnect
/afp stop
/afp enable
/afp disable
```

## Сборка

Требуется Java 21:

```bat
gradle wrapper --gradle-version 9.2.1
.\\gradlew.bat build
```

JAR появится в `build/libs/`.
