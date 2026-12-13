# FlowPilot API quick reference

The following examples use the development API. Springdoc generates the full OpenAPI contract at `/v3/api-docs` on the standalone backend. Use [Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html) with the backend running on its default development port. The Docker frontend proxies `/api` and `/actuator`.

Send `Authorization: Bearer <access-token>` for authenticated requests. Send JSON unless uploading an attachment. In the table, `{org}` is an organization ID and `{base}` stands for `/api/organizations/{org}`.

| Method and route | Request | Successful response |
| --- | --- | --- |
| `POST /api/auth/register` | `email`, `password`, `fullName` | `201` with account details |
| `POST /api/auth/login` | `email`, `password` | `200` with `accessToken`, `tokenType`, `expiresIn`, `refreshToken` |
| `POST /api/auth/refresh` | `refreshToken` | `200` with a replacement token pair |
| `POST /api/auth/logout` | `refreshToken` | `204` |
| `GET /api/users/me` | None | `200` with current account profile |
| `POST /api/organizations` | `name`, `slug` | `201` with the new organization and a Location header |
| `POST {base}/workflow-templates` | `name`, optional `description` and `category` | `201` with the template and draft identifiers |
| `POST {base}/workflow-templates/{id}/validate` | None | `200` with `valid` and `issues` |
| `POST {base}/workflow-templates/{id}/publish` | None | `200` with the published version and definition |
| `POST {base}/workflow-instances` | `templateId`, optional `versionId`, optional JSON object `input` | `201` with the run and Location header |
| `GET {base}/workflow-instances/{id}` | None | `200` with run status, pinned version and active tokens |
| `GET {base}/workflow-instances/{id}/history` | Optional `page`, `size` | `200` with paginated history |
| `GET {base}/tasks/my` | Optional `page`, `size` | `200` with assigned or claimable tasks |
| `POST {base}/tasks/{id}/claim` or `/start` | None | `200` with updated task |
| `POST {base}/tasks/{id}/complete` | Optional `{"output":{}}` | `200` with completed task |
| `POST {base}/tasks/{id}/approve` or `/reject` | `comment` when required by the node | `200` with completed approval and decision |
| `POST {base}/tasks/{id}/attachments` | Multipart `file` | `204` |

Workflow commands accept an optional `Idempotency-Key`. Reuse a key only for an identical retry. A mismatched key or stale transition can produce `409`. A successful task completion returns the task, so fetch its run to confirm the next branch or terminal outcome.

API errors use HTTP status codes. Problem responses can include `title`, `status`, `detail`, `traceId` and validation `errors`. A resource outside the caller's permitted scope can return `404`. Missing membership and insufficient permissions are handled on the backend.
