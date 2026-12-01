# GamePulse

GamePulse помогает администраторам вести инвентарь игровых серверов и управлять подключёнными к ним агентами. В текущей версии можно проверить, когда агент выходил на связь и какую конфигурацию принял.

## Возможности

- Регистрация, вход и управление собственными хостами и игровыми серверами.
- Подключение агента одноразовым токеном, отзыв доступа и повторное подключение.
- Настройка интервала и параметров мониторинга, пауза и возобновление, просмотр состояния агента и версии применённых настроек.

## Архитектура и стек

Администратор управляет ресурсами через REST API. Backend хранит учётные записи, инвентарь и настройки в PostgreSQL. Агент на Linux сам обращается к Backend, отправляет heartbeat и получает конфигурацию. Входящий порт агенту не нужен.

Backend использует Java 21, Spring Boot 4.2.0, Maven и Flyway. Docker Compose запускает Backend и PostgreSQL 18.7. Агент собирается Go 1.27.4 в бинарник для Linux amd64.

## Системные требования

- Для локального запуска Backend нужны Git, Docker с Linux-контейнерами и Docker Compose. Для первой сборки необходим доступ к реестрам образов и Maven-репозиториям.
- Для разработки и тестов Backend нужен JDK 21. Интеграционные тесты используют Docker.
- Для сборки агента нужен Go 1.27.4. Готовый бинарник работает на Linux x86-64, в том числе в Ubuntu WSL 2, без Go SDK.

## Быстрый старт

### 1. Клонируйте репозиторий

```sh
git clone https://github.com/Pashhhka/GamePulse.git
```

### 2. Откройте каталог проекта

```sh
cd GamePulse
```

Если основная ветка содержит предыдущий релиз, переключитесь на ветку с описанной здесь версией.

### 3. Создайте локальный файл настроек

При первой настройке скопируйте [.env.example](.env.example). Для существующей установки сохраните текущий `.env` и переходите к запуску Compose.

**PowerShell**

```powershell
Copy-Item .env.example .env
```

**Linux**

```sh
cp .env.example .env
chmod 600 .env
```

### 4. Сгенерируйте пароль базы и ключ JWT

Выполните один из вариантов. Первая строка вывода — пароль PostgreSQL, вторая — ключ JWT. Используйте приватный терминал.

**Windows PowerShell 5.1 или PowerShell 7**

```powershell
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$dbBytes = New-Object byte[] 24
$jwtBytes = New-Object byte[] 32
$rng.GetBytes($dbBytes)
$rng.GetBytes($jwtBytes)
$rng.Dispose()
[BitConverter]::ToString($dbBytes).Replace('-', '').ToLowerInvariant()
[Convert]::ToBase64String($jwtBytes)
```

**Linux с OpenSSL**

```sh
openssl rand -hex 24
openssl rand -base64 32
```

### 5. Заполните `.env`

Откройте `.env` в редакторе. Вставьте первую строку после `POSTGRES_PASSWORD=`, вторую — после `GAMEPULSE_JWT_SECRET=`. Сохраните файл для последующих запусков и держите его вне Git.

### 6. Запустите Backend и PostgreSQL

В Windows сначала запустите Docker Desktop в режиме Linux-контейнеров. Выполните из корня проекта:

```sh
docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml up -d --build
```

Во всех командах используйте один проект `gamepulse-local` и оба файла Compose. Локальный файл открывает Backend на `127.0.0.1:8080` и PostgreSQL на `127.0.0.1:5433`. Если порт базы занят, задайте свободный через `GAMEPULSE_LOCAL_DB_PORT` в `.env`.

### 7. Проверьте контейнеры

```sh
docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml ps -a
```

Оба сервиса должны работать, у `db` ожидается статус `healthy`. Если Backend завершился, посмотрите журналы по команде ниже.

### 8. Проверьте Backend

Откройте в браузере [страницу состояния Backend](http://127.0.0.1:8080/actuator/health). В ответе ожидается `"status": "UP"`.

### 9. Откройте Swagger UI

Перейдите в [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html). Выберите операцию, нажмите **Try it out**, заполните поля и нажмите **Execute**.

## Первые действия в Swagger

1. Зарегистрируйтесь через `POST /api/v1/auth/register`. Укажите `name`, `email` и пароль длиной от 12 символов до 72 байт UTF-8. Ожидается `201`.
2. Войдите через `POST /api/v1/auth/login` с теми же `email` и `password`. Скопируйте `accessToken` из ответа `200`. Нажмите **Authorize** и вставьте токен в поле `UserJwt` без префикса `Bearer`.
3. Создайте хост через `POST /api/v1/hosts` с телом `{"name":"Local Linux"}`. Сохраните `id` из ответа `201`.
4. Создайте игровой сервер через `POST /api/v1/hosts/{hostId}/game-servers`. Введите ID хоста и JSON ниже. Сохраните ID сервера из ответа `201`. Для примера контейнер запускать не требуется.

   ```json
   {
     "name": "Demo server",
     "gameType": "GENERIC",
     "monitoringConfig": {
       "runtimeType": "DOCKER",
       "runtimeConfig": {"containerName": "demo-server"}
     }
   }
   ```

5. Когда агент будет готов к подключению, вызовите `POST /api/v1/game-servers/{serverId}/agent/enrollment-token` с ID сервера. Из ответа `201` понадобится поле `enrollmentToken`. Оно действует 15 минут.
6. Выполните [первоначальное подключение агента](agent/README.md#первоначальное-подключение). Если бинарника ещё нет, начните со [сборки](agent/README.md#сборка).

## Управление приложением

Выполняйте команды из корня проекта.

| Действие | Команда |
| --- | --- |
| Запуск | `docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml up -d` |
| Остановка | `docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml stop` |
| Перезапуск Backend | `docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml restart backend` |
| Состояние | `docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml ps -a` |
| Журналы | `docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml logs -f backend db` |
| Пересборка и запуск Backend | `docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml up -d --build backend` |

Данные PostgreSQL хранятся в именованном томе проекта. Остановка, обычный `down` и пересоздание контейнеров сохраняют данные. `down --volumes` удаляет том вместе с базой. Смена JWT-ключа делает прежние JWT недействительными. Изменение пароля в `.env` само по себе не меняет пароль существующей базы.

## REST API

Локальный базовый адрес — `http://127.0.0.1:8080/api/v1`. Swagger использует [OpenAPI](docs/api/openapi.yaml), доступный в локальном профиле по `/openapi.yaml`. Пользователь управляет ресурсами с JWT. Агент обменивает одноразовый токен на собственные credentials для управляющих запросов.

## Тестирование

Для Backend откройте каталог `backend`. В PowerShell используйте Maven Wrapper:

```powershell
.\mvnw.cmd clean verify
```

В Linux с установленным Maven 3.9.16:

```sh
mvn clean verify
```

Для тестов Go откройте каталог `agent` в Linux или WSL:

```sh
go test ./...
```

Для [сборки агента](agent/README.md#сборка) используется отдельная команда `sh build.sh`. Она не запускает тесты. Материалы ручных проверок собраны в [test-lab](test-lab/README.md).

## Структура репозитория

| Путь | Содержимое |
| --- | --- |
| `backend/` | Backend, миграции и тесты |
| `agent/` | Исходный код агента и скрипт сборки |
| `docs/api/` | OpenAPI и описание контрактов |
| `docs/verification/` | Сценарии ручной приёмки |
| `test-lab/` | Материалы локального тестового окружения |

## Документация

- [Руководство агента](agent/README.md)
- [Контракты API](docs/api/README.md)
- [Техническая архитектура](docs/ARCHITECTURE.md)
- [Тестирование](docs/TESTING.md)

## Ограничения текущей версии

Управление выполняется через API и Swagger. Состояние агента отражает его связь с Backend. Сбор метрик, определение состояния игровых процессов, игровые адаптеры, аналитика и уведомления пока отсутствуют.
