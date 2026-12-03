# GamePulse

GamePulse помогает администраторам регистрировать выделенные игровые серверы и наблюдать за их доступностью и ресурсами. Backend выдаёт конфигурацию и принимает данные от Linux-агентов. Текущие значения и история доступны через REST API.

- **Generic Docker и systemd.** Состояние запуска, CPU и RAM игрового процесса или контейнера.
- **Minecraft Java Edition.** Те же показатели для Docker и systemd, состояние игрового интерфейса и число игроков через Server List Ping (SLP).
- **Linux-хост.** CPU, оперативная память и корневая файловая система. Несколько агентов могут наблюдать разные серверы на одном хосте. Backend выбирает один активный источник метрик хоста.

Backend — Java 21 и Spring Boot. PostgreSQL хранит инвентарь, конфигурацию и временные ряды. Отдельный агент на Go работает на Linux amd64, получает конфигурацию и отправляет heartbeat и метрики исходящими запросами. Для локального запуска Backend на Windows нужны Git, WSL 2 и Docker Desktop с Linux-контейнерами.

## Быстрый запуск Backend

1. Склонируйте нужную версию. Установку инструментов и выбор ветки или тега описывает [руководство Backend](docs/guides/backend-installation.md).
2. В корне репозитория создайте `.env` по образцу [`.env.example`](.env.example). Заполните собственный пароль PostgreSQL и ключ JWT, следуя [инструкции по генерации](docs/guides/backend-installation.md#создать-env).
3. Из корня проекта запустите:

   ```powershell
   docker compose -p gamepulse-local -f compose.yaml -f compose.local.yaml up -d --build
   Invoke-RestMethod http://127.0.0.1:8080/actuator/health
   ```

   Дождитесь статуса `UP` и откройте [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html).

## Руководства

- [Установить Backend на чистом компьютере](docs/guides/backend-installation.md)
- [Установить и запустить агент на Linux](agent/README.md)
- [Выбрать наблюдаемый Docker-контейнер или systemd-службу](docs/guides/monitored-servers.md)
- [Получить первые метрики в демонстрационном стенде Windows](test-lab/README.md)
- [Архитектура](docs/architecture/README.md), [REST API](docs/api/README.md), [разработка и проверки](docs/DEVELOPMENT.md), [изменения](CHANGELOG.md)

## Ограничения

Полноценный сбор ресурсов systemd рассчитан на cgroup v2. Docker требует доступ к Unix-сокету Engine. Minecraft использует локальный SLP. В стенде Windows системные метрики относятся к WSL-дистрибутиву агента, а контейнерные — к Docker Desktop. Compose описывает локальный запуск. Для удалённого Backend агенту требуется HTTPS с доверенным сертификатом.
