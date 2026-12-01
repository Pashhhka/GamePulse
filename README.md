# GamePulse

GamePulse — проект мониторинга игровых серверов. Монорепозиторий содержит Backend на Java 21 и каркас Go Agent для Linux.

## Компоненты

| Путь | Назначение |
|---|---|
| `backend/` | Spring Boot, Maven Wrapper, Actuator, Flyway и интеграционные тесты с PostgreSQL |
| `agent/` | Go-модуль, точка входа `cmd/agent` и тесты команды `--version` |
| `compose.yaml` | Backend и PostgreSQL во внутренней сети Docker |
| `compose.local.yaml` | Локальный профиль со Swagger UI и доступом к PostgreSQL через DBeaver |
| `docs/api/openapi.yaml` | Контракт API, который использует Swagger UI |

## Локальный запуск в PowerShell

Запустите Docker Desktop в режиме Linux-контейнеров. В корне проекта скопируйте `.env.example` в `.env`, если файла ещё нет, и задайте `POSTGRES_PASSWORD` для локальной базы.

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
# Заполните POSTGRES_PASSWORD в .env, затем выполните следующие команды.
$gpCompose = @('-p', 'gamepulse-gp001', '-f', 'compose.yaml', '-f', 'compose.local.yaml')
docker compose @gpCompose config --quiet
docker compose @gpCompose up -d --build
curl.exe --retry 20 --retry-delay 2 --retry-connrefused --fail-with-body -H 'Accept: application/json' http://127.0.0.1:8080/actuator/health
```

Swagger UI доступен по адресу `http://127.0.0.1:8080/swagger-ui/index.html`. DBeaver подключается к `127.0.0.1:5433`, база и пользователь — `gamepulse`. Если порт `5433` занят, можно задать `GAMEPULSE_LOCAL_DB_PORT` в `.env`. Базовый `compose.yaml` не публикует порты. Подробные команды тестирования и подключения приведены в [инструкциях GP-001](docs/verification/GP-001.md).

## Документация

- [Требования MVP](docs/REQUIREMENTS.md) и [архитектура](docs/ARCHITECTURE.md)
- [Семантика API](docs/api/CONTRACTS.md) и [OpenAPI](docs/api/openapi.yaml)
- [Дорожная карта](docs/ROADMAP.md), [тестирование](docs/TESTING.md) и [статус](docs/STATUS.md)
