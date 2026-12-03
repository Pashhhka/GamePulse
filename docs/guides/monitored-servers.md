# Настройка наблюдаемых серверов

Агент запускается в Linux-среде, где доступен наблюдаемый runtime. Получите JWT через `POST /api/v1/auth/login` и передайте его как `Authorization: Bearer …`. Контракт и примеры доступны в [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html) локального Backend и в [OpenAPI](../api/openapi.yaml).

## Docker

Под пользователем агента в Linux выполните:

```sh
docker ps -a --format '{{.Names}}  {{.Status}}  {{.Ports}}'
docker inspect --format '{{.Name}} {{.State.Status}}' my-container
docker port my-container
test -S /var/run/docker.sock && ls -l /var/run/docker.sock
docker --host unix:///var/run/docker.sock inspect --format '{{.Name}}' my-container
```

Подставьте выбранное имя. `docker inspect` может вывести имя с начальным `/`. В `runtimeConfig.containerName` передайте имя без этого символа. Последняя команда проверяет тот Unix-сокет, который использует агент, независимо от текущего Docker CLI context. При отказе доступа согласуйте полномочия с администратором Docker. Через сокет доступны управляющие операции над контейнерами. CPU и RAM относятся к контейнеру, его состояние передаётся как Runtime.

## systemd

Под пользователем агента в Linux выполните:

```sh
systemctl list-units --type=service --all
systemctl list-unit-files --type=service
systemctl show my-server.service -p Id -p LoadState -p ActiveState -p SubState -p ControlGroup -p CPUAccounting -p MemoryAccounting -p CPUUsageNSec -p MemoryCurrent
stat -fc %T /sys/fs/cgroup
```

В `runtimeConfig.unitName` используйте точное значение `Id`, например `my-server.service` или `minecraft@survival.service`. Наблюдение привязано к systemd-службе и её cgroup, а набор процессов внутри неё может меняться. Для полного сбора ожидаются `cgroup2fs`, доступный системный D-Bus и счётчики cgroup работающей службы. Для проверки cgroup подставьте путь `ControlGroup`:

```sh
cat /sys/fs/cgroup/system.slice/my-server.service/cpu.stat
cat /sys/fs/cgroup/system.slice/my-server.service/memory.current
```

Отсутствие доступа или счётчика может сделать отдельное значение недоступным. Статус наблюдения и остальные измерения обрабатываются независимо.

## Minecraft

SLP (Server List Ping) — запрос статуса по игровому TCP-порту Minecraft Java Edition. Агент отправляет `PLAYERS_ONLINE` и `PLAYERS_MAX`, когда соответствующие поля доступны. Измеренный ноль означает отсутствие игроков. `null` в текущих метриках означает отсутствие пригодного наблюдения.

Для SLP необходим работающий сервер с `enable-status=true`. У systemd задайте `server-port` и убедитесь, что он доступен агенту по `127.0.0.1` или `::1`. Если игроки подключаются только локально, можно использовать `server-ip=127.0.0.1`. Для Docker используйте опубликованный **внешний** порт на loopback машины агента. Например, в результате `25565/tcp -> 127.0.0.1:25566` в `gameConfig` передаётся `25566`. `online-mode=true` можно сохранить. SLP не выполняет вход игрока и не требует его учётных данных.

## Зарегистрировать в Backend

1. Выполните `POST /api/v1/hosts` с телом `{"name":"Linux server"}`. Сохраните `id` из ответа `201`.
2. Передайте этот ID в `POST /api/v1/hosts/{hostId}/game-servers`. Используйте один из полных примеров. Замените имена и порты на фактические.

### Generic Docker

```json
{"name":"Generic Container","gameType":"GENERIC","monitoringConfig":{"runtimeType":"DOCKER","runtimeConfig":{"containerName":"my-container"},"intervalSeconds":5}}
```

### Generic systemd

```json
{"name":"Generic Service","gameType":"GENERIC","monitoringConfig":{"runtimeType":"SYSTEMD","runtimeConfig":{"unitName":"my-server.service"},"intervalSeconds":5}}
```

### Minecraft Docker

```json
{"name":"Minecraft Container","gameType":"MINECRAFT","monitoringConfig":{"runtimeType":"DOCKER","runtimeConfig":{"containerName":"minecraft-paper"},"intervalSeconds":5,"gameConfig":{"address":"127.0.0.1","port":25566}}}
```

### Minecraft systemd

```json
{"name":"Minecraft Service","gameType":"MINECRAFT","monitoringConfig":{"runtimeType":"SYSTEMD","runtimeConfig":{"unitName":"minecraft@survival.service"},"intervalSeconds":5,"gameConfig":{"address":"127.0.0.1","port":25565}}}
```

3. Из ответа `201` сохраните `id` GameServer и выдайте токен через `POST /api/v1/game-servers/{serverId}/agent/enrollment-token`. Затем [подключите агент](../../agent/README.md#первоначальное-подключение).
4. Проверьте состояние через `GET /api/v1/game-servers/{serverId}/agent`. Текущие данные доступны через `GET /api/v1/game-servers/{serverId}/metrics/current` и `GET /api/v1/hosts/{hostId}/metrics/current`. Для истории используйте `/metrics/history` с `metricType`, `from` и `to`. Для изменения конфигурации сначала прочитайте `GET /api/v1/game-servers/{serverId}/config`, затем отправьте `PUT` с актуальным `expectedVersion`.
