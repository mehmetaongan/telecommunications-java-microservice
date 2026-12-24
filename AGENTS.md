# Telekom MVP

The primary Codex session is the technical lead. It owns shared files, contracts/, compose.yaml, CI, README and integration. Follow TASKS.md in sequence and complete only the requested phase. Subagents may write only in their assigned directories. Revalidate both services after any shared contract change.

Use Java 21, Maven Wrapper, Spring Boot 4.2.0, Spring MVC, Validation, Spring Data JPA, Hibernate, PostgreSQL 17, Flyway, JUnit and Testcontainers. Each service has a standalone Maven project and a separate database user. Set ddl-auto=validate. Keep DTOs separate from entities. Use parameterized SQL and document why. Never connect to another service's database.

Use only local demo environments and synthetic data. Never store real secrets. Bind host ports to loopback. Preserve user changes. Do not push, deploy or delete persistent data without explicit authorization.

Report changed files, commands, test results and unverified items in Turkish to the user for each phase. Keep all repository content and commit messages in English. Never skip a failing test to complete delivery.
