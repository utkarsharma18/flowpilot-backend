import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { Button, Notice, Panel } from '../../components/ui'
import { useSession } from '../auth/session'
import { field, Pager, Result } from '../organizations/ManagementUi'
import { useOrganization } from '../organizations/OrganizationPages'
import { useOrgData } from '../organizations/model'
import type { Page } from '../organizations/model'
import { jsonObject, label, runtimeUrl, time, useCommand } from './model'
import { Collaboration } from './Collaboration'
import type { Task } from './model'

export function TasksPage() {
  const { id } = useOrganization()
  return <TaskList key={id} org={id} />
}

function TaskList({ org }: { org: string }) {
  const [page, setPage] = useState(0)
  const tasks = useOrgData<Page<Task>>(org, `/tasks/my?page=${page}`, 15000)
  return <Panel className="form-panel">
    <div className="directory-heading"><h2>My tasks</h2><Button onClick={() => void tasks.refetch()}>Refresh</Button></div>
    <Result pending={tasks.isPending} error={tasks.error}>
      {tasks.data?.items.length === 0 && <p>No assigned or claimable tasks on this page.</p>}
      <ul className="directory">{tasks.data?.items.map(task => <li key={task.id} className="directory-row">
        <div className="directory-heading">
          <div><Link className="text-link" to={task.id}>{task.name}</Link>
            <small>{label(task.nodeType)}{task.dueAt && ` Â· Due ${time(task.dueAt)}`}</small></div>
          <span className="status-label">{task.overdue ? 'Overdue' : task.status === 'ASSIGNED' && !task.assigneeUserId ? 'Unclaimed' : label(task.status)}</span>
        </div>
      </li>)}</ul>
      <Pager data={tasks.data} onPage={setPage} />
    </Result>
  </Panel>
}

export function TaskPage() {
  const { id, permissions } = useOrganization()
  const { taskId = '' } = useParams()
  const path = `/tasks/${encodeURIComponent(taskId)}`
  const query = useOrgData<Task>(id, path, 15000)
  return <div className="form-stack">
    <Link className="text-link" to={runtimeUrl(id, 'tasks')}>Back to My tasks</Link>
    <Result pending={query.isPending} error={query.error}>
      {query.data && <div className="form-stack" key={id + taskId}>
        <TaskDetails org={id} path={path} task={query.data} />
        <Collaboration org={id} path={path} task={query.data} canManage={permissions.includes('workflow:manage')} />
      </div>}
    </Result>
  </div>
}

function TaskDetails({ org, path, task }: { org: string; path: string; task: Task }) {
  const command = useCommand<Task>(org)
  const session = useSession()
  const [error, setError] = useState('')
  const open = task.status === 'ASSIGNED' || task.status === 'IN_PROGRESS'
  const assigned = session.status === 'signed-in' && task.assigneeUserId === session.profile.id
  function submit(action: string, json?: unknown) {
    if (command.isPending) return
    setError('')
    command.mutate({ path: path + '/' + action, json })
  }

  return <Panel className="form-panel">
    <div className="directory-heading"><h2>{task.name}</h2><span className="status-label">{label(task.status)}</span></div>
    <dl className="details">
      <dt>Type</dt><dd>{label(task.nodeType)}</dd>
      <dt>Workflow</dt><dd><Link className="text-link" to={runtimeUrl(org, `runs/${task.instanceId}`)}>View run</Link></dd>
      {task.dueAt && <><dt>Due</dt><dd>{time(task.dueAt)}{task.overdue && " · Overdue"}</dd></>}
      {task.completedAt && <><dt>Completed</dt><dd>{time(task.completedAt)}</dd></>}
      {task.approvalOutcome && <><dt>Decision</dt><dd>{label(task.approvalOutcome)}</dd></>}
    </dl>
    {task.instructions && <p className="task-instructions">{task.instructions}</p>}
    {task.decisionComment && <p className="task-instructions">{task.decisionComment}</p>}
    {open && !task.assigneeUserId && task.assigneeTeamId &&
      <Button className="primary" disabled={command.isPending} onClick={() => submit('claim')}>Claim task</Button>}
    {open && assigned && <>
      {task.status === 'ASSIGNED' && <Button disabled={command.isPending} onClick={() => submit('start')}>Start task</Button>}
      {task.nodeType === 'APPROVAL' ? <form className="form-stack task-action" onSubmit={event => {
        event.preventDefault()
        const button = (event.nativeEvent as SubmitEvent).submitter
        const action = button?.getAttribute('value')
        if (action !== 'approve' && action !== 'reject') return
        const comment = field(event.currentTarget, 'comment')
        if (task.requiresComment && !comment) { setError('Enter a decision comment.'); return }
        submit(action, comment ? { comment } : {})
      }}>
        <label>Decision comment<textarea name="comment" required={task.requiresComment} maxLength={2000} rows={3} /></label>
        <div className="actions">
          <Button value="approve" type="submit" className="primary" disabled={command.isPending}>Approve</Button>
          <Button value="reject" type="submit" disabled={command.isPending}>Reject</Button>
        </div>
      </form> : <form className="form-stack task-action" onSubmit={event => {
        event.preventDefault()
        try { submit('complete', { output: jsonObject(field(event.currentTarget, 'output')) }) }
        catch { setError('Task output must be a valid JSON object.') }
      }}>
        <label>Task output (JSON)<textarea name="output" rows={4} placeholder="{}" /></label>
        <Button type="submit" className="primary" disabled={command.isPending}>Complete task</Button>
      </form>}
    </>}
    {error && <Notice tone="error">{error}</Notice>}
    <Result error={command.error} />
  </Panel>
}

