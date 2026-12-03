# Minecraft systemd

Выполните [общую подготовку](../README.md) и войдите в Postman. Для этого варианта используйте папку **Функциональные сценарии → Minecraft systemd**. Оставьте окно GamePulse-TestLab открытым. Стенд использует **Minecraft Java 1.21.11, Paper build 132 и Java 21**.

## Первый запуск

Установите JRE в нужный дистрибутив. В **Windows PowerShell** выполните однократно:

```powershell
wsl.exe -d GamePulse-TestLab -u root --exec apt-get update
wsl.exe -d GamePulse-TestLab -u root --exec apt-get install -y --no-install-recommends openjdk-21-jre-headless
wsl.exe -d GamePulse-TestLab -u gamepulse --exec java -version
```

Ожидается Java 21. В **Windows PowerShell из корня проекта** используйте следующий запуск после чтения и принятия [Minecraft EULA](https://www.minecraft.net/en-us/eula).

```powershell
.\test-lab\Paper.ps1 Start Systemd -AcceptEula
.\test-lab\Paper.ps1 Status Systemd
wsl.exe -d GamePulse-TestLab -u root --exec journalctl -u gamepulse-paper.service -n 60 --no-pager
Test-NetConnection 127.0.0.1 -Port 25565 -InformationLevel Quiet
```

Скрипт берёт [закреплённый JAR из PaperMC](https://fill-data.papermc.io/v1/objects/5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba/paper-1.21.11-132.jar). Он хранится в `%LOCALAPPDATA%\GamePulse-TestLab\paper\paper-1.21.11-132.jar`. Каждый `Start` сверяет SHA-256 `5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba`. Ту же сумму можно проверить через `Get-FileHash -Algorithm SHA256` с путём к JAR.

Скрипт копирует JAR в `/home/gamepulse/.local/share/gamepulse-paper/paper.jar`. Там же находятся `server.properties`, `eula.txt` и миры. Unit `gamepulse-paper.service` устанавливается в `/run/systemd/system/`. Служба работает от `gamepulse` и слушает IPv4 loopback на 25565. После остановки WSL временный unit исчезает.

При первом старте скрипт записывает исходные настройки только при отсутствии `server.properties`. EULA записывается при явном `-AcceptEula` отдельно для каждого runtime. Ожидайте `Done` в журнале Paper, затем `True` у проверки порта.

## Подключить агент и проверить метрики

В Postman выполните **Создать тестовый Host → Создать GameServer → Выдать одноразовый токен**. Селектор `unitName=gamepulse-paper.service`, игровой адрес `127.0.0.1:25565`. В **GamePulse-TestLab** под обычным пользователем после выдачи токена выполните:

```sh
data="$HOME/.local/state/gamepulse/paper-systemd"
install -d -m 0700 "$data"
"$HOME/.local/bin/gamepulse-agent" enroll --backend http://127.0.0.1:8080 --allow-local-http --data-dir "$data"
"$HOME/.local/bin/gamepulse-agent" run --data-dir "$data"
```

Вставьте токен на этапе `enroll` и оставьте `run` в отдельном окне. Через два интервала выполните **Agent ONLINE**, **Текущие метрики хоста**, **Текущие метрики сервера**. Ожидаются `RUNNING`, `AVAILABLE`, CPU/RAM, измеренные 0 игроков и максимум 5.

Для эксперимента `0 → 1 → 0` подключитесь с авторизованным клиентом Minecraft Java Edition 1.21.11 под Windows к `127.0.0.1:25565`. Через один-два интервала выполните **Один игрок подключён**. Отключитесь, дождитесь нового наблюдения и выполните **Игрок отключён → История PLAYERS_ONLINE**. Сопоставьте временные метки с входом и выходом игрока. Историю CPU и RAM можно читать отдельно. Проверка с игроком доступна для каждого варианта; для проверки самого сбора достаточно наблюдения пустого сервера.

Для проверки независимости SLP убедитесь, что локальный порт 25564 свободен. Выполните **Сохранить игровую конфигурацию → Временно сменить порт SLP → SLP недоступен, Runtime работает**. Ожидаются `RUNNING`, `UNAVAILABLE` и недоступное текущее число игроков. Выполните **Вернуть исходную конфигурацию**, дождитесь `AVAILABLE` и проверьте историю. Для паузы выполните **Прочитать конфигурацию → Пауза → Agent ONLINE → Текущие метрики на паузе**, затем **Возобновить → Метрики после возобновления**.

## Повторный запуск, остановка и очистка

Из **Windows PowerShell в корне проекта**:

```powershell
.\test-lab\Paper.ps1 Stop Systemd
.\test-lab\Paper.ps1 Start Systemd
```

Для остановки нужна только первая строка. Повторный `Start` сохраняет мир и использует ранее записанную EULA. Привязанный агент запускайте прежней командой `run`. Для замены бинарника выполните [UpdateAgent](../README.md#3-получить-и-установить-агент) после остановки агента.

Для очистки остановите агент через Ctrl+C, удалите GameServer и Host в **Очистка → Minecraft systemd**, остановите Paper. Для нового enrollment выберите новый приватный каталог экземпляра. Миры и EULA удаляйте только при намеренном сбросе, проверив вышеуказанный каталог именно этого варианта. JAR в общем Windows-каталоге можно сохранить для следующего запуска.
