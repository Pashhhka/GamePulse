# Backend: модульный монолит и Clean Architecture
APPROVED — шесть решений архитектуры Backend.

| Модуль / пакет-кандидат | Ответственность | FR |
|---|---|---|
| Identity / identity | User, регистрация/вход, JWT, password hashing, principal | 01 |
| Inventory / inventory | Host, GameServer, CRUD, владение, проверка machineId | 02 |
| Agent Management / agent | Agent, enrollment, opaque credentials, MonitoringConfig, доступность агента | 03,04,10 |
| Monitoring / monitoring | Валидация/прием метрик, выбор источника хоста, текущие/исторические данные, retention, runtime/game states | 06,09,10 |
| Analytics / analytics | MonitoringGroup, членство, уникальные Host группы, суммирование/усреднение | 07,08 |
| Notification / notification | Внутренние уведомления по переходам состояний, список/прочтение | 10 |
FR-05 реализует Go Agent. Identity определяет субъект; каждый сценарий проверяет права на ресурс. MonitoringConfig принадлежит GameServer, управляется Agent Management.

## Правила слоев

В GP-004 `AgentOperations` в bootstrap координирует публичные порты inventory и agent. Изменяющие операции берут блокировки в порядке Host → GameServer → Agent → enrollment или конфигурация. Конкурентное удаление сервера блокирует GameServer и каскадно удаляет дочерние записи. Повторная проверка после блокировок исключает восстановление старого доступа. Селектор и версия конфигурации изменяются в одной транзакции.
- package-by-feature, внутри модуля domain/application/infrastructure/api. Domain — чистые Java-сущности и предметные инварианты. Application — сценарии и порты (репозитории, внешние зависимости), использует domain. Infrastructure — адаптеры JPA/JDBC, мапперы, реализации портов. API — контроллеры, DTO, валидация, преобразование ошибок. Внешние слои зависят от внутренних, не наоборот.
- Domain и JPA entities разделены. DTO не являются domain/JPA entities. Простые CRUD объединять в прикладных сервисах; сложные сценарии выделять. Не создавать интерфейс для каждого сервиса без смысла. Не подключать MapStruct, Spring Modulith, ArchUnit без согласования (ArchUnit явно исключен).
- Межмодульные вызовы только через публичные прикладные интерфейсы; не импортировать чужие внутренние репозитории/сущности persistence. Нет брокера. Уведомления по переходам состояния и периодической проверке; без полноценной событийной архитектуры. Допустима координация прикладного сценария, но избегать циклов.
- Транзакция охватывает согласованную бизнес-операцию, управление транзакциями во внешнем Spring-слое. Конкретная композиция и границы транзакций OPEN; обеспечить конкурентную целостность (ограничения БД, транзакции).
- Один DataSource с HikariCP; JPA для предметных данных; JdbcTemplate для метрик и аналитических запросов; Flyway управляет схемой. Не делать сохранение одной транзакцией на каждое значение метрики.

## PROPOSED: структура пакетов
`com.gamepulse/{identity,inventory,agent,monitoring,analytics,notification,shared,bootstrap}`. Внутри модуля domain, application/port, infrastructure/persistence/{entity,repository,adapter,mapper}, api/dto. Не создавать пустые пакеты ради структуры. shared — только действительно общие типы, bootstrap — связывание зависимостей.

## PROPOSED: направления межмодульных вызовов
Agent Management → Inventory (проверка объекта/хоста); Monitoring → Agent Management (principal, конфигурация), Inventory (контекст объекта); Analytics → Inventory и Monitoring (группа, данные); Notification получает сведения о переходах из Agent Management/Monitoring. Конкретная композиция уточняется перед реализацией. Рабочий вариант: внешний orchestration/composition в bootstrap вызывает публичные порты для атомарных операций создания/удаления; Inventory не импортирует Agent Management, если Agent Management уже зависит от Inventory. Notification предоставляет принимающий переход порт; не создавать обратный вызов Notification → вызывающий модуль. Выбрать и показать ациклический граф зависимостей перед реализацией. Не вводить брокеры или полноценную событийную архитектуру.
