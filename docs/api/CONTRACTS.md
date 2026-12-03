# API: согласованный каркас

APPROVED — маршруты, модель авторизации и семантика. Примеры DTO не заменяют OpenAPI. Параметры пагинации и размеры — рабочие defaults, изменения согласовать.

## 2. Контракты HTTP API

APPROVED: префикс /api/v1, JSON, UTC ISO-8601, REST для ресурсов; команды enrollment/revoke/control допустимы как POST. Конкретные DTO, обязательность полей, enum и operationId уточнить в openapi.yaml до реализации. OpenAPI 3.1 при совместимости выбранного springdoc. Два securitySchemes HTTP bearer (UserJwt, AgentToken), enrollment и auth public. UserJwt не является OAuth2 flow. Схема enrollment token задается в request body. Не использовать коды успеха/ошибок произвольно.

### 2.1 Маршруты пользователя

| Method | Path (после /api/v1) | Назначение |
|---|---|---|
| POST | /auth/register | Регистрация, 201 |
| POST | /auth/login | JWT, 200 |
| GET | /auth/me | Данные текущего пользователя без секретов |
| GET, POST | /hosts | Список, создание |
| GET, PATCH, DELETE | /hosts/{hostId} | Чтение, изменение, удаление с ограничениями |
| GET, POST | /hosts/{hostId}/game-servers | Список/создание серверов хоста; при создании Agent PENDING и config атомарно |
| GET, PATCH, DELETE | /game-servers/{serverId} | Чтение/изменение/удаление; gameType и hostId неизменяемы |
| GET, PUT | /game-servers/{serverId}/config | Чтение/полная замена изменяемых параметров мониторинга, версионирование |
| GET | /game-servers/{serverId}/agent | Состояние агента и примененная версия без credentials |
| POST | /game-servers/{serverId}/agent/enrollment-token | Выдача/перевыпуск токена (при активных credentials сначала revoke) |
| POST | /game-servers/{serverId}/agent/revoke | Отзыв доступа, идемпотентное отключение |
| GET | /hosts/{hostId}/metrics/current | Текущие метрики хоста |
| GET | /game-servers/{serverId}/metrics/current | Текущие метрики игрового экземпляра |
| GET | /hosts/{hostId}/metrics/history | История metricType, from, to |
| GET | /game-servers/{serverId}/metrics/history | История metricType, from, to |

Удаление физическое по DOMAIN.md и утвержденному проекту БД. Для списков page/size (default 20, max 100); для истории один metricType, полуоткрытый интервал [from,to), не более 7 суток, сортировка по времени, ограничение max 121000 точек (7 суток при 5 с = 120960). При необходимости предусмотреть пагинацию истории; не обрезать молча. Актуальные показатели содержат recordedAt и признак/значение недоступности; устаревшие не выдавать за актуальные. Не смешивать значения host CPU и runtime CPU. Правила — в DATABASE.md.

Для GP-005 `GET /hosts/{hostId}/metrics/current` возвращает `activeSourceAgentId` — UUID текущего пригодного источника либо `null`. Текущая недоступная метрика содержит `value: null` и `recordedAt: null`. Семь суток по пять секунд дают 120960 плановых точек на ряд. Лимит 121000 оставляет небольшой запас для перенастройки и смены источника. При превышении лимита API возвращает 400, диапазон можно сузить.

### 2.2 Маршруты агента

В GP-004 выдача enrollment возвращает `201` и `Cache-Control: no-store`. Обмен через `/agent/enroll` возвращает `200`, `agentId`, постоянный токен и конфигурацию с тем же запретом кэширования. Control и config используют отдельную схему `AgentToken`. Устаревший `expectedVersion` в пользовательском PUT даёт `409 CONFIG_VERSION_CONFLICT` до проверки содержимого новой конфигурации. Отзыв идемпотентен и возвращает `204`. Состояние отозванного агента в деталях агента и сервера — `REVOKED`.

| Method | Path (после /api/v1) | Назначение |
|---|---|---|
| POST | /agent/enroll | Одноразовое подключение |
| POST | /agent/control | Heartbeat + polling + appliedConfigVersion, configStatus; возвращает desiredConfigVersion и monitoringEnabled |
| GET | /agent/config | Полная текущая конфигурация при старте или изменении версии |
| POST | /agent/metrics | Пакет числовых метрик и независимых состояний; 200 после фиксации |

Control работает независимо от мониторинга. Между штатными циклами агент ждёт 15 с. GET config вызывается при старте и изменении версии. Постоянный токен агента используется в control и config. Успешные аутентифицированные запросы control и GET config обновляют lastSeenAt серверным временем. При pause не отправлять метрики, продолжать control. Не открывать HTTP listener в агенте. Config response включает gameType из GameServer, version, intervalSeconds, monitoringEnabled, runtimeType и соответствующий runtimeConfig, gameConfig без секретов. PUT config проверяет неизменяемый gameType и обновляет версию только при изменении; для защиты от потерянных обновлений проверяется expectedVersion, при несовпадении возвращается 409.

### 2.3 Пример пакета

```json
{
  "configVersion": 3,
  "collectedAt": "2026-12-01T12:00:00Z",
  "hostMetrics": {"cpuUsage": 42.5, "memoryUsedBytes": 4294967296},
  "runtimeMetrics": {"cpuUsage": 20.3, "memoryUsedBytes": 2147483648},
  "gameMetrics": {"playersOnline": 15},
  "runtimeStatus": "RUNNING",
  "gameInterfaceStatus": "AVAILABLE"
}
```

Это частичный пакет. Полный каталог JSON: hostMetrics cpuUsage/memoryUsedBytes/memoryTotalBytes/diskUsedBytes/diskTotalBytes; runtimeMetrics cpuUsage/memoryUsedBytes; gameMetrics playersOnline/playersMax. Generic gameMetrics пустой/отсутствует, gameInterfaceStatus NOT_APPLICABLE. Отсутствующие числовые поля не заменять нулями. Запрещать неизвестные типы/невалидные значения; clock window по согласованному проекту БД. Метки времени относятся к циклу сбора. receivedAt добавляется сервером, не клиентом.

Backend принимает метрики Linux и runtime для Generic и Minecraft с `DOCKER` или `SYSTEMD`. Для Minecraft `gameConfig` содержит `address` и `port` локального SLP. Game Interface наблюдается независимо от runtime. При `AVAILABLE` корректные целочисленные `playersOnline` и `playersMax` передаются независимо, включая ноль. Остальные состояния допускают только пустой или отсутствующий `gameMetrics`. Приём метрик не меняет `lastSeenAt`. Управляющий обмен обновляет доступность агента, а свежесть метрик определяется собственными временными отметками.

Для Minecraft `current` включает `PLAYERS_ONLINE` и `PLAYERS_MAX`. Значение доступно только из последнего свежего наблюдения `AVAILABLE` действующей версии. При потере игрового интерфейса, частичном наблюдении или смене конфигурации отсутствующий показатель возвращается как `null`. Ранее записанные точки остаются в `history`.

Ответ после commit: {"accepted":true,"desiredConfigVersion":3,"monitoringEnabled":true}. accepted означает обработку валидного пакета, не сохранение каждой host-метрики (резервные данные игнорируются). Повторная отправка с прежним collectedAt не дублирует строки. Не обещать exactly-once transport. Политика stale config: 409 CONFIG_VERSION_MISMATCH, агент получает config, локально сохраняет прежнюю валидную конфигурацию при ошибке, сообщает ошибку через control, Backend не принимает метрики старой версии; при pause 409 MONITORING_PAUSED. Сохранять локальный кэш, но при подтвержденном конфликте/паузе не отправлять метрики до применения допустимой версии. Не повторять заведомо отклоненные пакеты, не накапливать историю.

### 2.4 Ошибки

| HTTP | Смысл |
|---|---|
| 200/201/204 | Успех / создание / успех без тела |
| 400 | Некорректные данные |
| 401 | Отсутствующие, недействительные, истекшие или отозванные credentials |
| 403 | Запрещенный тип субъекта/операция |
| 404 | Объект не найден или не принадлежит пользователю |
| 409 | Конфликт состояния, повторный email, machineId mismatch, устаревшая config |
| 413 | Превышение размера запроса |
| 429 | Ограничение частоты |
| 500 | Внутренняя ошибка без stack trace в ответе |

Ошибки возвращаются в `application/problem+json` по RFC 9457 со стабильным полем `code`. При валидации допустим список безопасных ошибок в поле `errors`. Для login/enroll не раскрывается существование учётной записи или токена. Секреты не возвращаются в ошибках. Клиент повторяет сетевые сбои, 5xx и 429 с ограниченной задержкой. Для 400 и 409 клиент учитывает `code`. Агент при 401 останавливает передачу до исправления credentials. Ошибки 403 и 404 автоматически не повторяются.


## Уточнения контрактов
- Поля error code — стабильные машинные значения; 401 на недействительный enrollment не раскрывает существование токена. 409 machine mismatch после валидной аутентификации enrollment. 413 для чрезмерного тела. Применение конфигурации сообщается в control (appliedConfigVersion и configStatus); при failed сохраняется локальная последняя валидная версия, но Backend принимает только актуальную.
- Изменение конфигурации и отзыв/удаление согласовать с конкурентным приемом метрик. Версия увеличивается только при реальном изменении; запрет lost update через согласованный version check. Пауза останавливает сбор, control остается доступен. При возобновлении получить и применить актуальную версию.
- Не обещать идемпотентность всех POST: enrollment одноразовый, регистрация пользователя уникальна, metrics дедуп по ключу измерения. Принятые точки дедуплицировать по ключу измерения.
- Полные request/response schemas, обязательность, ограничения строк, enum, error examples и operationId в docs/api/openapi.yaml уточняются непосредственно перед соответствующим этапом. Обязательное ревью и валидация YAML до написания обработчиков. Не выдавать пример JSON за готовую спецификацию.
