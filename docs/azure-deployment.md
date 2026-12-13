# FlowPilot Azure deployment design

The first hosted environment is a portfolio demo with synthetic data. Estimate costs for the chosen subscription and region before creating resources. CI builds and tests each image from its own repository. The registry and deployment jobs can be configured after the Azure account and application identity are agreed.

## Request path

```mermaid
flowchart LR
    Browser -->|HTTPS| Frontend["Container Apps frontend<br/>public ingress"]
    Frontend -->|Same-origin API proxy| Backend["Container Apps backend<br/>internal ingress"]
    Backend -->|Private network and verified TLS| Postgres["Azure Database for PostgreSQL<br/>Flexible Server"]
    Backend -.->|Managed identity| KeyVault["Azure Key Vault"]
    Registry["Azure Container Registry"] -.-> Frontend
    Registry -.-> Backend
    Frontend -.-> Monitor["Azure Monitor and Log Analytics"]
    Backend -.-> Monitor
```

- Use one VNet-integrated Container Apps environment. Give the frontend external HTTPS ingress and the backend internal ingress only. Keep browser requests same-origin. Configure the frontend image for the backend app address and Azure DNS because its current Nginx configuration uses Docker Compose service discovery.
- Put PostgreSQL Flexible Server on private networking with DNS resolution from the application environment. Use PostgreSQL 18 if available in the chosen region, matching the current Compose stack and CI database. Confirm server version availability before provisioning. Use a dedicated application database and role. Set JDBC to verify the database certificate and hostname.
- Publish image builds to Azure Container Registry with immutable commit tags and deploy by digest. Use GitHub Actions workload identity federation for release jobs and managed identities for image pulls and Key Vault access. Keep the database password and any application signing secret out of image layers and repository settings.
- Configure HTTP startup and readiness probes on the backend health endpoint, plus a frontend health probe and an external check through the frontend proxy. Keep liveness independent of database outages so a PostgreSQL incident does not cause restart loops. Alert on failed deployments, repeated readiness failures, elevated API errors, and database resource pressure. Set log retention and budget alerts for the demo.

## Production authentication prerequisite

The current Spring `prod` security profile denies the authenticated application routes. Registration, login, refresh, and bearer validation are wired to the `dev` profile. A hosted release needs a production identity decision and corresponding backend and frontend implementation before exposing the app over public ingress.

A production identity rollout should preserve the existing account-to-organization membership mapping. Confirm how portfolio visitors will sign in and whether registration is invite-only. Verify login, logout, role enforcement, and tenant isolation with distinct accounts before publishing the public URL.

## Deployment and verification order

1. Confirm the Azure subscription, target region, spending limit, and identity approach.
2. Create the resource group, network, registry, Key Vault, logging workspace, and private database.
3. Configure federated release identity and runtime managed identities. Publish the image digests produced by CI.
4. Roll out the backend with production authentication, secrets, database TLS, and readiness probes. Confirm migrations are applied and preserve the schema when replacing revisions.
5. Roll out the frontend with the internal backend address and HTTPS ingress. Confirm the same-origin API path works and direct public backend or database access is unavailable.
6. Run the browser workflow journey with synthetic accounts. Confirm request IDs and health signals in monitoring. Record the deployed image digests and check revision rollback before sharing the demo.

## References

- [Container Apps ingress](https://learn.microsoft.com/en-us/azure/container-apps/ingress-overview)
- [Communication between container apps](https://learn.microsoft.com/en-gb/azure/container-apps/connect-apps)
- [Azure Container Apps architecture guidance](https://learn.microsoft.com/en-us/azure/well-architected/service-guides/azure-container-apps)
