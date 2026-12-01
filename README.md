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

Запустите Docker Desktop в режиме Linux-контейнеров. Подготовьте пароль PostgreSQL и один раз сохраните JWT-ключ в локальном `.env` по [инструкции GP-002](docs/verification/GP-002.md#запуск-для-ручной-проверки). Если работает предыдущий Compose-проект, сначала проверьте [условия перехода](docs/verification/GP-002.md#переход-на-gamepulse-local).

```powershell
$gpCompose = @('-p', 'gamepulse-local', '-f', 'compose.yaml', '-f', 'compose.local.yaml')
docker compose @gpCompose up -d --wait db
if ($LASTEXITCODE -ne 0) { throw 'Сначала устраните ошибку запуска PostgreSQL' }
docker compose @gpCompose up -d --build backend
if ($LASTEXITCODE -ne 0) { throw 'Проверьте состояние Backend в Compose' }
curl.exe --retry 20 --retry-delay 2 --retry-connrefused --fail-with-body -H 'Accept: application/json' http://127.0.0.1:8080/actuator/health
```

Swagger UI доступен по адресу `http://127.0.0.1:8080/swagger-ui/index.html`. DBeaver подключается к `127.0.0.1:5433`, база и пользователь — `gamepulse`. Если порт `5433` занят, можно задать `GAMEPULSE_LOCAL_DB_PORT` в `.env`. Базовый `compose.yaml` не публикует порты. Подробные команды подключения приведены в [инструкции GP-001](docs/verification/GP-001.md).

Смена JWT-ключа делает старые токены недействительными. Для запуска Backend из IDE см. [инструкцию IntelliJ IDEA](docs/verification/GP-002.md#запуск-backend-в-intellij-idea).

## Документация

- [Требования MVP](docs/REQUIREMENTS.md) и [архитектура](docs/ARCHITECTURE.md)
- [Семантика API](docs/api/CONTRACTS.md) и [OpenAPI](docs/api/openapi.yaml)
- [Дорожная карта](docs/ROADMAP.md), [тестирование](docs/TESTING.md) и [статус](docs/STATUS.md)
- [Проверка регистрации и входа](docs/verification/GP-002.md)
