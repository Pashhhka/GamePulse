# REST API

[OpenAPI 3.1](openapi.yaml) — источник маршрутов, схем, статусов HTTP и требований авторизации. В локальном профиле доступен [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html), спецификация загружается с `/openapi.yaml`.

## Пользовательские операции

1. Проверьте `GET /actuator/health`.
2. Зарегистрируйтесь через `POST /api/v1/auth/register`, затем войдите через `POST /api/v1/auth/login`. Укажите полученный `accessToken` в **Authorize → UserJwt**. `GET /api/v1/auth/me` читает профиль.
3. Работайте с ресурсами через `/api/v1/hosts`, `/api/v1/hosts/{hostId}/game-servers` и `/api/v1/game-servers/{serverId}`. [Примеры регистрации](../guides/monitored-servers.md)
4. У GameServer доступна административная выдача токена, состояние и отзыв в `/agent`, а также чтение и изменение `/config`. Для `PUT /config` читайте текущую `version` и передавайте её как `expectedVersion`. При конфликте версии перечитайте настройки.
5. Используйте суффиксы `/metrics/current` и `/metrics/history` у Host или GameServer. Для истории передайте `metricType`, `from`, `to` в UTC. Текущая метрика с `null` недоступна. Числовой ноль является измерением.

## Агентские операции

Агент сам вызывает enrollment, control, config и metrics из раздела `/api/v1/agent`. Пользовательский JWT и токен агента применяются к разным операциям. Приём метрик требует актуальную версию конфигурации и включённый сбор. Ошибки API возвращаются со стабильным полем `code` в Problem Details.

[Модель актуальности и хранения](../architecture/monitoring-and-storage.md) · [Коллекция Postman и демонстрация](../../test-lab/README.md)
