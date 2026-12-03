# Общая архитектура
APPROVED

Один центральный Backend (Java 21 LTS, Spring Boot, Maven, модульный монолит + Clean Architecture) и отдельные агенты Go на Linux; одна PostgreSQL; клиент обращается через REST API. Все соединения агента исходящие HTTPS/JSON, Push метрик + Polling конфигурации. Нет входящего HTTP-сервера агента и Gin, нет Kafka/Redis/Kubernetes. Не требовать открытие входящих портов для GamePulse Agent.

Связи компонентов

Для локального запуска и сквозных проверок используется исходящий HTTP к литеральному loopback с явным разрешением при enrollment. Для рабочего подключения агент проверяет сертификат HTTPS. Тестовое окружение не входит в зависимости бинарника.
```
User / Swagger UI --> Backend REST API
Agent (Go) ------HTTPS POST metrics / periodic control----> Backend
Agent <---------- HTTP responses/config ------------------ Backend
Backend --> PostgreSQL (shared DataSource)
Agent --> Linux / Docker Engine / systemd / Minecraft local interface
```

Стек Backend: Spring MVC, Security, Bean Validation, Jackson; Spring Data JPA/Hibernate; Spring JDBC/JdbcTemplate; HikariCP; PostgreSQL JDBC; Flyway; SLF4J/Logback. Go: net/http, encoding/json, context, time, log/slog, Go Modules, gopsutil, Docker Engine API через Unix-сокет. Сборщик systemd читает D-Bus и cgroup v2. Игровой адаптер Minecraft выполняет SLP по loopback средствами стандартной библиотеки Go и работает независимо от runtime. API: OpenAPI, springdoc-openapi, Swagger UI; JWT пользователей, opaque tokens агентов. Тесты: JUnit, Mockito, Spring Boot Test, MockMvc, Testcontainers, Go testing/httptest, JMeter. Docker Compose для Backend и PostgreSQL, отдельные процессы агента, Git/GitHub.

Согласованные маршруты в docs/api/CONTRACTS.md; docs/api/openapi.yaml создается поэтапно перед реализацией соответствующих endpoints. Пример взаимодействия: enrollment → индивидуальный токен → config → сбор/передача → периодический control → применение новой версии. Состояние соединения не зависит от успешности сбора.


Функциональные модули v1.0 — Identity, Inventory, Agent Management и Monitoring. `bootstrap` координирует прикладные сценарии и транзакции. См. [BACKEND.md](BACKEND.md).
