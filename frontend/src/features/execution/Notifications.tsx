import { useState } from 'react'
import { Link } from 'react-router'
import { Button, Panel } from '../../components/ui'
import { Pager, Result } from '../organizations/ManagementUi'
import { useOrganization } from '../organizations/OrganizationPages'
import { orgPath, useOrgAction, useOrgData } from '../organizations/model'
import type { Page } from '../organizations/model'
import { label, runtimeUrl, time } from './model'

type Notification = {
  id: number
  kind: string
  createdAt: string
  readAt: string | null
  instanceId: string
  taskId: string | null
  taskName: string | null
}
type Inbox = Page<Notification> & { unreadCount: number }

export function NotificationsPage() {
  const { id } = useOrganization()
  return <Notifications key={id} org={id} />
}

function Notifications({ org }: { org: string }) {
  const [page, setPage] = useState(0)
  const [unread, setUnread] = useState(false)
  const inbox = useOrgData<Inbox>(org, `/notifications?unread=${unread}&page=${page}`, 15000)
  const action = useOrgAction(org)
  return <Panel className="form-panel">
    <div className="directory-heading">
      <h2>Notifications{inbox.data ? ` (${inbox.data.unreadCount} unread)` : ''}</h2>
      <Button onClick={() => void inbox.refetch()}>Refresh</Button>
    </div>
    <div className="actions sla-filters" aria-label="Notification filters">
      <Button aria-pressed={!unread} className={!unread ? 'primary' : ''} onClick={() => { setUnread(false); setPage(0) }}>All</Button>
      <Button aria-pressed={unread} className={unread ? 'primary' : ''} onClick={() => { setUnread(true); setPage(0) }}>Unread</Button>
    </div>
    <Result error={action.error} />
    <Result pending={inbox.isPending} error={inbox.error}>
      {inbox.data?.items.length === 0 && <p>No notifications on this page.</p>}
      <ul className="directory">{inbox.data?.items.map(item => <li className="directory-row" key={item.id}>
        <div className="directory-heading">
          <div><strong>{label(item.kind)}{item.taskName && ` · ${item.taskName}`}</strong>
            <small><time dateTime={item.createdAt}>{time(item.createdAt)}</time></small></div>
          {!item.readAt && <span className="status-label">Unread</span>}
        </div>
        <div className="actions">
          <Link className="text-link" to={runtimeUrl(org, item.taskId && item.kind !== 'TASK_ESCALATED'
            ? `tasks/${item.taskId}` : `runs/${item.instanceId}`)}>
            {item.taskId && item.kind !== 'TASK_ESCALATED' ? 'View task' : 'View run'}
          </Link>
          <Button disabled={action.isPending} onClick={() => action.mutate({
            path: `${orgPath(org)}/notifications/${item.id}/read`,
            method: 'PUT', json: { read: !item.readAt },
          })}>{item.readAt ? 'Mark unread' : 'Mark read'}</Button>
        </div>
      </li>)}</ul>
      <Pager data={inbox.data} onPage={setPage} />
    </Result>
  </Panel>
}

