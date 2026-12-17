# AutoFarexPull 3.5.3 — Rescue Targets & Mod Menu

Клиентский Fabric-мод для Minecraft 1.21.11 / Java 21. Один клиент может работать как Host или Client. Поддерживаются LAN TCP + UDP Discovery и Relay по WSS.

## Возможности 3.5.3

**Автор:** `wolfiekYT`  
**Minecraft:** 1.21.11 · **Loader:** Fabric · **Java:** 21  
**Интеграция:** Mod Menu 17.0.1+ (необязательно; без Mod Menu мод также работает).

- Публичный Relay по умолчанию: `https://autofarexpull.onrender.com`.
- Адрес Relay меняется в настройках Minecraft: **Настройки → Специальные возможности → AutoFarexPull — Relay и сессии**. Команда `/afp relay set <https://server>` также остаётся доступной.
- Адрес Relay, автоспасение, SpyMode, точка stasis, настройки автовосстановления и последняя роль сохраняются локально.
- Код комнаты и owner token сохраняются отдельно для каждого Relay URL. Один Host на одном Relay получает постоянный код комнаты.
- Relay хранит реестр комнат в Supabase. При перезапуске Node.js процесса комната загружается снова и остаётся в состоянии waiting, пока Host не вернётся.
- Клиенты Relay и LAN автоматически переподключаются после потери соединения. Клиентские сессии сохраняются локально и восстанавливаются после повторного входа в Minecraft.
- Точка спасения задаётся командой `/afp stasisat`: поддерживаются все люки, кнопки и рычаги. Координаты автоматически сохраняются и повторно отправляются Host после каждой успешной авторизации и повторной авторизации Client.
- Если эвакуация запрошена без заданной точки, игрок получает понятное предупреждение; для удалённого Client уведомление отправляется обратно по защищённому соединению.
- `/afp host <пароль>` создаёт защищённую комнату без отдельного AFP-логина. Ник Host берётся из текущего Minecraft-профиля.
- Клиент вводит только пароль комнаты. Его ник автоматически берётся из Minecraft-профиля и отображается у Host в `/afp clients`.
- `/afp spymode` отдельно включает/выключает SpyMode; эта команда не является аргументом `/afp host`.
- В Mod Menu доступна кнопка настроек AutoFarexPull: Relay URL, авто-Host, автовосстановление Client, автоспасение и SpyMode. Все переключатели сохраняются сразу после изменения.
- `/afp discover` показывает короткие карточки LAN и Relay без командной/сетевой диагностики. Кнопка **[ПОДКЛЮЧИТЬСЯ]** открывает окно только для пароля; ник Host и адрес/комната подставляются автоматически.
- Relay удерживает подключённых клиентов в комнате во время offline Host и временно буферизует их зашифрованные handshake-пакеты. Когда Host возвращается, он получает JOIN и очередь пакетов.
- Host-профиль привязан к адресу Minecraft-сервера, dimension ID и координатам. Автозапуск допускается только при совпадении всех этих параметров и отклонении не более 2 блоков по каждой оси. После входа мод проверяет позицию до 30 секунд, чтобы сервер успел перевести игрока из хаба в нужный мир.
- Игровой AFP-протокол шифруется AES-GCM на уровне Host↔Client. Ник клиента и пароль не передаются Relay в открытом виде; Relay видит технические метаданные комнаты и маршрутизирует непрозрачные пакеты.

## Настройки и локальные данные

Все файлы настроек AFP размещаются в каталоге `config` игрового экземпляра — рядом с папками `mods` и `versions`, а не внутри JAR и не внутри `mods`:

- `config/autofarexpull-session.properties` — Relay URL, авто-Host/Client, автоспасение, SpyMode, точка спасения, роль и данные последней сессии.
- `config/autofarexpull-relay.txt` — адрес Relay.
- `config/autofarexpull-relay-sessions.properties` — постоянные коды комнат и owner tokens по каждому Relay.

Настройки команд и переключатели GUI сохраняются автоматически. Точка спасения остаётся заданной после перезапуска Minecraft.

## Локальные данные и безопасность

Файл `config/autofarexpull-session.properties` хранит настройки и сохранённый пароль комнаты на компьютере пользователя. Он нужен для автоматического восстановления Host/Client после перезапуска Minecraft.

**Не публикуйте и не отправляйте этот файл.** Пароль комнаты хранится в нём локально в формате Properties (не зашифрован на диске). На системах с POSIX permissions мод ограничивает права файла владельцем; на Windows действует ACL папки профиля Minecraft. Для максимальной безопасности используйте отдельный пароль AFP, не совпадающий с паролем Microsoft/Minecraft.

Файл `config/autofarexpull-relay-sessions.properties` содержит коды комнат и owner tokens. Не удаляйте его, если хотите сохранить постоянную комнату.

## Команды

```text
/afp host <пароль>
/afp spymode
/afp discover
/afp connect <ip> <пароль>
/afp relay connect <room> <пароль>
/afp relay set https://ваш-сервер
/afp relay status
/afp stasisat
/afp pull
/afp clients
/afp disconnect
/afp stop
/afp enable
/afp disable
/afp info
```

`/afp disconnect` и `/afp stop` отключают автоматическое восстановление соответствующей последней сессии. Чтобы снова сохранить Host-сессию, запустите `/afp host <пароль>`; для Client — выполните команду подключения.

## Развёртывание Relay на Render + Supabase

В репозитории Node.js проект находится в `AutoFarexPull-3.4.0/render-relay`.

**Render settings:**

- Root Directory: `AutoFarexPull-3.4.0/render-relay`
- Build Command: `npm install`
- Start Command: `npm start`

Environment Variables:

- `SUPABASE_URL` = URL проекта Supabase, например `https://your-project.supabase.co`
- `SUPABASE_SECRET_KEY` = Secret key проекта вида `sb_secret_...`

Secret key используется только на стороне Relay и отправляется в Supabase в заголовке `apikey`. Не добавляйте его в GitHub, Minecraft-клиент или этот README. Publishable key для Relay не нужен.

**Обязательная настройка базы:**

1. Откройте Supabase → SQL Editor.
2. Выполните SQL из `render-relay/supabase/migrations/001_create_afp_rooms.sql`.
3. Убедитесь, что таблица `public.afp_rooms` создана.
4. После этого выполните redeploy Relay на Render.
5. Откройте `https://ваш-render-домен/health`. В JSON должно быть `"persistence":"supabase"`.

Supabase хранит только код комнаты, display name и SHA-256 hash owner token. Игровые ники и пароли в Supabase не записываются.

Если переменные Supabase отсутствуют, Relay использует локальный JSON fallback. На Render без Persistent Disk такой fallback не гарантирует сохранность данных после перезапуска. Для постоянных комнат используйте Supabase.

## Сборка мода

Требуется Java 21.

Из корня скачанной папки проекта:

```bat
gradle wrapper --gradle-version 9.2.1
.\\gradlew.bat build
```

JAR появится в `build/libs/`, файл с версией 3.5.3 можно положить в папку `mods` клиента Minecraft.

## Совместимость

Для работы нового протокола без отдельного AFP-логина **Host и все подключающиеся Client должны использовать AFP 3.5.2 или новее**. AFP 3.5.1 и более ранние версии следует обновить: они используют прежнюю схему AFP-логина и не поддерживают новый сценарий подключения.
