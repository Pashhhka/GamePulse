# Предметная модель

## APPROVED: инварианты и решения
- User владеет Host и MonitoringGroup. GameServer принадлежит одному Host; Agent связан с одним GameServer; hostId у Agent не дублируется. Владение GameServer/Agent определяется через Host. Группы M:N только с GameServer того же владельца.
- MonitoringConfig принадлежит GameServer, а не Agent. gameType неизменяем после регистрации (MINECRAFT/GENERIC).
- Запись Agent создается до подключения в PENDING. У GameServer ровно одна запись Agent, создаваемая вместе с GameServer и MonitoringConfig; токен до подключения отсутствует. Повторное подключение той же записи после отзыва разрешено. Функциональность замены с сохранением истории отложена, но модель не связывает метрики с агентом как единственным владельцем ряда.
- Проверять производный Linux machineId: при первом подключении привязать идентификатор к Host; последующие агенты этого хоста должны совпадать. Не доверять machineId как доказательству владения; не отправлять сырой machine-id, предпочтителен app-specific производный идентификатор. Производный machineId уникален среди привязанных Host одного владельца; точная процедура генерации уточняется при реализации.
- Физическое удаление, без корзины/архива: группу можно удалить независимо; удаление GameServer удаляет его конфигурацию, агент/учетные данные, членство, игровые метрики; Host удаляется только при отсутствии GameServer (с очисткой его истории). Отключение Agent отзывает доступ, не удаляет историю и не завершает процесс ОС. Ссылки уведомлений на удаленные объекты обнуляются, текст и тип сохраняются; конкурентные удаления защищены транзакциями.
- Состояния Agent, Runtime и Game Interface независимы. Недоступный агент не доказывает остановку процесса. UNKNOWN для устаревшего состояния, Generic — NOT_APPLICABLE для игрового интерфейса. Ошибка конфигурации отдельно от статуса соединения.

## PROPOSED: поля предметных объектов
Имена ниже — смысловая модель, не окончательные классы/SQL; типы, nullable, размеры, уникальность, идентификаторы уточняются в БД. UUID — кандидат, не обязательное решение. Секреты относятся к технической модели, не выдаются в DTO.

| Объект | Поля-кандидаты и смысл |
|---|---|
| User | id, email (unique), name, passwordHash, createdAt |
| Host | id, ownerId, name, description (optional), machineId (до первого подключения отсутствует), hostname, os, createdAt |
| GameServer | id, hostId, name, description (optional), gameType, createdAt |
| Agent | id, gameServerId, credentialHash (до регистрации отсутствует), version (версия программы), lastSeenAt, registeredAt (подключение), enabled (доступ); различать создание/подключение; appliedConfigVersion и результат применения нужны логически |
| MonitoringConfig | gameServerId, version, collectionInterval, monitoringEnabled, runtimeType, runtimeConfig, gameConfig, updatedAt |
| MonitoringGroup | id, ownerId, name, description (optional), createdAt; членство в отдельной связи |
| MetricSeries | id, наблюдаемый Host либо GameServer, metricType; утверждена модель временных рядов |
| MetricSample | seriesId, recordedAt, value, receivedAt, sourceAgentId (nullable); PK seriesId + recordedAt |
| Notification | id, userId, type, message, createdAt, readAt (null до прочтения); необязательная ссылка на объект; правила переходов в DATABASE.md |

## Связи (концептуальные)
User 1 → 0..* Host; User 1 → 0..* MonitoringGroup; Host 1 → 0..* GameServer; GameServer 1 → 1 Agent (создаются атомарно с конфигурацией); GameServer 1 → 1 MonitoringConfig; MonitoringGroup * ↔ * GameServer; User 1 → 0..* Notification. Метрики принадлежат Host/GameServer, а не группе и не Agent; MetricSeries 1 → 0..* MetricSample. Группа не хранит независимую копию метрик.

## APPROVED: поведение
- Agent: PENDING, ONLINE, OFFLINE, REVOKED. Согласованное уточнение GP-004 закрепляет REVOKED как состояние отзыва доступа. Пауза мониторинга и результат применения конфигурации независимы от доступности. Runtime: RUNNING, STOPPED, UNKNOWN. Game Interface: AVAILABLE, UNAVAILABLE, UNKNOWN, NOT_APPLICABLE. Heartbeat 15 с, timeout 45 с, свежесть состояний/метрик 3 интервала сбора.
- MonitoringConfig: номер версии увеличивается при изменении; текущая желаемая конфигурация + последняя примененная версия, полную историю конфигураций не хранить в MVP. При некорректной новой версии сохранять последнюю корректную и сообщать ошибку. Backend принимает только текущую версию; при известном конфликте агент приостанавливает отправку до успешного применения.
- RuntimeType DOCKER: containerName; SYSTEMD: unitName. GameConfig MINECRAFT: address/port, rconEnabled/rconPort; Generic без игровых настроек. Пароль RCON только локально. Не дублировать gameType как независимый изменяемый источник истины.
- В GP-003 у селектора удаляются внешние пробелы, регистр сохраняется. Docker `containerName` содержит 2–255 ASCII-символов по шаблону `^[a-zA-Z0-9][a-zA-Z0-9_.-]+$`. Максимум 255 — ограничение GamePulse. SYSTEMD принимает конкретное имя `.service` до 255 ASCII-символов. Поддерживаются буквы, цифры, `_ . : -` и один `@` с непустым именем экземпляра, например `minecraft@survival.service`. Шаблоны без экземпляра, escape-последовательности, пути и маски не поддерживаются. Теги Host в GP-003 отсутствуют.
- Уведомления по переходам AGENT_OFFLINE/RECOVERED, GAME_SERVER_UNAVAILABLE/RECOVERED; конкретные состояния и правила подавления повторов в DATABASE.md. Не генерировать уведомление на каждый пакет.
- Токены регистрации и прочие вспомогательные объекты — технические сущности; модель в SECURITY/DATABASE; точные DDL в миграциях.
