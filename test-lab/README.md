# Локальное тестовое окружение GamePulse

Здесь находятся материалы локальной проверки [подключения агента](postman/GP-004.postman_collection.json) и [мониторинга](postman/GP-005.postman_collection.json).

Для исполнения агента подходит Ubuntu в WSL 2. Исходный код и команды сборки находятся в [каталоге agent](../agent/README.md#сборка). Бинарник собирается в `agent/bin/gamepulse-agent`. Локальные данные экземпляров храните в приватном каталоге на Linux-файловой системе, вне `test-lab` и Git.

## Generic Docker

1. Из корня проекта запустите два тестовых контейнера. Каждый использует BusyBox фиксированной версии, заполняет небольшой tmpfs и периодически выполняет ограниченную работу CPU.

   ```sh
   docker compose -f test-lab/compose.monitoring.yaml up -d
   ```

2. Проверьте состояние. Ожидаются два работающих контейнера `gamepulse-generic-a` и `gamepulse-generic-b`. Эти имена используются в селекторах игровых серверов.

   ```sh
   docker compose -f test-lab/compose.monitoring.yaml ps -a
   ```

3. После проверки остановите контейнеры.

   ```sh
   docker compose -f test-lab/compose.monitoring.yaml stop
   ```

Агент запускается напрямую по [руководству агента](../agent/README.md). Сценарии подключения и управления описаны в [GP-004](../docs/verification/GP-004.md), пять сценариев мониторинга и границы проверки WSL — в [GP-005](../docs/verification/GP-005.md).


На промежуточных этапах агенты и тестовые systemd-службы работают в Ubuntu WSL, а Compose и тестовые контейнеры — в Docker Desktop. Корневая ФС и контейнерные показатели относятся к разным Linux-окружениям. Итоговая приёмка проверяет агент и Docker Engine в одной Linux-среде. См. [критерии испытаний](../docs/TESTING.md#среды-и-итоговая-приёмка-gp-012).

## Generic Systemd

Агент и временная служба запускаются в отдельном Ubuntu WSL 2 `GamePulse-TestLab`. Backend и PostgreSQL остаются в Docker Desktop.

**Первый запуск.** Выполните [однократную подготовку WSL и сборку агента в Ubuntu разработки](GamePulse-TestLab.md). Из Windows PowerShell в корне репозитория передайте бинарник:

```powershell
.\test-lab\TestLab.ps1 UpdateAgent
```

**Повторный запуск.** Откройте терминал стенда, если он ещё закрыт. Оставьте его открытым, а из отдельного PowerShell в корне проекта выполните команды запуска и проверки:

```powershell
wsl.exe -d GamePulse-TestLab -u gamepulse --cd /home/gamepulse
```

```powershell
.\test-lab\TestLab.ps1 Start
.\test-lab\TestLab.ps1 Check
```

При `Ready` перейдите к [ручной приёмке GP-006](../docs/verification/GP-006.md) и [Postman-коллекции](postman/GP-006.postman_collection.json). После сценариев остановите агент и выполните [очистку](GamePulse-TestLab.md#очистка-и-повторное-использование). Стенд переиспользуется для GP-007.

## Minecraft Paper

Используется Paper Java 1.21.11 build 132. Скрипт загружает и проверяет JAR один раз. Systemd и Docker используют раздельные каталоги мира, конфигурации и EULA. Файлы находятся в Linux-дистрибутиве или в `%LOCALAPPDATA%\GamePulse-TestLab\paper`.

### Первый запуск

1. Если GamePulse-TestLab ещё не подготовлен, выполните [однократную установку WSL](GamePulse-TestLab.md). Для systemd внутри **GamePulse-TestLab** нужен `openjdk-21-jre-headless`. При отсутствии Java установите её из **Windows PowerShell**.

   ```powershell
   wsl.exe -d GamePulse-TestLab -u root --exec apt-get update
   wsl.exe -d GamePulse-TestLab -u root --exec apt-get install -y --no-install-recommends openjdk-21-jre-headless
   ```

2. Соберите агент в Ubuntu разработки и передайте готовый бинарник через `.\test-lab\TestLab.ps1 UpdateAgent` из корня репозитория.
3. Ознакомьтесь с [Minecraft EULA](https://www.minecraft.net/en-us/eula). Если принимаете условия, укажите `-AcceptEula` при первом запуске выбранного экземпляра в **Windows PowerShell**.

   ```powershell
   .\test-lab\Paper.ps1 Start Systemd -AcceptEula
   ```

   Для Docker используйте `Start Docker -AcceptEula`. Если агент Docker будет работать из GamePulse-TestLab, в Docker Desktop откройте **Settings → Resources → WSL Integration**, включите только `GamePulse-TestLab` в списке и примените настройки. Под обычным пользователем выполните `docker inspect gamepulse-paper --format '{{.State.Running}}'`. Ожидается `true`.

### Повторный запуск и остановка

Из **Windows PowerShell** в корне проекта:

```powershell
.\test-lab\Paper.ps1 Start Systemd
.\test-lab\Paper.ps1 Status Systemd
Test-NetConnection 127.0.0.1 -Port 25565 -InformationLevel Quiet
```

После готовности выполните [ручные сценарии GP-007](../docs/verification/GP-007.md). Для отдельного Docker-прогона выберите `Docker` в тех же командах. Порт SLP для Docker — `127.0.0.1:25566`, для systemd — `127.0.0.1:25565`. Имена контейнера и службы задаются через Postman в конфигурации Backend.

После проверки выполните `.\test-lab\Paper.ps1 Stop Systemd` либо `.\test-lab\Paper.ps1 Stop Docker`. Скрипт останавливает выбранный экземпляр. Локальные миры и EULA можно переиспользовать. В Docker-прогоне системные метрики относятся к WSL агента, контейнерные — к Docker Desktop. Общее Linux-окружение проверяется в GP-012.
