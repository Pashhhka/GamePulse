# Generic Docker

Выполните [общую подготовку](../README.md) и войдите в Postman. Используйте папку **Функциональные сценарии → Generic Docker**.

## Первый запуск

В **Windows PowerShell из корня проекта** запустите контейнер A:

```powershell
docker compose -f test-lab/compose.monitoring.yaml up -d generic-a
docker compose -f test-lab/compose.monitoring.yaml ps
```

Контейнер `gamepulse-generic-a` на BusyBox 1.37.0 выделяет небольшой файл в tmpfs и периодически загружает CPU. Образ скачивается при первом запуске. В **GamePulse-TestLab** проверьте `docker --host unix:///var/run/docker.sock inspect --format '{{.State.Running}}' gamepulse-generic-a`. Ожидается `true`.

В Postman выполните **Создать тестовый Host → Создать GameServer → Выдать одноразовый токен**. Для этого сценария используется `DOCKER` и `runtimeConfig.containerName=gamepulse-generic-a`. В **GamePulse-TestLab** под пользователем `gamepulse` выполните команды ниже. После `enroll` вставьте токен в скрытое приглашение, дождитесь подтверждения и только затем запускайте `run`.

```sh
data="$HOME/.local/state/gamepulse/generic-docker"
install -d -m 0700 "$data"
"$HOME/.local/bin/gamepulse-agent" enroll --backend http://127.0.0.1:8080 --allow-local-http --data-dir "$data"
"$HOME/.local/bin/gamepulse-agent" run --data-dir "$data"
```

В Postman повторяйте **Agent ONLINE**, пока агент не применит конфигурацию. Через два интервала выполните **Текущие метрики хоста**, **Текущие метрики сервера**, **История CPU_USAGE** и **История MEMORY_USED_BYTES**. Ожидаются пригодный источник хоста, `RUNNING`, `NOT_APPLICABLE` и числовые CPU/RAM.

## Остановка и повторный запуск

Остановите нагрузку командой `docker compose -f test-lab/compose.monitoring.yaml stop generic-a` из Windows PowerShell. Если агент продолжает работать, после следующего наблюдения запрос **Runtime остановлен** подтвердит `STOPPED`. Для перезапуска повторите команды запуска нагрузки. При необходимости запустите агент прежней командой `run` с прежним каталогом данных. Новый токен нужен только для новой регистрации или после отзыва. Обновление бинарника описано в [общей инструкции](../README.md#3-получить-и-установить-агент).

Для демонстрации паузы выполните **Прочитать конфигурацию → Пауза**. Проверьте heartbeat через **Agent ONLINE** и состояние через **Текущие метрики на паузе**. Затем выполните **Возобновить → Метрики после возобновления**.

## Очистка

Остановите агент через Ctrl+C. В **Очистка → Generic Docker** удалите GameServer, затем Host. Удалите контейнер через `docker compose -f test-lab/compose.monitoring.yaml rm -f generic-a` после остановки. Файлы нагрузки находятся в tmpfs. Если начнёте новый прогон после удаления GameServer, выберите новый приватный каталог, например `generic-docker-second`, или удалите каталог только завершённого экземпляра после проверки его имени.
