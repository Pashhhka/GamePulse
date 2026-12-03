# Демонстрационный стенд GamePulse

Из чистой Windows до первых метрик. Общие шаги выполняются один раз, затем выберите один из четырёх самостоятельных [сценариев](#выбрать-сценарий). Backend и PostgreSQL работают в Docker Desktop. Агент работает в Ubuntu WSL 2 `GamePulse-TestLab`.

## 1. Подготовить Windows и Backend

Откройте [руководство установки Backend](../docs/guides/backend-installation.md). Установите Git, WSL 2 и Docker Desktop, клонируйте нужную ревизию, создайте `.env` и запустите Compose. Дождитесь `UP` на [health](http://127.0.0.1:8080/actuator/health). В Windows установите [Postman](https://www.postman.com/downloads/). Minecraft Java Edition 1.21.11 нужен только для проверки входа игрока.

## 2. Создать GamePulse-TestLab

**Однократно, обычный Windows PowerShell.** Скачайте [Ubuntu 24.04.5 WSL amd64 и SHA256SUMS](https://releases.ubuntu.com/24.04/) в каталог `%LOCALAPPDATA%\GamePulse-TestLab`. Создайте каталог через Проводник либо командой ниже. Сравните SHA-256 образа со строкой для этого файла из `SHA256SUMS`.

```powershell
$lab = Join-Path $env:LOCALAPPDATA 'GamePulse-TestLab'
New-Item -ItemType Directory -Force -Path $lab
Get-FileHash -Algorithm SHA256 (Join-Path $lab 'ubuntu-24.04.5-wsl-amd64.wsl')
```

После совпадения хеша импортируйте образ и создайте обычного пользователя. Если `wsl --list --verbose` уже показывает `GamePulse-TestLab`, переходите к проверке пользователя.

```powershell
wsl.exe --import GamePulse-TestLab (Join-Path $lab 'distro') (Join-Path $lab 'ubuntu-24.04.5-wsl-amd64.wsl') --version 2
wsl.exe --list --verbose
wsl.exe -d GamePulse-TestLab -u root --exec /usr/sbin/useradd -m -s /bin/bash gamepulse
```

Ожидаются `VERSION 2` и пользователь `gamepulse`. В выбранном образе systemd включён. Для каждого сеанса проверки откройте отдельный PowerShell, запустите команду ниже и оставьте окно WSL открытым. После остановки дистрибутива временные службы из `/run` нужно установить повторно.

```powershell
wsl.exe -d GamePulse-TestLab -u gamepulse --cd /home/gamepulse
```

Внутри `GamePulse-TestLab` проверьте `curl --version`. Если в образе нет `curl`, установите его один раз из **Windows PowerShell**:

```powershell
wsl.exe -d GamePulse-TestLab -u root --exec apt-get update
wsl.exe -d GamePulse-TestLab -u root --exec apt-get install -y --no-install-recommends curl ca-certificates
```

## 3. Получить и установить агент

**Готовый файл подходящей версии.** Если опубликованы или переданы проверенные `gamepulse-agent-linux-amd64` и `SHA256SUMS`, сверяйте хеш, как в [руководстве агента](../agent/README.md#вариант-a-готовый-релизный-бинарник). Поместите файл в локальный каталог `agent\bin` под именем `gamepulse-agent`. Для этого пути отдельная Ubuntu для сборки и Go не требуются. На текущий момент готовый релизный агент ещё не опубликован.

**Сборка из исходников.** Однократно установите отдельную Ubuntu для сборки. В PowerShell проверьте `wsl.exe --list --verbose`. Если отдельной Ubuntu ещё нет, выполните из PowerShell от администратора `wsl.exe --install -d Ubuntu-24.04`, запустите дистрибутив и завершите создание пользователя. Для уже установленной Ubuntu используйте фактическое имя из списка.

Из **Windows PowerShell в корне GamePulse** откройте Ubuntu разработки:

```powershell
wsl.exe -d Ubuntu-24.04 --cd (Get-Location).Path
```

В Ubuntu разработки сначала запомните корень проекта командой `repo="$PWD"`. При отсутствии инструментов выполните `sudo apt-get update` и `sudo apt-get install --no-install-recommends git curl ca-certificates`. Затем установите Go 1.27.4 и проверьте SHA-256 архива по [командам руководства агента](../agent/README.md#сборка-из-исходников). Go и исходники остаются в среде сборки. В том же терминале выполните:

```sh
cd "$repo/agent"
sh build.sh
./bin/gamepulse-agent --version
```

Ожидается Linux-бинарник `agent/bin/gamepulse-agent` относительно корня. Из второго **Windows PowerShell в корне проекта** выполните:

```powershell
.\test-lab\TestLab.ps1 UpdateAgent
```

Скрипт сверяет SHA-256 до и после переноса, устанавливает файл в `/home/gamepulse/.local/bin/gamepulse-agent` и печатает версию. Для **обновления** остановите процессы агента через Ctrl+C, положите новый файл в `agent\bin` и повторите `UpdateAgent`. Привязанные экземпляры после обновления запускаются со своими прежними каталогами.

## Проверить готовность

Из **Windows PowerShell в корне проекта** после установки агента и запуска Backend:

```powershell
.\test-lab\TestLab.ps1 Check
```

`Ready` подтверждает пользователя, systemd, cgroup v2, версию агента и доступ из WSL к `127.0.0.1:8080`. Если health доступен в Windows, а из WSL нет, сравните `Invoke-RestMethod http://127.0.0.1:8080/actuator/health` в Windows и `curl -fsS http://127.0.0.1:8080/actuator/health` в `GamePulse-TestLab`. Проверьте, что используете нужный дистрибутив, актуальное состояние WSL и запущенный Docker Desktop, прежде чем продолжать.

Для Docker-сценариев включите интеграцию **GamePulse-TestLab** в Docker Desktop → Settings → Resources → WSL Integration. Проверьте в **GamePulse-TestLab** от пользователя `gamepulse`:

```sh
test -S /var/run/docker.sock
docker --host unix:///var/run/docker.sock info
```

Если сокет недоступен, systemd-сценарии можно выполнить независимо. На существующем стенде Docker был проверен с агентом в уже интегрированной Ubuntu разработки. В Docker-сценариях системные показатели относятся к дистрибутиву, где запущен агент, контейнерные — к Docker Desktop.

## Импортировать Postman

Импортируйте [GamePulse.postman_collection.json](postman/GamePulse.postman_collection.json). В переменных коллекции оставьте локальный `baseUrl=http://127.0.0.1:8080`, задайте `email` и `password` тестового пользователя. Используйте пароль от 12 символов до 72 байт UTF-8. Второй адрес и пароль нужны только для проверки изоляции. Выполните **Health → Готовность Backend**, затем **Аутентификация → Регистрация** при первом запуске и **Вход**. Запускайте запросы по руководству сценария, между шагами могут требоваться команды на стенде.

## Выбрать сценарий

| Сценарий | Где работает нагрузка | С чего начать |
| --- | --- | --- |
| [Generic Docker](scenarios/generic-docker.md) | Контейнер BusyBox в Docker Desktop | Docker-сокет в WSL |
| [Generic systemd](scenarios/generic-systemd.md) | Временная служба в GamePulse-TestLab | Проверка systemd и cgroup v2 |
| [Minecraft Docker](scenarios/minecraft-docker.md) | Paper в Docker Desktop | Docker-сокет и принятие EULA |
| [Minecraft systemd](scenarios/minecraft-systemd.md) | Paper в GamePulse-TestLab | Java 21 внутри WSL и принятие EULA |

Дополнительные демонстрации: [аутентификация и инвентарь](scenarios/accounts-and-inventory.md), [управление агентом](scenarios/agent-management.md), [два агента и переключение активного источника](scenarios/host-source-failover.md). Сценарии разделяют идентификаторы и каталоги. Если несколько сценариев используют один контейнер или службу, останавливайте и очищайте нагрузку после завершения её последнего сценария.

## Команды стенда

| Команда из корня, Windows PowerShell | Назначение |
| --- | --- |
| `.\test-lab\TestLab.ps1 UpdateAgent` | Проверить и установить или обновить готовый бинарник в WSL. |
| `.\test-lab\TestLab.ps1 Check` | Проверить общую готовность после установки агента. |
| `.\test-lab\TestLab.ps1 StartGeneric` / `StatusGeneric` / `CleanGeneric` | Установить и запустить временную Generic-службу, показать состояние или удалить файлы только этой нагрузки. |
| `.\test-lab\Paper.ps1 Start Systemd` / `Status Systemd` / `Stop Systemd` | Запустить, проверить или остановить Paper systemd. |
| Те же действия `Paper.ps1` с параметром `Docker` | Управлять отдельным контейнером Paper. |

Для остановки отдельного агента используйте Ctrl+C или сигнал TERM его процессу. Для удаления объектов используйте папку **Очистка** соответствующего сценария. Удаление GameServer удаляет его историю, удаление Host — историю хоста. Повторное использование стенда не требует удаления тома PostgreSQL или дистрибутива WSL.
