# CareFlow API

REST API for CareFlow Service Operations, a field-service work-order and SLA tracking platform for facilities teams.

## Implemented starter scope

- Sites, assets, technicians, work orders, and immutable status-history records
- Work-order creation, search, filtering, paging, sorting, assignment, and controlled status transitions
- Dashboard counts for open, overdue, unassigned, and critical work
- Bean Validation, centralized Problem Details responses, Flyway migrations, optimistic locking, and health endpoints
- Realistic demonstration data for three customer sites
- JUnit 5, Mockito, and AssertJ unit tests for core workflow rules

## Technology baseline

- Java 21
- Spring Boot 4.1.1
- Maven 3.9+
- PostgreSQL 18.6
- Flyway, Spring Data JPA, Spring MVC, Validation, Actuator, JUnit 5

## Local setup with IntelliJ IDEA

1. Install JDK 21 and Docker Desktop. IntelliJ IDEA 2025.3 or newer is recommended.
2. Open this `careflow-api` folder as a Maven project.
3. Set **Project SDK** and the Maven runner JRE to Java 21.
4. Start the repository-local PostgreSQL service from this folder:

   ```powershell
   docker compose up -d
   ```

5. Run `CareFlowApplication` with the **`dev` profile selected explicitly**:
   IntelliJ: Run > Edit Configurations > *Active profiles* = `dev`. The application refuses to start
   if no profile is selected, so demo data is never loaded by accident.

## Commands

```powershell
# Unit tests only (no Docker)
mvn test "-DexcludedGroups=integration"

# Everything (Docker required)
mvn clean verify

# Start the API locally (dev profile = demo data)
mvn spring-boot:run "-Dspring-boot.run.profiles=dev"
```

API base URL: `http://localhost:8080/api/v1`

Health check: `http://localhost:8080/actuator/health`

## Useful requests

Log in first. Every endpoint except login needs a token.

```powershell
$login = Invoke-RestMethod -Method Post http://localhost:8080/api/v1/auth/login `
  -ContentType 'application/json' `
  -Body '{"email":"planner.pat@careflow.local","password":"Planner#2026"}'
$h = @{ Authorization = "Bearer $($login.token)" }

Invoke-RestMethod http://localhost:8080/api/v1/dashboard/summary -Headers $h
Invoke-RestMethod "http://localhost:8080/api/v1/work-orders?status=NEW&priority=CRITICAL" -Headers $h
```
## Environment variables

| Variable | dev default | non-local |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/careflow` | required |
| `DB_USERNAME` | `careflow` | required |
| `DB_PASSWORD` | `careflow` | required, must not be `careflow` |
| `CORS_ALLOWED_ORIGIN` | `http://localhost:5173` | required, single http(s) origin |
| `CAREFLOW_JWT_SECRET` | dev-only value | required, ≥32 bytes, not the dev value |
| `CAREFLOW_JWT_EXPIRATION_MS` | `900000` | `900000` (allowed 60000–86400000) |
| `SERVER_PORT` | `8080` | `8080` |

See `Docs/DATABASE_ENVIRONMENTS.md` for profiles, migration locations and upgrade notes.

## Architecture

The code is organized by domain, repository, service, API/DTO, configuration, and exception-handling concerns. Controllers stay thin; transactions and workflow rules live in services; persistence entities are not returned directly from REST endpoints.

## Repository independence

This folder is a complete backend repository. It does not require files from the frontend repository or a shared parent directory. The frontend is an API client and can be hosted, versioned, and released separately.

See `Docs/API_CONTRACT.md` for endpoints and `Docs/BACKLOG.md` for the backend delivery roadmap.
