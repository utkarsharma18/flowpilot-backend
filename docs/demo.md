# FlowPilot demonstration

Run the stack using the [Docker setup](../README.md#run-the-full-stack-with-docker). Open [FlowPilot](http://127.0.0.1:8081), register an account, and create an organization called **Operations Demo**. Use synthetic task details and attachments for any screenshots or recording.

## Sample workflow templates

| Sample | Graph | What to verify |
| --- | --- | --- |
| [Purchase approval](samples/purchase-approval.json) | Start → Collect receipt → Over 500? → Review purchase or Accepted. Review routes to Accepted or Declined. | Launch with `{"amount":300}`, complete the receipt task, and confirm **Completed**. Launch with `{"amount":750}`, complete the receipt task, and approve or reject with a comment. Follow the run timeline to its terminal outcome. |
| [Employee onboarding](samples/employee-onboarding.json) | Start → parallel split → Prepare equipment and Set up access → join → Onboarding ready. | Launch with empty input. Complete either task and confirm a branch is waiting at the join. Complete the other task and confirm the run finishes. |

### Create the samples in the designer

1. In **Organizations → Operations Demo → Workflows**, create a template using the sample name. Open it and add each node listed in the sample.
2. Set task assignees and approval approvers to your account. The sample JSON uses `$OWNER_ID` as an assignment placeholder. For a two-person demo, assign **Collect receipt** to an active worker or team and keep **Review purchase** with the owner.
3. In the purchase workflow, configure **Over 500?** with field `input.amount`, operator `GREATER_THAN`, and numeric value `500`. Require a decision comment for **Review purchase**. Set **Declined** to the `REJECTED` end outcome. In onboarding, set the split's matching join to **Both tasks ready**.
4. Use **Add transition** to connect the nodes, selecting the sample's edge outcomes where present. Save the layout, click **Validate draft**, and choose **Publish draft → Confirm publish**. The JSON files describe the graph for reconstruction or API setup. In the API, create the nodes first, then replace the sample edge keys `source` and `target` with returned UUIDs as `sourceNodeId` and `targetNodeId`. Use the [API reference](api.md) for route conventions.

## Two-minute recording script

| Time | Show | Explain |
| --- | --- | --- |
| 0:00–0:20 | **Workflows → Purchase approval → Version history → View snapshot** | A published snapshot freezes the graph. Each run records the version it started with. |
| 0:20–0:45 | **Workflow runs → Launch workflow** with `{"amount":750}`, then **My tasks → Collect receipt → Complete task** | The task output and run input travel through the workflow. A numeric amount over 500 routes to approval. |
| 0:45–1:15 | **My tasks → Review purchase**. Enter `Receipt checked and approved` and click **Approve**. | The server enforces task ownership and stores the decision comment. |
| 1:15–1:40 | Reopen the run and scroll to **Execution timeline**. | The run shows its pinned version, final status, and the sequence of workflow events. |
| 1:40–2:00 | Open an onboarding run with one branch waiting at the join. | The final step waits for both tasks. The second completion releases the join. |

## Screenshots

**Published purchase workflow**

![Version 1 purchase approval graph with conditional routing and approval outcomes](images/purchase-designer.png)

**Approval task**

![Review purchase task with a decision comment field and approve and reject actions](images/purchase-approval.png)

**Execution timeline**

![Completed purchase request with its pinned version and execution history](images/purchase-timeline.png)

**Parallel onboarding**

![Employee onboarding run with one branch active while the other waits at the join](images/onboarding-join.png)
