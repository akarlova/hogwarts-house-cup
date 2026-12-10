# Hogwarts House Cup

Hogwarts House Cup is a server-rendered application for planning a competition, recording points for the four canonical houses, and publishing an official result.

## Features

- Competition and activity management.
- House scoring, bonuses, and penalties.
- Professor registration and Headmaster approval.
- Finalization, equalization, and versioned result publication.
- Public standings and official results.
- Role-based access, JDBC sessions, and CSRF protection.
- REST API with interactive Swagger documentation.

## Docker Quick Start

This is the recommended setup for university reviewers and first-time visitors. Install and start Docker Desktop in Linux container mode with Docker Compose v2. Clone or download the repository and open a terminal in its root. Docker builds the application, and PostgreSQL automatically creates the database and application role. You only need Docker and the environment file.

1. Copy the environment example using Git Bash:

   ```bash
   cp .env.quickstart.example .env.quickstart
   ```

   In PowerShell, use `Copy-Item .env.quickstart.example .env.quickstart`.

2. Edit `.env.quickstart` and set three private values: `QUICKSTART_POSTGRES_PASSWORD` for the PostgreSQL administrator, `QUICKSTART_DB_PASSWORD` for the application's dedicated database role, and `HEADMASTER_PASSWORD` for the initial Headmaster login. The initial password must contain at least 12 characters and fit within 72 UTF-8 bytes. `HEADMASTER_USERNAME` defaults to `headmaster`, and `QUICKSTART_APP_HOST_PORT` defaults to `8082`.

3. Start both containers:

   ```bash
   docker compose -p hogwarts-quickstart --env-file .env.quickstart -f compose.quickstart.yaml up --build -d --wait
   ```

4. Open http://127.0.0.1:8082 and sign in at `/login`. Change the initial password when prompted, then sign in again with the new password. As Headmaster, open http://127.0.0.1:8082/swagger-ui/index.html. If you changed the host port, use that port in both URLs.

Check health and logs:

```bash
docker compose -p hogwarts-quickstart --env-file .env.quickstart -f compose.quickstart.yaml ps
docker compose -p hogwarts-quickstart --env-file .env.quickstart -f compose.quickstart.yaml logs --tail=80
```

Stop and start again while retaining data:

```bash
docker compose -p hogwarts-quickstart --env-file .env.quickstart -f compose.quickstart.yaml stop
docker compose -p hogwarts-quickstart --env-file .env.quickstart -f compose.quickstart.yaml up -d --wait
```

The Quick Start uses its own network and named volume. The database port stays internal. PostgreSQL runs `scripts/init-quickstart.sql` only when initializing an empty volume. Flyway applies the application migrations, and the application bootstraps a Headmaster on first startup. Editing the environment file after initialization does not change stored database or account passwords. Keep the initialized database passwords in the local environment file. The existing DEV, TEST and local PROD workflows are documented below.

## Stack and architecture

Java 21, Maven Wrapper, Spring Boot 4.2.0, Spring MVC, Thymeleaf, Bean Validation, Spring Security, Spring Session JDBC, Spring Data JPA, Hibernate, PostgreSQL, Flyway, Actuator, Springdoc OpenAPI 3.2.1, JUnit and MockMvc.

The MVC and REST controllers share the same services. The services enforce permissions and lifecycle rules, manage transactions, and return DTOs. Repositories handle domain persistence. JDBC queries handle aggregates, audit records, score events and published revisions.

```mermaid
flowchart LR
    Browser --> Security["Spring Security"]
    API["REST client"] --> Security
    Security --> MVC["MVC controllers + Thymeleaf"]
    Security --> REST["REST controllers"]
    Security --> Sessions["Spring Session JDBC"]
    MVC --> Services["Shared services"]
    REST --> Services
    Services --> Repositories["JPA repositories"]
    Services --> JDBC["JdbcTemplate"]
    Repositories --> DB[("PostgreSQL")]
    JDBC --> DB
    Sessions --> DB
```

## Competition lifecycle

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> IN_PROGRESS: Start competition
    IN_PROGRESS --> FINALIZING: Finish scoring
    FINALIZING --> FINISHED: Confirm preview and reveal
    FINISHED --> FINALIZING: Reopen with reason
```

Approved professors can score during an active competition regardless of house affiliation. The Headmaster manages approvals, finalization, and publication. Activity scores are submitted as one batch, and standalone requests use an idempotency key. Equalization and Reveal confirm a server-side preview sequence. Reopening preserves the last official result until a new immutable revision is published.

## Local Development with IntelliJ IDEA

Use this setup to run and debug Spring Boot directly in IntelliJ IDEA. PostgreSQL runs in Docker and listens on host port `5433` by default. The application runs outside Docker.

1. Install Java 21, IntelliJ IDEA, Git, and Docker Desktop with Docker Compose v2. Start Docker Desktop in Linux container mode.
2. From the repository root, create the local files you need on a new setup:

   ```bash
   cp .env.example .env
   cp .env.dev.example .env.dev
   cp .env.test.example .env.test
   ```

   Set a private `POSTGRES_PASSWORD` in `.env` before initializing PostgreSQL. Use `.env.test` only for the integration suite.

3. Start only PostgreSQL:

   ```bash
   docker compose up -d --wait postgres
   ```

4. On a fresh volume, provision the isolated DEV, TEST, and local PROD databases and roles from PowerShell:

   ```powershell
   Get-Content -Raw scripts/provision-local-databases.sql |
     docker compose exec -T postgres psql -X -U hogwarts_app -d postgres -f -
   ```

   Open an administrative psql session:

   ```bash
   docker compose exec postgres psql -X -U hogwarts_app -d postgres
   ```

   Enable the DEV role with `ALTER ROLE hogwarts_dev LOGIN;` and set a private password with the psql command `\password hogwarts_dev`. Repeat for `hogwarts_test` or `hogwarts_prod` when you need those environments, using separate passwords. If you changed `POSTGRES_HOST_PORT` in `.env`, set the same value in the corresponding host-based environment files.

5. Set `DEV_POSTGRES_PASSWORD` in `.env.dev` to the password assigned to `hogwarts_dev`. For a fresh DEV database, set a private `HEADMASTER_PASSWORD` of at least 12 characters and at most 72 UTF-8 bytes. `HEADMASTER_USERNAME` defaults to `headmaster`. Startup preserves an existing Headmaster account. For the TEST suite, set `TEST_POSTGRES_PASSWORD` in `.env.test` to the password assigned to `hogwarts_test`.
6. Open the repository root or `pom.xml` in IntelliJ IDEA and import it as a Maven project.
7. In **Run ? Edit Configurations**, create a **Spring Boot** configuration:

   | Setting | Value |
   |---|---|
   | Main class | `com.akarlova.hogwartshousecup.HogwartsHouseCupApplication` |
   | JDK | Java 21 |
   | Active profiles | `dev` |
   | Environment variables | Load `.env.dev` |
   | VM options | `-Duser.timezone=UTC` |

8. Select **Run** or **Debug** and open http://127.0.0.1:8080. Check http://127.0.0.1:8080/actuator/health for `UP`. Sign in at `/login`, complete any required initial password change, and sign in again. Swagger opens for Headmasters at http://127.0.0.1:8080/swagger-ui/index.html.

**Maven Wrapper alternative.** Start PostgreSQL and prepare `.env.dev` as above, then run from Git Bash:

```bash
(
  set -a
  source ./.env.dev
  set +a
  SPRING_PROFILES_ACTIVE=dev JAVA_TOOL_OPTIONS=-Duser.timezone=UTC ./mvnw -B -ntp spring-boot:run
)
```

## Advanced Docker Setup for Developers

Use this optional setup with the [provisioned local PostgreSQL infrastructure](#local-development-with-intellij-idea). [Docker Quick Start](#docker-quick-start) already provides a separate working installation for first-time users.

<details>
<summary>Build and run the local PROD demo on port 8081</summary>



Complete local PostgreSQL provisioning and enable login for `hogwarts_prod` as described above. On a new setup, create the private local environment file:

```bash
cp .env.prod.example .env.prod
```

Set `PROD_POSTGRES_PASSWORD` to the private password assigned to `hogwarts_prod`. Set `HEADMASTER_PASSWORD` to a private initial password if the database has no Headmaster. `HEADMASTER_USERNAME` is optional. The existing `.env` also requires the private `POSTGRES_PASSWORD` for PostgreSQL provisioning. Keep the host JDBC settings in `.env.prod` for direct PROD runs. The demo supplies its own internal JDBC URL.

The demo uses `hogwarts_house_cup_prod`. IntelliJ DEV uses `hogwarts_house_cup` and tests use `hogwarts_house_cup_test`. Run the PostgreSQL-backed suite before building. The initial password has the same length limits as DEV, and startup preserves an existing account.

From the repository root:

```bash
docker compose --env-file .env --env-file .env.prod -f compose.yaml -f compose.demo.yaml config -q
docker compose --env-file .env --env-file .env.prod -f compose.yaml -f compose.demo.yaml build app
docker compose --env-file .env --env-file .env.prod -f compose.yaml -f compose.demo.yaml up -d --wait app
```

Open http://127.0.0.1:8081. The port can be changed via DEMO_APP_HOST_PORT in .env.prod. Sign in at /login. A newly initialized Headmaster must change the initial password at /profile/password, then sign in again. The demo uses the `prod` Spring profile with local overrides in `compose.demo.yaml` for Swagger and HTTP-compatible session cookies. Regular PROD keeps Secure session cookies.

Check health and logs:

```bash
docker compose --env-file .env --env-file .env.prod -f compose.yaml -f compose.demo.yaml ps
curl -fsS http://127.0.0.1:8081/actuator/health
docker compose --env-file .env --env-file .env.prod -f compose.yaml -f compose.demo.yaml logs --tail=80 app
```

Stop only the application:

```bash
docker compose --env-file .env --env-file .env.prod -f compose.yaml -f compose.demo.yaml stop app
```

The overlay connects to `postgres:5432` using the non-superuser role `hogwarts_prod`. PostgreSQL keeps its named volume when the app is stopped or recreated. The app waits for PostgreSQL health and applies Flyway migrations at startup.

The multi-stage Dockerfile builds with Maven Wrapper and runs the JAR in Eclipse Temurin Java 21 as a non-root user in UTC. The build context excludes local environment files and build output. Credentials are passed at runtime.

</details>

## Swagger and Postman

- **DEV and TEST** enable Swagger UI and OpenAPI. The local DEV URL is http://127.0.0.1:8080/swagger-ui/index.html.
- **Docker Quick Start** enables Swagger UI and OpenAPI through the loopback-only overrides in compose.quickstart.yaml. The Quick Start URL is http://127.0.0.1:8082/swagger-ui/index.html.
- **Regular PROD** disables Swagger UI and OpenAPI by default.
- **Local Docker demonstration** uses the `prod` Spring profile and enables Swagger UI and OpenAPI through the environment overrides in `compose.demo.yaml`. The Docker URL is http://127.0.0.1:8081/swagger-ui/index.html.

Sign in at `/login` as Headmaster and open Swagger in the same browser session after completing any required password change. Springdoc supplies the CSRF header for state-changing requests.

To use Postman, save the OpenAPI JSON from /v3/api-docs in the authenticated browser and import the file in Postman. Use the same local base URL throughout and enable Postman's cookie jar. In Postman:

1. GET /api/auth/csrf. Preserve the cookies and read headerName and token from the response.
2. POST /login with x-www-form-urlencoded fields username and password. Send the CSRF header from step 1. A successful ordinary login redirects to /admin.
3. GET /api/auth/csrf again in the authenticated session. Keep the current cookie and use the new header value on POST, PUT and DELETE. Try GET /api/competitions before creating a disposable draft.
4. POST /logout with the current CSRF header. Keep credentials and cookies out of exported collections.

## Tests and SQL query counts

Run the suite sequentially against the isolated TEST database with its own role. Tests cover repository mappings, integrity constraints, Spring Security and JDBC sessions, rendered forms, REST/OpenAPI and concurrent scoring/publication.

```bash
(
  set -a
  source ./.env.test
  set +a
  JAVA_TOOL_OPTIONS=-Duser.timezone=UTC ./mvnw -B -ntp verify
)
```

Open Session in View is disabled. User page reads fetch house affiliation using EntityGraph. Point history fetches its house, author, activity and last editor in its content query. ScoringService builds DTOs inside the service transaction.

The scoringHistoryUsesConstantStatementCountAcrossPageSizes test in ActivityAndPointTransactionRepositoryTests exercises the actual ScoringService.history path. It flushes fixtures and clears the persistence context before each read. Run it in the TEST environment with -Dtest=ActivityAndPointTransactionRepositoryTests#scoringHistoryUsesConstantStatementCountAcrossPageSizes. Hibernate statistics are enabled during the measurement. The PostgreSQL fixture measured **4 prepared SQL statements** on both a 2-row page and a 12-row page out of 13 records. The statements cover authorization, competition existence, the page content with its relationships, and the pagination count.

## Project status

The university MVP is complete. Planned corporate work includes final artwork, an animated scoreboard, a fullscreen ceremony, integration rehearsal, deployment, and a standalone static demo.
