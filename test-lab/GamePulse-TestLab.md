# GamePulse-TestLab

Отдельный Ubuntu WSL 2 для ручной приёмки готового Linux-бинарника. Backend и PostgreSQL остаются в Docker Desktop. Исходники и Go SDK используются в Ubuntu разработки. Пошаговые запросы Postman и результаты проверок приведены в [GP-006](../docs/verification/GP-006.md).

## Windows PowerShell — создать стенд один раз

1. С официальной [страницы Ubuntu 24.04.5](https://releases.ubuntu.com/24.04/) скачайте `ubuntu-24.04.5-wsl-amd64.wsl` и `SHA256SUMS` в `%LOCALAPPDATA%\GamePulse-TestLab`. Сверьте `Get-FileHash` с соответствующей строкой `SHA256SUMS`.
2. Импортируйте проверенный образ. `wsl --list --verbose` должен показать `GamePulse-TestLab` с версией `2`.

```powershell
$lab = Join-Path $env:LOCALAPPDATA 'GamePulse-TestLab'
wsl.exe --import GamePulse-TestLab (Join-Path $lab 'distro') (Join-Path $lab 'ubuntu-24.04.5-wsl-amd64.wsl') --version 2
wsl.exe --list --verbose
```

3. Создайте обычного пользователя в новом дистрибутиве. В этом образе systemd уже включён. Команда добавления пользователя по умолчанию предназначена для однократного запуска после чистого импорта.

```powershell
wsl.exe -d GamePulse-TestLab -u root --exec /usr/sbin/useradd -m -s /bin/bash gamepulse
wsl.exe -d GamePulse-TestLab -u root --exec sh -c 'printf "\n[user]\ndefault=gamepulse\n" >> /etc/wsl.conf'
wsl.exe --terminate GamePulse-TestLab
wsl.exe -d GamePulse-TestLab
```

Оставьте терминал стенда открытым на время приёмки. Для следующих команд PowerShell откройте отдельный терминал. WSL может остановить неиспользуемый дистрибутив, после чего временную службу под `/run` нужно установить повторно.

## Ubuntu разработки — собрать агент

Откройте Ubuntu разработки в корне репозитория командой `wsl.exe -d Ubuntu --cd (Get-Location).Path` из PowerShell. В Ubuntu используйте установленный Go 1.27.4.

```sh
cd agent
sh build.sh
sha256sum bin/gamepulse-agent
```

## Windows PowerShell — обновить бинарник

После сборки в Ubuntu разработки остановите работающий агент через Ctrl+C. Из корня репозитория выполните:

```powershell
.\test-lab\TestLab.ps1 UpdateAgent
```

Скрипт копирует только готовый бинарник, сверяет SHA-256 и заменяет предыдущий файл. Для прежнего GameServer повторите `run` с тем же каталогом данных.

## Windows PowerShell — запустить службу

Из корня репозитория выполните:

```powershell
.\test-lab\TestLab.ps1 Start
```

Скрипт устанавливает два файла под `/run` и запускает только `gamepulse-systemd-fixture.service`. Повторный вызов подходит после остановки дистрибутива и не перезапускает уже активную службу.

## Windows PowerShell — проверить готовность

```powershell
.\test-lab\TestLab.ps1 Check
wsl.exe -d GamePulse-TestLab -u gamepulse --cd /home/gamepulse
```

`Check` проверяет обычного пользователя, systemd, cgroup v2, службу, версию бинарника и доступ к Backend из стенда. Ожидается `Ready` и `Backend UP`. Если Backend остановлен, запустите существующий Compose по [быстрому старту](../README.md#быстрый-старт). При недоступности loopback из стенда сетевые изменения согласуются отдельно.

В Postman создайте Host для `GamePulse-TestLab` и Generic Systemd GameServer. Коллекция передаёт `monitoringConfig.runtimeConfig.unitName` со значением `gamepulse-systemd-fixture.service`. Агент получает селектор от Backend при подключении и обновлении конфигурации.

## GamePulse-TestLab — подключить и запустить агент

После выдачи одноразового токена в Postman выполните под обычным пользователем `gamepulse`. Для нового GameServer используйте отдельный приватный каталог.

```sh
data="$HOME/.local/state/gamepulse/gp006"
install -d -m 0700 "$data"
"$HOME/.local/bin/gamepulse-agent" enroll --backend http://127.0.0.1:8080 --allow-local-http --data-dir "$data"
"$HOME/.local/bin/gamepulse-agent" run --data-dir "$data" --debug
```

Вставьте токен в скрытое приглашение `enroll`, затем оставьте `run` запущенным. После обновления бинарника для того же GameServer достаточно повторить `run` с прежним каталогом.

## Очистка и повторное использование

1. В **GamePulse-TestLab** остановите агент через Ctrl+C. В **Postman** удалите созданные для сценария GameServer и Host из папки **Очистка**, очистите локальные значения токенов. Если проверочный каталог `gp006` больше не нужен, удалите только файлы этого экземпляра.

```sh
data="$HOME/.local/state/gamepulse/gp006"
rm -f -- "$data/state.json" "$data/.lock"
rmdir -- "$data"
```

2. В **Windows PowerShell** очистите временную службу и её файлы:

```powershell
.\test-lab\TestLab.ps1 Clean
```

Бинарник, дистрибутив и данные других экземпляров остаются доступны. Для GP-007 переиспользуйте этот дистрибутив и команды передачи бинарника. Нагрузку Minecraft и её сетевые проверки добавим отдельно по плану GP-007.

Для остановки самого стенда используйте `wsl.exe --terminate GamePulse-TestLab`. Финальная проверка агента и Docker Engine в одной Linux-среде остаётся в GP-012.
