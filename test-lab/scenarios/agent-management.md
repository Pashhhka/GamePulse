# Управление агентом

Выполните [создание Host и GameServer](accounts-and-inventory.md), сохраните их до конца сценария. Папки пользовательских операций используют этот тестовый GameServer. Runtime задан как `DOCKER`, контейнер `gamepulse-generic-a`.

1. Из корня проекта в **Windows PowerShell** выполните `docker compose -f test-lab/compose.monitoring.yaml up -d generic-a`. В **GamePulse-TestLab** проверьте доступ к сокету, как в [Generic Docker](generic-docker.md).
2. В Postman выберите **Управление агентами → Agent PENDING → Выдать одноразовый токен**. В **GamePulse-TestLab** под обычным пользователем сначала подключите агент, введите токен в скрытом приглашении, затем выполните `run`:

   ```sh
   data="$HOME/.local/state/gamepulse/agent-management"
   install -d -m 0700 "$data"
   "$HOME/.local/bin/gamepulse-agent" enroll --backend http://127.0.0.1:8080 --allow-local-http --data-dir "$data"
   "$HOME/.local/bin/gamepulse-agent" run --data-dir "$data"
   ```

3. В Postman выполните **Agent ONLINE** и запишите `lastSeenAt`. В **Конфигурация мониторинга** прочитайте конфигурацию и выполните **Обновить интервал**, затем **Проверить конфликт версии**. Ожидается `409 CONFIG_VERSION_CONFLICT`. Снова прочитайте конфигурацию и выполните **Пауза**. Убедитесь, что `lastSeenAt` обновляется, а в **Текущие метрики → Текущие метрики GameServer** значение CPU недоступно. Выполните **Возобновить** и дождитесь новых метрик.
4. В **Управление агентами** выполните **Отозвать доступ агента → Agent REVOKED**. Дождитесь остановки агента или остановите его через Ctrl+C. Выдайте новый токен и повторите команду `enroll` с тем же каталогом и флагом `--replace`, затем обычный `run`. Ожидается `ONLINE`. Обычный перезапуск или обновление бинарника с прежними credentials не требует нового токена.
5. Остановите агент. При завершении удалите GameServer и Host через **Очистка → Пользовательские операции**. Если контейнер больше не нужен, из корня остановите его командой `docker compose -f test-lab/compose.monitoring.yaml stop generic-a`. Для нового сценария можно создать отдельный приватный каталог данных.
