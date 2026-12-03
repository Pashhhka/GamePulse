# Установка Backend

Основной маршрут рассчитан на **Windows 11 x64** с аппаратной виртуализацией, WSL 2 и Docker Desktop в режиме Linux-контейнеров. В документации Docker для WSL 2 указаны Windows 11 от 23H2 и WSL от 2.1.5. Используйте обслуживаемый выпуск Windows, поддерживаемый Docker Desktop. На существующем стенде использовались WSL 3.0.5.0, Docker Engine 29.2.1 и Docker Compose 5.0.2. Установка по этому руководству на отдельной чистой машине пока не подтверждена. [WSL](https://learn.microsoft.com/windows/wsl/install) · [Системные требования Docker Desktop](https://docs.docker.com/desktop/setup/install/windows-install/)

| Задача | Что установить |
| --- | --- |
| Локальный Backend из исходников в Docker | Git для клонирования, WSL 2, Docker Desktop с Compose. Java и Maven используются внутри сборочного образа, PostgreSQL запускается контейнером. |
| Сборка и тесты Backend на Windows | JDK 21, Maven Wrapper из репозитория. Интеграционные тесты также требуют работающий Docker Engine. |
| Сборка агента | Linux amd64 и Go 1.27.4. Для запуска готового Linux-бинарника SDK не требуется. |
| Проверка пользовательского API | Браузер для Swagger UI. Postman нужен для готовых сценариев стенда. |

## Подготовить Windows

1. Если WSL отсутствует, в **Windows PowerShell от администратора** выполните `wsl --install --no-distribution` и перезагрузите Windows. Затем выполните `wsl --update` и `wsl --status`. Для запуска Backend в Docker отдельную Ubuntu можно не устанавливать. [Инструкция Microsoft](https://learn.microsoft.com/windows/wsl/install)
2. Установите [Git for Windows](https://git-scm.com/install/windows) с доступом команды `git` из терминала. Установите и запустите [Docker Desktop](https://docs.docker.com/desktop/setup/install/windows-install/) с WSL 2 и Linux-контейнерами. Первый запуск требует доступа к реестру контейнеров и Maven Central.
3. В новом **Windows PowerShell** проверьте:

   ```powershell
   git --version
   wsl --version
   docker version
   docker compose version
   ```

   `docker version` должен показать секции Client и Server. Если Linux Engine недоступен, проверьте, что Docker Desktop запущен и работает с Linux-контейнерами.

## Выбрать версию и клонировать

Для документации ветки разработки:

```powershell
git clone --branch develop https://github.com/Pashhhka/GamePulse.git
Set-Location GamePulse
git rev-parse --short HEAD
```

Для опубликованной версии выберите существующий тег на [странице тегов](https://github.com/Pashhhka/GamePulse/tags), передайте его вместо `develop` и откройте README именно из выбранной версии. Состав возможностей и инструкции для разных ревизий могут различаться.

## Создать .env

Из **Windows PowerShell в корне проекта**. При повторном запуске сохраните существующий `.env`:

```powershell
Copy-Item .env.example .env
notepad .env
```

В приватном терминале сгенерируйте пароль PostgreSQL и ключ подписи JWT:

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

Первый результат запишите в `POSTGRES_PASSWORD`, второй — в `GAMEPULSE_JWT_SECRET`. Не добавляйте `.env` в Git. Пароль PostgreSQL при создании тома становится паролем учётной записи внутри БД. Изменение файла само по себе его в существующем томе не меняет. Замена ключа JWT делает прежние JWT недействительными.

## Запустить и проверить

Из корня проекта, где лежит `.env`:

```powershell
docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml up -d --build
docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml ps -a
docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml logs --tail 100 backend
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
```

Ожидается работающий Backend, здоровый контейнер `db` и ответ health со статусом `UP`. В журнале Backend проверьте сообщения Flyway об успешном применении миграций либо об уже актуальной схеме. Для дополнительной сверки истории миграций выполните:

```powershell
docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml exec -T db psql -U gamepulse -d gamepulse -c "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;"
```

На этой ревизии ожидаются V1–V6, у всех `success = t`. Откройте [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html). Backend слушает `127.0.0.1:8080`, PostgreSQL по умолчанию опубликован на `127.0.0.1:5433`. Swagger включён профилем `local`.

## Повторный запуск и остановка

Всегда используйте проект `gamepulse-local` и оба Compose-файла из того же каталога:

```powershell
docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml stop
docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml up -d
```

После изменений исходников повторите `up -d --build`. Для просмотра журнала используйте `logs --tail 100 backend` или `logs --tail 100 db` с теми же параметрами. `down` удаляет контейнеры и сеть проекта, а именованный том PostgreSQL остаётся. `down -v` удаляет том вместе с данными. Для обычной остановки используйте `stop`.

| Симптом | Проверка |
| --- | --- |
| Compose требует переменную | Проверьте наличие `.env` в корне и пустые значения. Не публикуйте вывод Compose с подставленными секретами. |
| Порт PostgreSQL занят | Задайте свободный `GAMEPULSE_LOCAL_DB_PORT` в `.env` и повторите Compose. |
| Порт Backend занят | Найдите слушатель через `Get-NetTCPConnection -LocalPort 8080 -State Listen` и освободите порт для стандартного стенда. |
| БД запустилась, а Backend завершился | Просмотрите журналы обоих сервисов. Проверьте пароль существующего тома и результат Flyway. |
| Health работает в Windows, но недоступен в WSL | Проверьте loopback в нужном дистрибутиве по [инструкции стенда](../../test-lab/README.md#проверить-готовность). |

## Локальная Java-сборка

Установите [JDK 21](https://adoptium.net/temurin/releases/?version=21). В новом PowerShell проверьте `java -version` и `javac -version`. Если Wrapper не находит JDK, установите `JAVA_HOME` в каталог JDK без суффикса `bin`, добавьте `%JAVA_HOME%\bin` в PATH и откройте новый терминал. Установку отдельного Maven заменяет Wrapper из проекта. Команды сборки и тестов приведены в [руководстве разработки](../DEVELOPMENT.md).
