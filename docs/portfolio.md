# FlowPilot portfolio notes

## Resume entry

**FlowPilot — Multi-tenant workflow automation platform**

Java 21, Spring Boot, PostgreSQL, React, TypeScript, Docker Compose, GitHub Actions

- Built a multi-organization workflow platform with a React Flow designer, immutable template versions, approvals, conditional routing, and parallel task execution.
- Implemented backend tenant isolation and task-level authorization, with optimistic revision checks, idempotent commands, and auditable execution history.
- Containerized the frontend, backend, and database, and automated build and test checks in GitHub Actions. Verified 73 backend tests using PostgreSQL Testcontainers and a browser journey from registration to workflow completion.

Use only the bullets that match the role. The project runs locally with Compose. Describe the Azure architecture as a design if it comes up.

## Interview preparation

**What problem does FlowPilot solve?**

Teams model recurring operations as a graph instead of writing a new app for every process. The template captures assignments and routing, and the run shows what happened on an individual request.

**Why a modular monolith?**

Workflow commands, task updates, and audit events can commit together in PostgreSQL. Spring packages separate identity, organization management, definitions, execution, and reporting. Explain what traffic or ownership changes would justify splitting a module into a service.

**How do you keep tenants isolated?**

Start with the authenticated account, check active membership and permission in the requested organization, and scope the resource lookup to that organization or an authorized parent. Show how the same user can belong to two organizations while their notifications stay separate.

**How do retries interact with reassignment?**

The receipt key is scoped to organization and account. An authorized identical retry returns the saved response. A retry after reassignment rechecks the current assignee before returning a cached task response.

**What happens when two branches finish at the same time?**

An instance revision detects concurrent changes. The losing request can refresh and retry. A separate parent token waits at the join until all its child tokens arrive.

**How would you diagnose a run that fails after task completion?**

Inspect the run's pinned version, final node, failure reason, and execution timeline. Use the correlation ID if the API returned an unexpected error. Explain the difference between a recorded engine failure and a transaction rollback.

**What did your tests prove?**

Point to the PostgreSQL tests for cross-tenant records and permission changes, the engine cases for true, false, and missing transitions, and the browser journey. Describe the boundaries of each test.

**What would you do before hosting publicly?**

Implement production identity, connect an attachment scanner, and verify security boundaries against deployed infrastructure. Use the [Azure design](azure-deployment.md) if the role calls for a deployment discussion.
