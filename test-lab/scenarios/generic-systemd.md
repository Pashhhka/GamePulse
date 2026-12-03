# Generic systemd

Выполните [общую подготовку](../README.md) и войдите в Postman. Используйте папку **Функциональные сценарии → Generic systemd**.

## Первый запуск

В **Windows PowerShell из корня проекта**:

```powershell
.\test-lab\TestLab.ps1 StartGeneric
.\test-lab\TestLab.ps1 StatusGeneric
```

Ожидается `active (running)`. Скрипт устанавливает `systemd/workload.sh` в `/run/gamepulse-generic-fixture/`, а unit из `systemd/gamepulse-systemd-fixture.service` — в `/run/systemd/system/`. Служба с `DynamicUser=yes` выделяет память и периодически нагружает CPU. Установка временная, после остановки WSL повторите `StartGeneric`.

В Postman выполните **Создать тестовый Host → Создать GameServer → Выдать одноразовый токен**. Для этого сценария используется `SYSTEMD` и `runtimeConfig.unitName=gamepulse-systemd-fixture.service`. В **GamePulse-TestLab** под пользователем `gamepulse` выполните команды ниже. После `enroll` вставьте токен в скрытое приглашение, дождитесь подтверждения и только затем запускайте `run`.

```sh
data="$HOME/.local/state/gamepulse/generic-systemd"
install -d -m 0700 "$data"
"$HOME/.local/bin/gamepulse-agent" enroll --backend http://127.0.0.1:8080 --allow-local-http --data-dir "$data"
"$HOME/.local/bin/gamepulse-agent" run --data-dir "$data"
```

В Postman повторяйте **Agent ONLINE**, пока агент не применит конфигурацию. Через два интервала выполните **Текущие метрики хоста**, **Текущие метрики сервера**, **История CPU_USAGE** и **История MEMORY_USED_BYTES**. Ожидаются пригодный источник хоста, `RUNNING`, `NOT_APPLICABLE` и числовые CPU/RAM.

## Остановка и повторный запуск

Остановите нагрузку командой `wsl.exe -d GamePulse-TestLab -u root --exec systemctl stop gamepulse-systemd-fixture.service` из Windows PowerShell. Если агент продолжает работать, после следующего наблюдения запрос **Runtime остановлен** подтвердит `STOPPED`. Для перезапуска повторите команды запуска нагрузки. При необходимости запустите агент прежней командой `run` с прежним каталогом данных. Новый токен нужен только для новой регистрации или после отзыва. Обновление бинарника описано в [общей инструкции](../README.md#3-получить-и-установить-агент).

Для демонстрации паузы выполните **Прочитать конфигурацию → Пауза**. Проверьте heartbeat через **Agent ONLINE** и состояние через **Текущие метрики на паузе**. Затем выполните **Возобновить → Метрики после возобновления**.

## Очистка

Остановите агент через Ctrl+C. В **Очистка → Generic systemd** удалите GameServer, затем Host. В Windows PowerShell из корня выполните `.\test-lab\TestLab.ps1 CleanGeneric`. Скрипт остановит службу и удалит её временные файлы. Если начнёте новый прогон после удаления GameServer, выберите новый приватный каталог, например `generic-systemd-second`, или удалите каталог только завершённого экземпляра после проверки его имени.
