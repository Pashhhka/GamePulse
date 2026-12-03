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
