import { useState } from 'react'
import { Link } from 'react-router'
import { Button, Notice, Panel } from '../../components/ui'
import { useOrganization } from '../organizations/OrganizationPages'
import { Pager, Result } from '../organizations/ManagementUi'
import { useOrgData } from '../organizations/model'
import type { Page } from '../organizations/model'
import { label, runtimeUrl, time } from './model'

type Filter = 'OPEN' | 'OVERDUE' | 'ESCALATED'
type Deadline = {
  taskId: string; instanceId: string; taskName: string; workflowName: string | null; status: string
  dueAt: string; overdue: boolean; remindedAt: string | null; escalationAt: string | null
  escalatedAt: string | null; escalationRole: string | null
}

export function SlaPage() {
  const org = useOrganization()
  return org.permissions.includes('workflow:manage')
    ? <Monitor key={org.id} org={org.id} />
    : <Notice tone="error">You do not have permission to monitor deadlines.</Notice>
}

function Monitor({ org }: { org: string }) {
  const [filter, setFilter] = useState<Filter>('OPEN')
  const [page, setPage] = useState(0)
  const query = useOrgData<Page<Deadline>>(org, `/sla/tasks?filter=${filter}&page=${page}`, 15000)
  return <Panel className="form-panel">
    <div className="directory-heading"><h2>SLA monitoring</h2><Button onClick={() => void query.refetch()}>Refresh</Button></div>
    <div className="actions sla-filters" aria-label="Deadline filters">
      {([['OPEN', 'Open deadlines'], ['OVERDUE', 'Overdue'], ['ESCALATED', 'Escalated to my roles']] as const).map(([id, name]) =>
        <Button key={id} className={filter === id ? 'primary' : ''} aria-pressed={filter === id}
          onClick={() => { setFilter(id); setPage(0) }}>{name}</Button>)}
    </div>
    <Result pending={query.isPending} error={query.error}>
      {query.data?.items.length === 0 && <p>No tasks match this view.</p>}
      <ul className="directory">{query.data?.items.map(task => <li key={task.taskId} className="directory-row">
        <div className="directory-heading">
          <div><strong>{task.taskName}</strong>
            <small><Link className="text-link" to={runtimeUrl(org, `runs/${task.instanceId}`)}>{task.workflowName ?? 'View run'}</Link></small>
          </div>
          <span className="status-label">{task.escalatedAt ? 'Escalated' : task.overdue ? 'Overdue' : label(task.status)}</span>
        </div>
        <dl className="details">
          <dt>Due</dt><dd>{time(task.dueAt)}</dd>
          {task.remindedAt && <><dt>Reminder recorded</dt><dd>{time(task.remindedAt)}</dd></>}
          {task.escalationAt && <><dt>{task.escalatedAt ? 'Escalated' : 'Escalation due'}</dt>
            <dd>{time(task.escalatedAt ?? task.escalationAt)} · {label(task.escalationRole ?? '')}</dd></>}
        </dl>
      </li>)}</ul>
      <Pager data={query.data} onPage={setPage} />
    </Result>
  </Panel>
}

