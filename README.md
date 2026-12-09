# Hogwarts House Cup

Hogwarts House Cup is a server-rendered application for planning a competition, recording points for the four canonical houses, and publishing an official result. The university MVP includes a public scoreboard, professor registration and approval, a role-aware management interface, and a session-authenticated REST API with Swagger UI.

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

## Domain model

```mermaid
erDiagram
    HOUSE o|--o{ USER : affiliation
    USER ||--o{ COMPETITION : creates
    USER o|--o{ COMPETITION : finishes
    COMPETITION ||--|| COMPETITION_SETTINGS : owns
    COMPETITION ||--o{ ACTIVITY : contains
    ACTIVITY }o--o{ HOUSE : participants
    ACTIVITY }o--o{ USER : assigned_professors
    COMPETITION ||--o{ POINT_TRANSACTION : contains
    HOUSE ||--o{ POINT_TRANSACTION : receives
    USER ||--o{ POINT_TRANSACTION : authors
    USER o|--o{ POINT_TRANSACTION : edits
    ACTIVITY o|--o{ POINT_TRANSACTION : activity_results
```

The model uses OneToOne with a shared primary key for settings, OneToMany for competition activities, two ManyToMany associations for activity participants and assignments, and lazy ManyToOne references. The competition service creates its settings in the same transaction. The settings primary key is also a foreign key.

| Entity | Browser workflows and restrictions |
|---|---|
| User | Register a professor, list and open accounts, edit permitted fields, disable or delete. Referenced professors are retained and disabled. |
| House | Browse and view, restore a missing canonical house, edit metadata, delete an eligible unreferenced house outside an active competition. |
| Competition | List, view, create, update and delete eligible drafts. |
| CompetitionSettings | View and edit draft settings. Creation and deletion follow the owning competition. |
| Activity | List, view, plan, edit, manage participants and assignments, and delete where allowed by the lifecycle. Submit all participant results in one operation. |
| PointTransaction | Award bonuses and penalties, browse and open operations, correct and cancel with an audit reason. Activity result cancellation keeps the row at zero. Standalone cancellation removes the effective operation and retains its audit. |

## Accounts and competition lifecycle

Guests can browse houses, standings and published results. Public registration creates a pending professor. The Headmaster approves accounts and manages competition configuration, corrections, audit and publication. An approved professor can perform permitted scoring and activity operations irrespective of affiliation or assignment. Browser authentication uses a JDBC session and CSRF protection. Password changes revoke existing sessions.

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> IN_PROGRESS: Start competition
    IN_PROGRESS --> FINALIZING: Finish scoring
    FINALIZING --> FINISHED: Confirm preview and reveal
    FINISHED --> FINALIZING: Reopen with reason
```

Scoring and publication serialize on the competition row. Standalone requests use an idempotency key, and activity submissions write one complete participant batch. Equalization and Reveal confirm a server-side preview sequence. Reveal creates an immutable published revision. During correction the previous revision remains official.

## Local development

Prerequisites are a Java 21 JDK, Git, Docker with Compose, and PowerShell or Git Bash. Maven is supplied through the wrapper.

1. Copy the applicable tracked environment templates to ignored local files.

   ```bash
   cp .env.example .env
   cp .env.dev.example .env.dev
   cp .env.test.example .env.test
   ```

   Set local values for the Compose administrator password and the separate DEV and TEST database passwords. Use the example filenames and variables, with your own values. Keep the actual environment files private. The local PROD template is separate.

2. Start PostgreSQL on the loopback interface.

   ```bash
   docker compose up -d --wait postgres
   ```

3. On a new volume, provision the isolated databases. Run this in PowerShell and follow the script's instructions for enabling login and setting each application role's password.

   ```powershell
   Get-Content -Raw scripts/provision-local-databases.sql |
     docker compose exec -T postgres psql -X -U hogwarts_app -d postgres -f -
   ```

4. In .env.dev, set DEV_POSTGRES_PASSWORD to the DEV role password. To bootstrap a fresh DEV database, set HEADMASTER_USERNAME to your chosen name or leave the default headmaster, and set HEADMASTER_PASSWORD to a private initial password of at least 12 characters and at most 72 UTF-8 bytes. Startup preserves an existing account. Login redirects a first-time Headmaster to change the initial password and then requires a fresh login.

5. Start the DEV profile. Git Bash commands use the active Java 21 installation.

   ```bash
   (
     set -a
     source ./.env.dev
     set +a
     SPRING_PROFILES_ACTIVE=dev JAVA_TOOL_OPTIONS=-Duser.timezone=UTC ./mvnw -B -ntp spring-boot:run
   )
   ```

   Open http://127.0.0.1:8080. In IntelliJ IDEA, select Java 21 and the dev profile, load .env.dev as environment variables and use -Duser.timezone=UTC. The health endpoint is /actuator/health. Flyway owns the schema and Hibernate validates it on startup.

| Route | Purpose |
|---|---|
| /, /houses, /houses/{id} | Public landing page and house catalog |
| /display, /display/result | Standings and official result |
| /login, /register, /profile, /profile/password | Authentication and account pages |
| /admin, /admin/competitions | Dashboard and competition management |
| /admin/users, /admin/houses, /admin/ceremony/{id} | Headmaster workflows |
| /api/competitions, /api/point-transactions, /api/display/state | Representative REST resources |
| /swagger-ui/index.html, /v3/api-docs | Swagger UI and OpenAPI JSON for Headmasters in DEV and TEST |

## Swagger and Postman

Sign in at /login as the Headmaster and open /swagger-ui/index.html in the same browser. Springdoc supplies the CSRF header for state-changing requests. Swagger UI and OpenAPI are disabled in PROD.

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

The university MVP includes functional public and management pages, validation, persisted scoring, published revision history and REST documentation. The corporate presentation work is planned separately and includes final artwork, an animated scoreboard, a fullscreen ceremony, integration rehearsal, deployment and a standalone static demo.
