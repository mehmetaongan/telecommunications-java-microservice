# Getting started

[Codex CLI](https://developers.openai.com/codex/cli) · [Subagents](https://developers.openai.com/codex/subagents) · [Project instructions](https://developers.openai.com/codex/guides/agents-md)

For the completed application, follow the [README](README.md). These instructions explain the original team workflow.

Install Java 21, Git, Docker Compose and npm. Open the project directory in PowerShell. If starting from an unversioned archive, run `git init`. Install Codex with `npm install -g @openai/codex`, then run `codex` to sign in. Review the files before trusting the project and verify the project settings.

Run the following tasks in order.

1. Read AGENTS.md and TASKS.md. List the available custom agents. Implement and test only Phase 1.
2. Complete Phase 2 by running both development agents in parallel.
3. Start qa_review for Phase 3 and verify the results.
4. Complete Phase 4.

## Technical references

[Database ownership](https://microservices.io/patterns/data/database-per-service.html) · [Spring JPA](https://docs.spring.io/spring-boot/reference/data/sql.html) · [Flyway](https://docs.spring.io/spring-boot/how-to/data-initialization.html) · [PostgreSQL concurrency](https://www.postgresql.org/docs/current/transaction-iso.html) · [Testcontainers](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html)
