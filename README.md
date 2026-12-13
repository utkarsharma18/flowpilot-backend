# FlowPilot

FlowPilot is a portfolio project for building configurable workflows with task assignments, approvals, conditional routing, audit trails, and process analytics. The backend is designed as a modular monolith.

| Review the project | Start here |
| --- | --- |
| Run the app | [Docker Compose setup](#run-the-full-stack-with-docker) |
| Try the workflows | [Sample templates and demo walkthrough](docs/demo.md) |
| Understand the design | [Architecture, ER diagram, and execution engine](docs/architecture.md) |
| Integrate with the backend | [API quick reference](docs/api.md) |
| Review the implementation | [Frontend repository](https://github.com/utkarsharma18/flowpilot-frontend) · [Backend CI](https://github.com/utkarsharma18/flowpilot-backend/actions/workflows/ci.yml) · [Frontend CI](https://github.com/utkarsharma18/flowpilot-frontend/actions/workflows/ci.yml) |

## Run FlowPilot locally

1. Start the Windows PostgreSQL service `postgresql-x64-19` in **Services** if it is stopped. The local application uses the `flowpilot` database on port `5432`. pgAdmin is optional.
2. In IntelliJ, open the project with Java 21 and run **FlowpilotBackendApplication**. Keep the `dev` profile and the datasource and JWT environment variables in that local run configuration. Spring Boot applies pending Flyway migrations at startup. [Backend health](http://127.0.0.1:8080/actuator/health) should return `UP`.
3. Open the standalone FlowPilot frontend checkout in PowerShell. Run the commands below with Node.js 24 installed, or use the Node 24 npm commands in [Frontend development](#frontend-development) if your system Node is older. [Frontend repository](https://github.com/utkarsharma18/flowpilot-frontend)

   ```powershell
   npm.cmd ci
   npm.cmd run dev
   ```

4. Open [FlowPilot](http://127.0.0.1:5173). The overview's **Backend status** card checks the connection through Vite. Use IntelliJ's Stop button and Ctrl+C in the frontend terminal to stop apps started from those windows.

## Walkthrough

FlowPilot turns a repeatable process into a workflow. A **template** defines its steps and routing. A **published version** freezes the definition. A **run** uses one published version and creates **tasks** as execution reaches each human step.

1. **Create a workspace.** Register or sign in, open **Organizations**, and create an organization named `Operations Demo` with slug `operations-demo`. The creator is the owner. To try team assignment later, register another account, invite its email under **Members**, activate the membership, then add it to a team.
2. **Design a purchase review.** Inside the organization, open **Workflows** and create `Purchase request`. Add **Start**, **Task**, **Approval**, and two **End** nodes. Name the task `Collect receipt` and the approval `Review purchase`. Choose your own user in both assignment forms and save each node. Name the ends `Accepted` and `Declined`, and set the latter's outcome to `REJECTED`.
3. **Connect and publish.** Link **Start → Collect receipt → Review purchase**. Connect **Review purchase → Accepted** with outcome `APPROVED` and **Review purchase → Declined** with `REJECTED`. Use **Add transition** if you prefer selecting nodes over dragging their handles. Save the layout if you moved nodes. Select **Validate draft**, address any highlighted issues, then **Publish draft**.
4. **Run the process.** Open **Workflow runs**, select the published version, and launch it with `{"amount":500}` or a blank input. The run shows the current step and its timeline. Open **My tasks**, complete **Collect receipt** with output such as `{"receiptProvided":true}`, then open **Review purchase** and select **Approve** or **Reject**. Open the run again to see the outcome and the full timeline.
5. **Explore operations.** On a task, open the collaboration tabs to post a comment, attach a file, or view its assignment history. **Notifications** shows new work and run outcomes. **SLA monitoring** shows open deadlines when a task was configured with a due date. **Audit history** lets a workflow manager search activity, and **Analytics** shows durations and outcome rates after runs finish. Bottlenecks appear after at least three completions of the same step in a published version.

For an automation example, add a **Decision** to a later draft with field `input.amount`, operator `GREATER_THAN`, and value `500`. Give its `TRUE` and `FALSE` transitions different next steps. **Create new draft** copies the latest published version, so existing runs remain pinned to the version they started with.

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

## Run the full stack with Docker

Keep `flowpilot-backend` and `flowpilot-frontend` next to each other. Start Docker Desktop in Linux-container mode, then run the commands below from the backend checkout in PowerShell. The first block creates an ignored `.env` file if you do not already have one.

```powershell
if (!(Test-Path -LiteralPath .env)) {
    $jwtKey = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($jwtKey) } finally { $rng.Dispose() }
    @(
        "FLOWPILOT_DB_PASSWORD=$([Guid]::NewGuid().ToString('N'))"
        "FLOWPILOT_JWT_SECRET=$([Convert]::ToBase64String($jwtKey))"
    ) | Set-Content -LiteralPath .env -Encoding ascii
}
docker compose up --build --detach --wait
```

Open [FlowPilot](http://127.0.0.1:8081) and register an account. This local stack enables the development authentication profile. Only Nginx publishes a host port, and it binds to loopback. Nginx forwards `/api` and `/actuator` to Spring Boot on the Compose network. Spring Boot connects to the `db` service and applies Flyway migrations.

Use `docker compose ps` to check service health, `docker compose logs -f` to follow startup, and `docker compose down` to stop the stack. The named volume preserves its PostgreSQL data across stops and recreations. This stack has its own database and starts without the accounts or workflows from your local PostgreSQL installation. Keep the original generated database password for that volume. Use `.env.example` for the supported path and port overrides.

## Verify startup

Open `http://localhost:8080/actuator/health`. A healthy run returns HTTP `200` with `"status": "UP"`.

## API documentation

With the backend running, open `http://localhost:8080/swagger-ui/index.html` to browse the API. The generated OpenAPI JSON is available at `http://localhost:8080/v3/api-docs`.

`GET /api/organizations/{id}` looks up an organization by UUID in development. The caller needs a bearer token, an active account, and an active membership in the requested organization. Missing and inaccessible organizations return the same `404` response.

In development, send `POST /api/organizations` with a bearer access token and JSON fields `name` and `slug`. A slug uses lowercase letters, digits, and single hyphens between words. A successful request returns `201` with the new organization's ID, name, slug, and status. The response's `Location` identifies the organization. A duplicate slug returns `409`. The caller becomes an active member in the same transaction.

## Backend tests

GitHub Actions runs the backend verification suite with Testcontainers and builds the Docker image on pull requests and pushes to `main`. The [Azure deployment design](docs/azure-deployment.md) records the hosted topology and production prerequisites.

Run `./mvnw.cmd test` from PowerShell or `sh ./mvnw test` from a Unix shell. The default run includes a focused Spring MVC test for the validation error response and requires no database. Use plain JUnit tests for business rules that can be exercised without Spring.

With Docker running, use `./mvnw.cmd -Ppostgres-testcontainers test` in PowerShell or `sh ./mvnw -Ppostgres-testcontainers test` on Unix. The profile runs Flyway and the PostgreSQL integration suite against a disposable PostgreSQL 18 container. Spring test contexts share the container for the Maven test run.

To run the same integration suite against an existing disposable PostgreSQL test database, point the three datasource environment variables at it and add `-Dflowpilot.integration-tests=true` to the Maven test command. In PowerShell, quote that argument as `"-Dflowpilot.integration-tests=true"`. The suite covers persistence, workflow execution, authorization, and tenant isolation.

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

## Workflow definition schema design

A workflow template belongs to one organization. The template keeps a stable identity across revisions. Each version owns its own graph, so a running workflow can keep using the exact version it started with.

Flyway migration `V10` creates the four tables below. Hibernate maps them in the `workflow` package. The initial node types are `START`, `END`, `TASK`, `APPROVAL`, and `DECISION`.

| Table | Fields and constraints |
| --- | --- |
| `workflow_templates` | UUID `id`, `organization_id`, `name`, optional `description` and `category`, `status`, `created_by`, and timestamps. Index `(organization_id, status, updated_at DESC)` for the template list. |
| `workflow_template_versions` | UUID `id`, `template_id`, positive `version_number`, `status`, `created_at`, optional `published_by` and `published_at`, and `definition_json` for the published snapshot. Enforce unique `(template_id, version_number)` and at most one `DRAFT` version per template. |
| `workflow_nodes` | UUID `id`, `template_version_id`, `node_key`, `node_type`, `name`, `config_json`, and optional editor coordinates. Enforce unique `(template_version_id, node_key)`. |
| `workflow_edges` | UUID `id`, `template_version_id`, `edge_key`, `source_node_id`, `target_node_id`, and optional `label` and `condition_json`. Enforce unique `(template_version_id, edge_key)` and use composite foreign keys to ensure both endpoints belong to this version. |

Store graph structure in node and edge rows. Use JSONB for node-specific settings and edge conditions, such as an approval rule or amount threshold. The draft graph is edited through those rows. On publish, generate `definition_json` from the validated graph in the same transaction, so the published snapshot and the graph agree.

Create a template and its first draft together. Allocate version numbers under a lock on the template to prevent concurrent edits from creating competing drafts. Publishing freezes the version, nodes, and edges. To revise it, copy the graph into a new draft with new row IDs and preserve the node and edge keys for continuity. An already-published template remains available while a new draft is edited. Archiving prevents new launches and preserves published versions for existing instances.

Scope every template and graph query through the owning organization. The database enforces references and uniqueness. The publishing service checks workflow rules such as a single start node, valid branches, and reachable end nodes. Drafts can be incomplete while being edited.

### Workflow template API

The development routes under `/api/organizations/{organizationId}/workflow-templates` require a bearer token and `workflow:manage`, granted to owners and admins by migration `V11`.

| Method and suffix | Behavior |
| --- | --- |
| `POST` | Creates a template and its first draft. Send `name` and optional `description` and `category`. Returns `201` and a `Location` header. |
| `GET` | Lists templates using `page` and `size`. |
| `GET /{templateId}` | Returns template metadata and its `draftVersionId`. |
| `PATCH /{templateId}` | Updates draft metadata. Omitted or null fields keep their values. Use an empty string to clear the description or category. |
| `DELETE /{templateId}` | Deletes an unpublished draft template and its graph. Returns `204`. Published or archived templates return `409`. |

### Workflow draft nodes

Use `/{templateId}/nodes` under the workflow template URL. `POST` creates a node in the current draft with required `nodeKey`, `nodeType`, and `name`. The optional fields are `config` (a JSON object), `positionX`, and `positionY`. A node key stays fixed and is unique within its draft. `GET` lists nodes with pagination. Use `GET`, `PATCH`, or `DELETE` at `/{templateId}/nodes/{nodeId}` to read, edit, or remove one node. PATCH keeps omitted or null fields and replaces the entire config when supplied. Delete returns `409` while an edge references the node.

| Node type | Purpose | Supported configuration at this stage |
| --- | --- | --- |
| `START` | Entry point. | Use an empty configuration for a basic start. |
| `PARALLEL_SPLIT` | Starts all outgoing branches. | Set `config.joinNodeKey` to the key of its matching join. |
| `PARALLEL_JOIN` | Waits for the split's branches before continuing. | Use an empty configuration. |
| `END` | Stops the workflow. | Use an empty configuration for a basic end. |
| `TASK` | Work assigned to a person or team. | `instructions`, `dueInHours`, `formSchema`, and `assignee`. |
| `APPROVAL` | Waits for an approval or rejection. | `instructions`, `dueInHours`, `approver`, and `requireComment`. Model approval and rejection as outgoing edges. |
| `DECISION` | Selects an outgoing path based on workflow data. | Set `field`, `operator`, and a comparison `value` where the operator requires one. |

Task and approval settings may be incomplete while drafting. When supplied, `instructions` is a string of up to 2,000 characters, `dueInHours` is a whole number from 1 to 8,760, `formSchema` is a JSON object, and `requireComment` is a boolean. An `assignee` or `approver` is an object with `type` (`USER` or `TEAM`) and `id` (UUID). A user must have an active account and membership in the organization. A team must belong to the organization. Invalid settings return `400`. These APIs store definitions for later execution.

### Workflow draft edges

Use `/{templateId}/edges` under the workflow template URL. `POST` requires `edgeKey`, `sourceNodeId`, and `targetNodeId`, with optional `label` and `condition` (a JSON object). The node IDs must both be in the current draft. Edge keys are unique within that draft. `GET` lists edges with pagination. Use `GET`, `PUT`, or `DELETE` at `/{templateId}/edges/{edgeId}` to read, replace, or remove an edge. PUT keeps the key and replaces the endpoints, label, and condition. Omitted optional fields are cleared. Conditions are stored for later validation and execution.

### Validate a workflow draft

Send `POST /api/organizations/{organizationId}/workflow-templates/{templateId}/validate` with a bearer access token and no body. It returns `200` with `valid` and an `issues` array. Each issue includes a code, message, and the relevant `nodeKey` or `edgeKey` when available. Validation leaves the draft editable.

- A draft needs exactly one `START` with no incoming edges, and at least one `END` with no outgoing edges. Each node must be reachable from `START` and able to reach an `END`. Cycles are rejected, even in disconnected parts of the graph.
- `START` and `TASK` each need one outgoing edge with no condition. A task also needs an eligible assignee.
- `APPROVAL` needs an eligible approver and one edge per outcome. Set each edge's `condition` to `{"outcome":"APPROVED"}` or `{"outcome":"REJECTED"}`.
- `DECISION` needs one edge with `{"outcome":"TRUE"}` and one with `{"outcome":"FALSE"}`. For example, use node config `{"field":"request.amount","operator":"GREATER_THAN","value":500}`. Numeric comparisons take numbers. `CONTAINS` takes a string, `IN` takes a nonempty array of scalars, equality takes a scalar, and `IS_EMPTY` and `IS_NOT_EMPTY` omit `value`.
- An `END` can specify `COMPLETED`, `REJECTED`, or `CANCELLED` in `config.outcome`. The default is `COMPLETED`.

### Publish and inspect workflow versions

Use these routes under `/api/organizations/{organizationId}/workflow-templates/{templateId}`. All require the development profile and the same workflow management permission as draft editing. The POST routes take no body.

| Route | Behavior |
| --- | --- |
| `POST /publish` | Revalidates the current draft and publishes its metadata and graph as an immutable snapshot. Returns `200` with `version` and `definition`. An invalid graph returns `422` with validation issues. |
| `POST /versions/draft` | Copies the latest published graph into a new draft and returns `201`. Copied nodes and edges get fresh IDs and retain their keys. |
| `GET /versions` | Lists versions newest first, with standard pagination and publication metadata. |
| `GET /versions/{versionId}` | Returns metadata and the published snapshot for one version. A draft has no snapshot. Use the existing node and edge routes to edit its graph. |

A template stays `PUBLISHED` while a later draft is edited. Publishing with no draft or starting a second draft returns `409`. Metadata changes on a new draft leave earlier snapshots intact. PostgreSQL triggers in migration `V12` protect published version, node, and edge rows from changes.

## Workflow execution

Migration `V13` adds `workflow_instances`, `execution_tokens`, and `tasks`. Each instance holds its launch input and pins the published version. Each execution token tracks a position in that version. Entering a TASK creates one task with the node's assignee and due date. Completing that task saves the output and advances its token in the same transaction. An END finishes the instance with the configured outcome, defaulting to `COMPLETED`.

Use a bearer token in the development profile. Active organization members with `workflow:run` can launch workflows and view instance metadata. Task access is scoped to the assignee and eligible members of an unclaimed team queue. Launch inputs and completion outputs are stored as JSON objects and omitted from the metadata responses.

| Route under `/api/organizations/{organizationId}` | Behavior |
| --- | --- |
| `POST /workflow-instances` | Send `templateId`, optional `versionId`, and optional `input`. Returns `201` with the instance and its `Location`. Omit `versionId` to use the latest published version. |
| `GET /workflow-instances`, `GET /workflow-instances/{instanceId}` | List instances with pagination or read one instance's status, pinned version, and current node. |
| `GET /tasks/my`, `GET /tasks/{taskId}` | List assigned tasks and eligible unclaimed team work, or read one visible task. |
| `POST /tasks/{taskId}/claim` | An eligible team member becomes the assignee of an unclaimed task. |
| `POST /tasks/{taskId}/start` | The assignee moves an assigned task to `IN_PROGRESS`. |
| `POST /tasks/{taskId}/complete` | The assignee completes an assigned or in-progress task. Optionally send `{"output":{...}}`. Completing a task again returns `409`. |

### Approvals and conditional execution

An `APPROVAL` node creates a task assigned to its configured approver. The same team claim rules apply. Use `POST /tasks/{taskId}/approve` or `POST /tasks/{taskId}/reject` with an optional JSON body such as `{"comment":"Reviewed"}`. The comment is required when the node config sets `requireComment`. A successful action completes the task, records `approvalOutcome` and `decisionComment`, and follows the edge for that outcome. To finish an instance as `REJECTED`, route to an END with that outcome.

`DECISION` nodes run automatically and follow exactly one `TRUE` or `FALSE` edge. A field can refer to launch input (`input.request.amount`, or `request.amount` for short) or the JSON output of a completed task (`tasks.prepare-request.amount`). Approval tasks expose their outcome at `tasks.<nodeKey>.outcome`. Paths traverse object keys. The evaluator uses the documented operator list with typed JSON comparisons and no scripts. A missing field is empty and otherwise makes comparisons false. Numeric comparisons require numbers and text comparisons are case-sensitive.

Task form schemas are stored as definition metadata.

### Parallel branches and joins

Migration `V16` allows multiple tokens per instance. A split requires at least two unconditional edges to distinct targets. The split creates one child token per edge and parks its own token until every child reaches the matching join. The join closes those child tokens and resumes the parent through its single unconditional outgoing edge. Each split owns a distinct join. Nested split/join pairs are supported, and publication rejects paths that merge or end before their matching join.

Instance responses now include `activeTokens`, ordered by node key and token ID. Each entry includes `tokenId`, `nodeId`, `nodeKey`, and `waitingAtJoin`. A running instance with multiple active branches returns null for `currentNodeId` and `currentNodeKey`. Finished instances return an empty `activeTokens` list and the final position of their original token, when available.

Decisions read completed task output from upstream nodes. To use outputs from sibling branches, place the decision after their join. Concurrent branch updates use the instance revision check. If a task action returns a stale-state `409`, refresh the instance and retry the action if it still applies. Execution history records the split and the release of its join.

### Execution reliability

Migration `V15` adds an instance revision, an execution event log, and idempotency receipts. Each command saves its state changes, events, and optional receipt in one database transaction. Task actions and cancellation update the instance only if its revision still matches the one they read. A competing change or duplicate completion without a matching idempotency key returns `409`.

Send an optional `Idempotency-Key` header on launch, claim, start, complete, approve, reject, or cancel. Use 1–128 visible ASCII characters, such as a UUID. A matching retry by the same account in the same organization replays the original response when the caller still has the required access. Cached task actions require current assignment, and cancellation retries recheck permission. Reusing the key for a different action, resource, or request body returns `409`. Requests that roll back leave the key available for retry.

| Route relative to `/api/organizations/{organizationId}` | Behavior |
| --- | --- |
| `GET /workflow-instances/{instanceId}/history` | Returns a paginated, oldest-first history with event type, actor, timestamp, and node or task IDs when applicable. Events are recorded for actions taken after V15 is applied. |
| `POST /workflow-instances/{instanceId}/cancel` | The starter or a caller with `workflow:manage` can cancel a running instance. Send no body. The response contains the cancelled instance, and its open tasks and tokens are closed in the same transaction. |

If the engine cannot continue because of a workflow problem such as an unavailable assignee, it records `FAILED`, a `failureReason`, and a history event, then closes any open work. A task decision or output accepted before that failure remains recorded. After completing a task, fetch the instance to see its resulting workflow status. Unexpected infrastructure errors roll back the command.

## Frontend development

The React and TypeScript application lives in the separate FlowPilot frontend repository. Vite serves it locally and builds static assets. React Router owns navigation. TanStack Query manages backend data, including the health check shared by Overview and System status. [Frontend repository](https://github.com/utkarsharma18/flowpilot-frontend)

Use Node.js 24 and npm. Start Spring Boot on port 8080 using your existing local configuration, then run these commands from the frontend checkout root.

```powershell
npm.cmd ci
npm.cmd run dev
```

Open [FlowPilot locally](http://127.0.0.1:5173). The overview checks `/actuator/health` and offers a retry if the backend is unavailable. Use the Spring Boot `dev` profile for registration, sign-in, and workspace management.

Registration creates an account and returns to sign-in. Access tokens stay in memory. The rotating refresh token is stored in this tab's session storage so a reload can restore the session. Protected requests share one in-flight refresh per tab and retry once on HTTP `401`. Sign-out clears local session data and asks the backend to revoke the refresh session.

`GET /api/organizations` returns the caller's active organizations and effective permissions. The frontend uses those permissions to show organization member and team controls. Server-side authorization still applies to every request. An invitation is recorded for an existing account and appears in that account's organization list after an authorized manager activates it.

### Workflow designer

With `workflow:manage`, open **Workflows**, choose an organization, and create or open a template. Click a node in the palette to add it at the default position or drag it directly onto the React Flow canvas. Connect a source handle to a target handle, or use **Add transition** to choose the endpoints from the properties panel. For decisions and approvals, configure the outcome on each outgoing transition.

Template details, node properties, and transitions save through their individual forms. Dragged node positions stay in the browser until you select **Save layout**. Use **Validate draft** to find problems before publishing. **Publish draft** runs server validation again and creates an immutable version. Open a read-only graph from **Version history**, or use **Create new draft** to edit a copy of the latest published version.

The designer supports the node types currently accepted by Spring Boot, with access scoped to each organization. The BRD also specifies notification nodes, draft duplication, template retirement, and a template visibility field. These require backend functionality beyond the Phase 6C roadmap tasks.

### Workflow runs and My tasks

With `workflow:run`, open **Workflow runs** and select an organization. Choose a published version and optionally enter a JSON input object. The run detail shows the pinned version, active branches, joins waiting for other branches, and a paginated execution timeline. The starter or a workflow manager can cancel a running instance. Runs and task screens refresh every 15 seconds while open.

Open **My tasks** to see your assignments and claimable team tasks. Claim a team task before acting on it, then start it or submit its completion output. Approval tasks offer **Approve** and **Reject**, with a required comment when the workflow specifies one.

`GET /api/organizations/{organizationId}/workflow-launch-options` supplies the published versions available to runners. `GET /api/organizations/{organizationId}/workflow-instances/{instanceId}/definition` supplies the pinned template name and node names used in the progress and timeline views. Both use the existing organization-scoped execution permission.

### SLA monitoring

Set **Due in hours** on a task or approval node. The deadline starts when the runtime creates the task from the pinned workflow version. Optionally add **Reminder hours before due** and an escalation to the organization’s **Owner** or **Admin** role. The escalation delay starts at the deadline, and zero means escalation as soon as the deadline is reached.

The API uses `dueInHours`, `reminderBeforeHours`, and `escalation: {"role":"OWNER","afterOverdueHours":2}` in the node configuration. The deadline is 1–8,760 whole hours. A reminder lead time must fit within the deadline. Escalation delays accept 0–8,760 whole hours.

Migration `V17` stores scheduled and recorded milestones on each task. The scheduler processes up to 200 eligible tasks per check and records reminder, overdue, and escalation events in the execution timeline. It skips reminders once the deadline has passed. Set `flowpilot.sla.check-delay` to change the default 30-second interval or `flowpilot.sla.enabled=false` to disable scheduled checks.

In an organization, **SLA monitoring** lists open deadlines and overdue tasks. **Escalated to my roles** shows open escalations targeted to the signed-in manager’s roles. The dashboard detects overdue work from its due date, even before the next scheduled check. Escalation records the task for role-based review while the current assignee retains responsibility.

### In-app notifications

Open **Notifications** in an organization to view the inbox, filter unread items, or mark an item read or unread. Task assignments and approval requests go to the assignee or eligible team members. Reminders and overdue notices go to the recipients eligible when the check runs. Escalations go to active members with the configured role. Workflow completion and rejection go to the starter.

Migration `V18` creates notifications from new execution events in the same transaction. A unique event-and-recipient constraint prevents duplicate delivery when work is retried. The inbox polls every 15 seconds and offers a manual refresh.

Use `GET /api/organizations/{organizationId}/notifications` with optional `unread`, `page`, and `size` parameters. Use `PUT /api/organizations/{organizationId}/notifications/{notificationId}/read` with `{"read":true}` or `{"read":false}` to update the caller’s own notification.

### Task collaboration

Open a task from **My tasks** or from a task event in the execution timeline. The task page includes **Comments**, **Attachments**, and **Assignment history**. Current assignees, eligible members of an unclaimed task’s team, and workflow managers can access the collaboration record. Workflow managers can reassign open tasks to an active organization user or to a team. A reassignment to a team puts the task back in the claim queue. The deadline remains tied to the original task.

Under `/api/organizations/{organizationId}/tasks/{taskId}`, use `GET /comments`, `GET /attachments`, and `GET /assignment-history` for paginated lists. Post `{"body":"…"}` to `/comments`, upload multipart field `file` to `/attachments`, and download from `/attachments/{attachmentId}`. Send either `userId` or `teamId` to `PUT /assignment`.

Migration `V19` records existing assignments as a baseline and tracks later assignments, claims, and reassignments. For local development, attachments are stored privately in PostgreSQL and downloaded through the authenticated task API. Uploads accept PDF, PNG, JPEG, and UTF-8 text up to 5 MiB. The production object-storage and malware-scanning integrations specified in the BRD are pending.

### Audit history and analytics

Workflow managers can open **Audit history** and **Analytics** inside an organization. Audit search matches event names, actor names, and resource types. Use actor or resource UUIDs to narrow the results. The audit combines execution history with new records for workflow publication, draft creation, membership and role changes, team changes, comments, and uploads. Comment bodies and attachment content stay out of audit records.

Analytics defaults to the last 30 days and supports a date range and workflow filter. The range selects workflows by start time and tasks by creation time. Average completion time uses successfully completed workflows or completed tasks. Success and rejection rates use all finished runs as the denominator. SLA compliance uses completed tasks with deadlines. Open overdue rate uses open tasks with deadlines. A missing denominator leaves the rate undefined.

Bottlenecks rank steps by average completion time within each published version and require at least three completed tasks. Select a step to inspect the slowest runs. Open workload groups tasks by assigned user or unclaimed team and shows current average age and overdue count.

The organization-scoped API provides `GET /audit`, `GET /analytics/overview`, `GET /analytics/workflows/{templateId}`, `GET /analytics/bottlenecks`, `GET /analytics/bottlenecks/{nodeId}/tasks`, and `GET /analytics/assignees`. Use ISO timestamps for `from` (inclusive) and `to` (exclusive). Reports accept a range of up to 366 days.

#### Local PostgreSQL performance baseline

Measured with `EXPLAIN (ANALYZE, BUFFERS, TIMING OFF)` on PostgreSQL 19 using session-local fixture tables copied from the application schema. The dataset contained 12 organizations, 60,000 runs, 180,000 tasks, and 540,000 execution events. The measured organization had 20,000 runs and 60,000 tasks. The inbox used a 20-row page, and both report queries used a 30-day window. Audit search used the term `completed`. Values are medians of three runs after an initial warm-up. They measure database execution time on one local fixture.

| Query | Before | After |
| --- | ---: | ---: |
| My Tasks page | 27.368 ms | 0.377 ms |
| My Tasks count | 0.553 ms | 0.127 ms |
| Analytics overview task aggregate | 43.877 ms | 19.304 ms |
| Audit search page | 105.708 ms | 68.519 ms |
| Audit search count | 76.580 ms | 68.266 ms |

The inbox reads direct assignments and unclaimed team tasks through their existing indexes, then fetches details for the selected page. Migration V21 adds a task index on organization and creation date for reporting. Audit search filters and pages events before joining actor display names. The fixture returned identical page contents and counts before and after the inbox and audit changes.

The measured reads use set-based JDBC queries. Workflow node and edge lists map scalar JPA rows in pages, so the reviewed list paths have no lazy association load per item. Publication validation still checks configured assignees individually through JDBC. Measure that separately if large workflow definitions become common. A concurrent HTTP load test would be needed to establish application p95 and throughput.

On Windows, if the system Node version is older and your Node installation includes npm, you can run these equivalents from the frontend checkout root using Node 24 from npm's cache.

```powershell
$npmCli = Join-Path (Split-Path (Get-Command npm.cmd).Source) 'node_modules/npm/bin/npm-cli.js'
npm.cmd exec --yes --package=node@24 -- node $npmCli ci
npm.cmd exec --yes --package=node@24 -- node $npmCli run dev
```

Vite forwards `/api` and `/actuator` to the backend during development and local preview. To change the backend port, copy `.env.example` to `.env.local` in the frontend checkout and set `BACKEND_PROXY_TARGET`. Leave `VITE_API_BASE_URL` blank for same-origin requests. `VITE_` values are included in the browser bundle, so use them only for public configuration.

Use `npm.cmd run build` from the frontend checkout to type-check and build into `dist/`. A deployed frontend host needs a route fallback to `index.html` and a backend route for API calls when using the same origin.
