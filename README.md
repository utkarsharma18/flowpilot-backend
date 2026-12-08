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

`GET /api/organizations/{id}` looks up an organization by UUID in development. The caller needs a bearer token, an active account, and an active membership in the requested organization. Missing and inaccessible organizations return the same `404` response.

In development, send `POST /api/organizations` with a bearer access token and JSON fields `name` and `slug`. A slug uses lowercase letters, digits, and single hyphens between words. A successful request returns `201` with the new organization's ID, name, slug, and status. The response's `Location` identifies the organization. A duplicate slug returns `409`. The caller becomes an active member in the same transaction.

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

## User schema design

The `users` table will represent a person's account across FlowPilot. Organization membership and roles will be modeled separately, so one account can join multiple organizations with different permissions in each.

| Column | PostgreSQL type | Rule |
| --- | --- | --- |
| `id` | `UUID` | Primary key generated by the application. |
| `email` | `VARCHAR(320)` | Required. Trim on input and enforce case-insensitive uniqueness with a unique index on `lower(email)`. Use the same comparison for login lookups. |
| `password_hash` | `TEXT` | Required for the initial password-based accounts. Store the encoded password hash and keep it out of API responses and logs. |
| `full_name` | `VARCHAR(160)` | Required display name. Names can repeat. |
| `status` | `VARCHAR(20)` | Required. Default to `ACTIVE` and constrain values to `ACTIVE` or `SUSPENDED` for the initial release. This status applies to the account across organizations. |
| `timezone` | `VARCHAR(80)` | Required, defaults to `UTC`. Validate time zone IDs in the application when users can change this preference. |
| `created_at`, `updated_at` | `TIMESTAMPTZ` | Required, both default to the current timestamp on insert. The application sets `updated_at` on changes. |

Flyway migration `V2__create_users.sql` implements this design. PostgreSQL enforces email uniqueness even when two registration requests arrive concurrently.

In the `dev` profile with `prod` inactive, send `POST /api/auth/register` with JSON fields `email`, `fullName`, and `password`. Passwords must be 15 to 128 characters. Successful registration returns `201` with the user's `id`, `email`, and `fullName`. Invalid input returns `400`, and an email already registered with any capitalization returns `409`. The application stores a salted PBKDF2 hash. Registration does not issue a session or token.

New hashes use PBKDF2-HMAC-SHA-256 with 600,000 iterations and a random 16-byte salt. Each stored hash includes an algorithm identifier so settings can change over time. The encoder can still verify the unprefixed hashes created by the initial registration implementation.

### HTTP access policy

Spring Security allows `GET /actuator/health`. With `dev` active and `prod` inactive, it also allows registration, login, token refresh, logout, Swagger UI, and OpenAPI. Profile reads, organization creation, and membership management require a bearer token. The API uses stateless security. The listed write routes are exempt from CSRF checks because they do not use browser login cookies.

In development, set `FLOWPILOT_JWT_SECRET` to a Base64-encoded random key of at least 32 bytes before starting the app. Keep the key in the local run configuration or terminal environment. For example, set it for a PowerShell session with:

```powershell
$key = New-Object byte[] 32
$random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $random.GetBytes($key) } finally { $random.Dispose() }
$env:FLOWPILOT_JWT_SECRET = [Convert]::ToBase64String($key)
```

Send `POST /api/auth/login` with JSON fields `email` and `password`. Valid credentials for an active account return `200` with `accessToken`, `tokenType` (`Bearer`), `expiresIn` (900 seconds), and `refreshToken`. Invalid request fields return `400`. An unknown email, incorrect password, or suspended account returns the same `401` error.

Send `POST /api/auth/refresh` with the JSON field `refreshToken` to renew access. A successful refresh returns the same response fields and replaces the old refresh token. Always use the replacement for the next refresh. Refresh sessions expire seven days after login, and rotation preserves that deadline. Expired, previously used, or unrecognized refresh tokens return `401`, as do refresh attempts for suspended accounts. Migration `V3` stores the SHA-256 hash of each refresh token in PostgreSQL.

Send `POST /api/auth/logout` with the JSON field `refreshToken`. It returns `204 No Content` and invalidates that login's refresh session, including replacements issued in the same session. Separate logins keep their sessions. Repeating a logout with a well-formed token returns the same status. Clients should discard both tokens after logout. Previously issued access tokens expire on their original schedule.

Send the access token in the `Authorization: Bearer <token>` header. Spring Security verifies the signature, expiration, issuer, and audience. Organization endpoints check the caller's current membership in the requested organization. Local test contexts generate their own signing keys.

`GET /api/users/me` returns the signed-in user's `id`, `email`, `fullName`, `status`, and `timezone` in development. It requires a valid access token for an active account. In Swagger UI, select **Authorize**, paste the access token into **bearerAuth**, then execute the profile endpoint.

## Organization membership schema design

The `organizations` table represents the tenant. Flyway migration `V5` adds `organization_memberships` to connect users and organizations. One account can join multiple organizations, and each organization can have many accounts.

| Column | PostgreSQL type | Rule |
| --- | --- | --- |
| `id` | `UUID` | Primary key generated by the application. This gives future role assignments a stable membership reference. |
| `organization_id` | `UUID` | Required foreign key to `organizations.id`. |
| `user_id` | `UUID` | Required foreign key to `users.id`. |
| `status` | `VARCHAR(20)` | Required. Allow `INVITED`, `ACTIVE`, `SUSPENDED`, and `REMOVED`. Set the initial status explicitly. |
| `joined_at` | `TIMESTAMPTZ` | Set when the membership first becomes active. Required for an active membership and empty for a pending first invitation. |
| `created_at`, `updated_at` | `TIMESTAMPTZ` | Required. Default to the current timestamp on insert and set `updated_at` on later changes. |

Add a unique constraint on `(organization_id, user_id)` to prevent duplicate memberships, including during concurrent requests. Add an index on `(user_id, organization_id)` for looking up a user's organizations. Restrict foreign-key deletes so memberships stay available for history. A returning member reuses the existing row.

An active membership records the user's relationship to one organization. Access checks also consider the account and organization states. Role assignments will reference the membership when organization-scoped roles are designed. Organization creation should insert the organization and its creator's active membership in one transaction so they succeed together.

In development, callers with `membership:manage` can manage memberships with a bearer access token:

| Endpoint | Behavior |
| --- | --- |
| `GET /api/organizations/{organizationId}/members` | Lists memberships in pages. Defaults to `page=0&size=20`, with newest first. |
| `POST /api/organizations/{organizationId}/members` | Invites an existing active FlowPilot account using a JSON `email` field. Returns `201` with the membership in `INVITED` status. This records an invitation in FlowPilot without sending email. |
| `PATCH /api/organizations/{organizationId}/members/{membershipId}` | Sets membership status using a JSON `status` field. Supports activation, suspension, or removal when allowed by the current state. |

The creator's membership stays active. A removed member can be invited again through the POST endpoint. Requests for organizations the caller cannot manage return `404`. Duplicate invitations or invalid status transitions return `409`.

### Organization teams

In development, use a bearer token with the following routes. Team names are unique within an organization, ignoring case. `team:read` allows listing teams, and `team:manage` allows creating and updating them.

| Endpoint | Behavior |
| --- | --- |
| `GET /api/organizations/{organizationId}/teams` | Lists teams with `page` and `size` pagination. |
| `POST /api/organizations/{organizationId}/teams` | Creates a team with a JSON `name` field and optional `description`. Returns `201`. |
| `PATCH /api/organizations/{organizationId}/teams/{teamId}` | Updates `name`, `description`, or both. Omit a field to keep its value. Use an empty string to clear the description. |

Team membership routes build on the team URL:

| Endpoint suffix | Behavior |
| --- | --- |
| `GET /members` | An active organization member can list the team's active members with pagination. Each item returns `userId` and `joinedAt`. |
| `POST /members` | With `team:manage`, add an active member of the same organization with a JSON `userId`. Returns `201`, or `409` when the user is already on the team. |
| `DELETE /members/{userId}` | With `team:manage`, remove a user from a team. Returns `204`, including on retry. |

Removing a user from the organization also removes their team assignments. Suspension hides their assignments until the account and membership are active again. Migration `V8` enforces that each team member and team belong to the same organization.

### Organization roles and permissions design

Assign roles to an organization membership. The same user can be an admin in one organization and a member in another. A membership can hold multiple roles, and its effective permissions are the union of those roles. Each protected request checks the current account, organization, and membership status before evaluating permissions. JWTs identify the account, while PostgreSQL holds the current grants.

| Permission | `OWNER` | `ADMIN` | `MEMBER` |
| --- | --- | --- | --- |
| `organization:read` | Yes | Yes | Yes |
| `team:read` | Yes | Yes | Yes |
| `team:manage` | Yes | Yes | |
| `membership:manage` | Yes | Yes | |
| `role:assign` | Yes | | |

`membership:manage` covers listing, inviting, and changing membership status. `team:manage` covers creating and updating teams and adding or removing their members. `role:assign` covers grants and revocations for `ADMIN` and `MEMBER`. Protect the owner's role and membership from ordinary status changes and revocations. Assign `MEMBER` when a regular membership first becomes active. A suspension blocks access while preserving grants. Removal revokes the grants so a later invitation starts without elevated permissions.

| Table | Design |
| --- | --- |
| `roles` | One row per role per organization. Enforce unique `(organization_id, code)` and seed the three built-in roles for each organization. |
| `permissions` | Shared catalogue with globally unique permission codes. |
| `role_permissions` | Maps roles to permissions, with a unique `(role_id, permission_id)` pair. |
| `membership_roles` | Holds `organization_id`, `membership_id`, and `role_id`. Use composite foreign keys to enforce that the membership and role belong to the same organization, and a unique `(membership_id, role_id)` pair. |

Migration `V9` grants `OWNER` to recorded creators and `MEMBER` to existing active or suspended memberships. Organizations without a recorded creator need an explicit ownership decision. New organization creation seeds its roles and grants `OWNER` to the creator in the same transaction. Missing organizations and callers outside them receive `404`. An active member who lacks a required permission receives `403`.

Start with the three built-in roles. Add workflow permissions when workflow endpoints are implemented.

In development, owners can manage grants under `/api/organizations/{organizationId}/members/{membershipId}` using a bearer access token. These routes take no request body.

| Route | Behavior |
| --- | --- |
| `GET /roles` | Returns a JSON array of role codes assigned to the membership, such as `["ADMIN", "MEMBER"]`. |
| `PUT /roles/{role}` | Grants `ADMIN` or `MEMBER` to an active membership. Returns `204`, including on retry. |
| `DELETE /roles/{role}` | Revokes `ADMIN` or `MEMBER`. Returns `204` even if the role was already absent. |

The owner grant is protected. An owner can inspect it through the GET route. Grants apply only to the organization in the URL and take effect on the next permission check.

Organization, membership, team, and profile service methods also require the account ID passed by the caller to match the authenticated JWT subject. Organization services check current database permissions within their transaction, so a matching identity alone cannot grant access.
