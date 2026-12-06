# FlowPilot Backend

FlowPilot is a portfolio project for building configurable workflows with task assignments, approvals, conditional routing, audit trails, and process analytics. The backend is designed as a modular monolith.

The current backend starts, connects to PostgreSQL, applies its first Flyway migration, and exposes an Actuator health endpoint.

## Run locally

1. Install a Java 21 JDK and PostgreSQL. Set `JAVA_HOME` to the Java 21 installation or select Java 21 as the Project SDK in IntelliJ. The included Maven Wrapper supplies Maven 3.10.2.
2. In pgAdmin, create a PostgreSQL login role named `flowpilot_user` with a local password. Create a development database named `flowpilot` and select `flowpilot_user` as its owner so Flyway can create tables.
3. Set the environment variables below in the process that launches Spring Boot. In IntelliJ, open **Run → Edit Configurations**, select the application configuration, and use its **Environment variables** field. Keep the run configuration local and add `SPRING_PROFILES_ACTIVE=dev`.

| Variable | Local value |
| --- | --- |
| `FLOWPILOT_DB_URL` | `jdbc:postgresql://localhost:5432/flowpilot` (adjust the port if needed) |
| `FLOWPILOT_DB_USERNAME` | `flowpilot_user` |
| `FLOWPILOT_DB_PASSWORD` | The password you set for the local PostgreSQL role |

Run `FlowpilotBackendApplication` from IntelliJ. If the variables are set in your terminal, you can also launch from the repository root with `.\mvnw.cmd spring-boot:run` in PowerShell or `sh ./mvnw spring-boot:run` in a Unix shell.

Flyway applies scripts from `src/main/resources/db/migration` at startup. The first migration creates the `organizations` table. Hibernate is configured to validate entity mappings against the schema.

### Configuration profiles

`application.yaml` holds shared settings, including the datasource environment variables. Spring Boot loads the selected profile's settings on top of those shared settings.

| Profile | How to activate it | Behavior |
| --- | --- | --- |
| Development | `SPRING_PROFILES_ACTIVE=dev` | Binds the server to `127.0.0.1` for local development. Swagger UI and OpenAPI JSON are available. |
| Production | `SPRING_PROFILES_ACTIVE=prod` | Disables Swagger UI and the OpenAPI endpoints. Supply database settings through the deployment environment. |

Set the active profile in the environment that launches the app. With no active profile, Spring Boot uses the shared settings.

## Verify startup

Open `http://localhost:8080/actuator/health`. A healthy run returns HTTP `200` with `"status": "UP"`.

## API documentation

With the backend running, open `http://localhost:8080/swagger-ui/index.html` to browse the API. The generated OpenAPI JSON is available at `http://localhost:8080/v3/api-docs`.

`GET /api/organizations/{id}` looks up an organization by UUID and returns its ID, name, slug, and status. It returns `400` for an invalid UUID and `404` when the organization is absent. The endpoint is available only in the `dev` profile with `prod` inactive while organization authorization is being built.

## Backend tests

Run `./mvnw.cmd test` from PowerShell or `sh ./mvnw test` from a Unix shell. The default run includes a focused Spring MVC test for the validation error response and requires no database. Use plain JUnit tests for business rules that can be exercised without Spring.

To include the PostgreSQL integration tests, point the three datasource environment variables at a disposable PostgreSQL test database and add `-Dflowpilot.integration-tests=true` to the Maven test command. In PowerShell, quote the argument as `"-Dflowpilot.integration-tests=true"`. The tests check Flyway's migration history and exercise the organization lookup through Spring MVC and PostgreSQL. The successful lookup test inserts a demo organization inside a transaction that rolls back after the test.

## Application logging

Spring Boot writes logs to the console at `INFO` and above by default. To investigate a local issue, add `-Dlogging.level.com.flowpilot.flowpilot_backend=DEBUG` to the IntelliJ run configuration's **VM options**. This enables debug messages for FlowPilot code while keeping the root logger at `INFO`.

Use SLF4J parameterized messages, such as `log.info("Workflow instance {} started", instanceId)`. Log meaningful operations and diagnostic context such as instance IDs. Keep passwords, tokens, and sensitive form values out of logs. Audit events that record business actions belong in the database.

## Backend package structure

Organize Java code by business capability under `com.flowpilot.flowpilot_backend`. Each feature can have its own controllers, services, and repositories as it grows. The Spring Boot entry point lives in the root package so Spring can discover components in its subpackages.

| Planned package | Owns |
| --- | --- |
| `organization` | Organizations, memberships, and teams |
| `identity` | User accounts and authentication |
| `workflow` | Template definitions, validation, and published versions |
| `execution` | Workflow instances, transitions, tasks, and approvals |

Keep business rules with the feature that owns them. For example, `execution` can ask `workflow` for a published definition through a service and use it to advance an instance. Create packages as features are implemented, and mirror their structure in `src/test/java`.

### Layer conventions

| Layer | Responsibility | Example |
| --- | --- | --- |
| Controller (`@RestController`) | Handles HTTP routes, binds input, triggers request validation, and returns the response. Calls the service. | `OrganizationController` |
| Service (`@Service`) | Implements use cases and business rules. Defines transaction boundaries when a use case needs a transaction. | `OrganizationService` |
| Repository (`JpaRepository`) | Loads and stores entities and defines persistence queries. Spring Data provides the implementation. | `OrganizationRepository` |
| Entity (`@Entity`) | Maps persisted state to the database schema managed by Flyway. | `Organization` |
| DTO | Defines the fields accepted or returned by the API. Use separate request and response types when their fields differ. | `CreateOrganizationRequest`, `OrganizationResponse` |

Use constructor injection for controller and service dependencies. The controller calls the service, and the service calls the repository. Keep JPA entities inside the feature's implementation and return DTOs across its HTTP boundary.

### Entity-to-DTO mapping

Use Java records for request and response DTOs. Map fields explicitly so each endpoint exposes only the data in its API contract. For example, `CreateOrganizationRequest` can accept a name and slug, while `OrganizationResponse` can include the generated ID and status.

Have the service construct a response DTO before returning. If mapping needs related data, load and map it within the service transaction so serialization receives a fully populated DTO. Start with a small mapping method in the feature service and extract a feature-local mapper when multiple use cases reuse the same mapping.

For writes, pass request values to the service and let it apply domain rules when creating or updating an entity. Set server-owned fields such as organization status in the application or database.

### API error responses

Use Spring's `ProblemDetail` for structured API errors. JSON responses use `application/problem+json`. The HTTP status and the body's `status` should agree. Clients use the HTTP status for broad handling and can use `type` to distinguish a specific error when a custom type is defined. Treat `title` and `detail` as display text. The `instance` identifies the request path.

For example, a lookup for an organization that does not exist returns HTTP `404` with a body like this:

```json
{
  "type": "about:blank",
  "title": "Not Found",
  "status": 404,
  "detail": "The requested organization could not be found.",
  "instance": "/api/organizations/2a782f5e-8d25-4eb5-a205-0ff928c2163b"
}
```

| Status | When to use it |
| --- | --- |
| `400 Bad Request` | The request is malformed or fails input validation. |
| `404 Not Found` | The requested resource cannot be found. |
| `409 Conflict` | The request conflicts with current state, such as a duplicate organization slug. |
| `500 Internal Server Error` | An unexpected server failure occurred. Give the client a generic message and record diagnostic details in server logs. |

Keep response details safe to show to callers. Leave credentials, rejected sensitive values, SQL errors, and stack traces out of the response. The global exception handler currently provides Spring MVC's built-in mappings. Add mappings for business errors as their endpoints are implemented.

For request bodies, declare Jakarta Validation constraints on the request DTO and use `@Valid` on the controller's `@RequestBody` parameter. Invalid bodies return `400` with a Problem Detail response. The `errors` array identifies field violations, for example `[{"field":"name","constraint":"NotBlank"}]`. A request-level constraint can fail without identifying a specific field.

### List endpoints

Use zero-based offset pagination for list endpoints. Apply authorization and filters to the database query before sorting and selecting the page. For example, a future organization list could accept `GET /api/organizations?page=0&size=20&sort=name,asc&status=ACTIVE` and return matching organizations that the caller is allowed to see.

| Parameter | Convention |
| --- | --- |
| `page` | Zero-based page number. Defaults to `0` and must be nonnegative. |
| `size` | Defaults to `20`. Accept values from `1` through `100`. |
| `sort` | Optional `field,asc` or `field,desc`. Document allowed fields and the default order per endpoint. For organizations, use `createdAt,desc` by default. Append `id,asc` as a tie-breaker when IDs are not already the sort key. |
| Filters | Use named parameters such as `status`. Document accepted values per endpoint and combine different filters with AND. |

Return HTTP `400` using the API error contract for invalid pagination, sort, or filter values. Return HTTP `200` with an empty `items` array when the requested page has no results.

Use a response DTO with `items`, `page`, `size`, `totalElements`, and `totalPages`. Calculate totals from the same authorized and filtered result set. Keep the Spring Data `Page` type internal so the public response shape stays stable.
