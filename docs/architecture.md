# FlowPilot architecture

```mermaid
flowchart LR
    Browser["Browser · React and TypeScript"] -->|Same-origin HTTP| Web["Nginx in Compose or Vite for development"]
    Web -->|API and health routes| Spring["Spring Boot · Java 21 modular monolith"]
    subgraph SpringModules["Backend modules in one application"]
        Identity["Identity"]
        Org["Organizations, roles and teams"]
        Definition["Workflow definitions and versioning"]
        Runtime["Execution, tasks and notifications"]
        Reporting["Audit and analytics"]
        Definition --> Org
        Runtime --> Org
        Reporting --> Org
    end
    Spring --- SpringModules
    Spring -->|JPA and JdbcClient| DB[("PostgreSQL")]
    Flyway["Flyway schema migrations"] --> DB
```

The browser uses a single origin. In Docker Compose, Nginx serves the frontend and proxies API calls to Spring Boot. Spring Boot owns permission checks, workflow state transitions, and persistence. PostgreSQL is reachable on the Compose network. Docker publishes only the loopback frontend port.

## Core data model

The diagram shows the operational relationships. Optional and historical references are annotated where they affect how to read the model. Flyway migrations are the schema source.

```mermaid
erDiagram
    USERS ||--o{ ORGANIZATION_MEMBERSHIPS : joins
    USERS ||--o{ REFRESH_SESSIONS : authenticates
    ORGANIZATIONS ||--o{ ORGANIZATION_MEMBERSHIPS : admits
    ORGANIZATIONS ||--o{ TEAMS : owns
    ORGANIZATION_MEMBERSHIPS ||--o{ TEAM_MEMBERS : participates
    TEAMS ||--o{ TEAM_MEMBERS : contains
    ORGANIZATIONS ||--o{ ROLES : defines
    ROLES ||--o{ MEMBERSHIP_ROLES : granted_as
    ORGANIZATION_MEMBERSHIPS ||--o{ MEMBERSHIP_ROLES : holds
    ROLES ||--o{ ROLE_PERMISSIONS : grants
    PERMISSIONS ||--o{ ROLE_PERMISSIONS : assigned_by
    ORGANIZATIONS ||--o{ WORKFLOW_TEMPLATES : owns
    WORKFLOW_TEMPLATES ||--o{ WORKFLOW_TEMPLATE_VERSIONS : versions
    WORKFLOW_TEMPLATE_VERSIONS ||--o{ WORKFLOW_NODES : defines
    WORKFLOW_TEMPLATE_VERSIONS ||--o{ WORKFLOW_EDGES : connects
    WORKFLOW_TEMPLATE_VERSIONS ||--o{ WORKFLOW_INSTANCES : pins
    WORKFLOW_INSTANCES ||--o{ EXECUTION_TOKENS : tracks
    EXECUTION_TOKENS ||--o{ TASKS : creates
    WORKFLOW_INSTANCES ||--o{ WORKFLOW_EXECUTION_EVENTS : records
    WORKFLOW_EXECUTION_EVENTS ||--o{ NOTIFICATIONS : produces
    TASKS ||--o{ TASK_COMMENTS : contains
    TASKS ||--o{ TASK_ATTACHMENTS : contains
    TASKS ||--o{ TASK_ASSIGNMENT_HISTORY : tracks
    ORGANIZATIONS ||--o{ ORGANIZATION_AUDIT_EVENTS : records
    ORGANIZATIONS ||--o{ WORKFLOW_COMMAND_RECEIPTS : scopes
```

Tasks can reference an assignee user, a team, or both after a claim. Execution tokens can reference a parent token for parallel branches. The template version and tenant keys constrain related runtime records. Audit events use resource identifiers to describe actions on different entity types.

## Engine execution

1. Publishing validates the draft graph and stores an immutable definition snapshot. Launch selects a published version and pins the run to it.
2. The engine starts at the single `START` node. Automatic transitions continue until a task, approval, join waiting for siblings, or terminal node is reached.
3. A human step creates an assignment. The backend checks the actor and instance revision before applying a task action. Decision nodes evaluate launch input or completed upstream task output and select one matching edge.
4. A parallel split creates child tokens. The matching join waits until all children arrive and then resumes the parent. An `END` node establishes the terminal outcome.
5. State changes, execution events, and optional idempotency receipts share a transaction. A competing mutation can return `409`. A failed engine transition can mark the run `FAILED` with an explanation. An unexpected infrastructure error rolls back the command.

## Decisions and trade-offs

| Decision | Benefit and trade-off |
| --- | --- |
| Modular monolith | One deployable unit and local transactions keep execution and audit events consistent. Independent scaling would require extracting modules later. |
| Immutable publishing | Every run is reproducible against its pinned version. Editors create another draft to make changes. |
| Relational tenant boundaries | Scoped lookups and composite foreign keys protect relationships across tenants. Authorization still needs active membership, a permission check, and ownership checks where applicable. |
| Optimistic revision checks and idempotency receipts | Conflicting updates are detected and successful commands can be retried safely. A stale caller needs to refresh, and cached task actions still require current authorization. |
| PostgreSQL attachment storage | Authorization and backup stay within the current stack. Large attachment volumes would justify object storage. The scanner integration point exists and has no engine configured by default. |
| Local demonstration | Compose gives reviewers a reproducible demo. A public deployment requires a production identity design and hosting configuration. |
