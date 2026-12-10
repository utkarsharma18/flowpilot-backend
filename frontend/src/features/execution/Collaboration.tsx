import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Button, Panel } from '../../components/ui'
import { signedRequest } from '../auth/session'
import { field, Pager, Result } from '../organizations/ManagementUi'
import { orgPath, useOrgData } from '../organizations/model'
import type { Member, Page, Team } from '../organizations/model'
import { allPages } from '../workflows/model'
import { label, time } from './model'
import type { Task } from './model'

type Comment = { id: number; authorId: string; body: string; createdAt: string }
type Attachment = { id: string; filename: string; sizeBytes: number; createdAt: string }
type Assignment = { id: number; kind: string; userId: string | null; teamId: string | null; createdAt: string
  actorId: string | null; previousUserId: string | null; previousTeamId: string | null }
type Tab = 'comments' | 'attachments' | 'assignment-history'

export function Collaboration({ org, task, path, canManage }: {
  org: string; task: Task; path: string; canManage: boolean
}) {
  const [tab, setTab] = useState<Tab>('comments')
  const [page, setPage] = useState(0)
  const open = task.status === 'ASSIGNED' || task.status === 'IN_PROGRESS'
  return <Panel className="form-panel">
    <h2>Task collaboration</h2>
    <div className="actions sla-filters" aria-label="Collaboration sections">
      {([['comments', 'Comments'], ['attachments', 'Attachments'], ['assignment-history', 'Assignment history']] as const)
        .map(([key, name]) => <Button key={key} className={tab === key ? 'primary' : ''} aria-pressed={tab === key}
          onClick={() => { setTab(key); setPage(0) }}>{name}</Button>)}
    </div>
    {tab === 'comments' && <Comments org={org} path={path} page={page} onPage={setPage} />}
    {tab === 'attachments' && <Attachments org={org} path={path} page={page} onPage={setPage} />}
    {tab === 'assignment-history' && <>
      {canManage && open && <Reassign org={org} path={path} />}
      <History org={org} path={path} page={page} onPage={setPage} />
    </>}
  </Panel>
}

type Paged = { org: string; path: string; page: number; onPage: (page: number) => void }

function Comments({ org, path, page, onPage }: Paged) {
  const client = useQueryClient()
  const query = useOrgData<Page<Comment>>(org, `${path}/comments?page=${page}`, 15000)
  const add = useMutation({
    mutationFn: (body: string) => signedRequest<void>(`${orgPath(org)}${path}/comments`, { method: 'POST', json: { body } }),
    onSuccess: () => client.invalidateQueries({ queryKey: ['organization', org] }),
  })
  return <div className="form-stack">
    <form className="form-stack" onSubmit={event => {
      event.preventDefault()
      const form = event.currentTarget
      const body = field(form, 'comment')
      if (body) add.mutate(body, { onSuccess: () => { form.reset(); onPage(0) } })
    }}>
      <label>Comment<textarea name="comment" rows={3} maxLength={4000} required /></label>
      <Button className="primary" type="submit" disabled={add.isPending}>Post comment</Button>
      <Result error={add.error} />
    </form>
    <Result pending={query.isPending} error={query.error}>
      {query.data?.items.length === 0 && <p>No comments on this page.</p>}
      <ul className="directory">{query.data?.items.map(item => <li className="directory-row" key={item.id}>
        <small>{time(item.createdAt)} · {item.authorId}</small><p className="task-instructions">{item.body}</p>
      </li>)}</ul>
      <Pager data={query.data} onPage={onPage} />
    </Result>
  </div>
}

function Attachments({ org, path, page, onPage }: Paged) {
  const client = useQueryClient()
  const query = useOrgData<Page<Attachment>>(org, `${path}/attachments?page=${page}`)
  const upload = useMutation({
    mutationFn: (form: FormData) => signedRequest<void>(`${orgPath(org)}${path}/attachments`, { method: 'POST', form }),
    onSuccess: () => client.invalidateQueries({ queryKey: ['organization', org] }),
  })
  const download = useMutation({
    mutationFn: async (file: Attachment) => {
      const blob = await signedRequest<Blob>(`${orgPath(org)}${path}/attachments/${file.id}`, { download: true })
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = file.filename
      link.click()
      window.setTimeout(() => URL.revokeObjectURL(url), 30000)
    },
  })
  return <div className="form-stack">
    <form className="form-stack" onSubmit={event => {
      event.preventDefault()
      const form = event.currentTarget
      upload.mutate(new FormData(form), { onSuccess: () => { form.reset(); onPage(0) } })
    }}>
      <label>Attach a file<input name="file" type="file" accept=".pdf,.png,.jpeg,.jpg,.txt" required /></label>
      <small>PDF, PNG, JPEG or UTF-8 text, up to 5 MiB.</small>
      <Button className="primary" type="submit" disabled={upload.isPending}>Upload file</Button>
      <Result error={upload.error} />
    </form>
    <Result error={download.error} />
    <Result pending={query.isPending} error={query.error}>
      {query.data?.items.length === 0 && <p>No attachments on this page.</p>}
      <ul className="directory">{query.data?.items.map(item => <li className="directory-row" key={item.id}>
        <div className="directory-heading">
          <div><strong>{item.filename}</strong><small>{item.sizeBytes.toLocaleString()} bytes</small></div>
          <Button disabled={download.isPending} onClick={() => download.mutate(item)}>Download</Button>
        </div>
      </li>)}</ul>
      <Pager data={query.data} onPage={onPage} />
    </Result>
  </div>
}

function Reassign({ org, path }: { org: string; path: string }) {
  const [kind, setKind] = useState('user')
  const client = useQueryClient()
  const targets = useQuery({
    queryKey: ['organization', org, 'reassignment-options', kind],
    queryFn: async ({ signal }) => kind === 'team'
      ? (await allPages<Team>(`${orgPath(org)}/teams`, signal)).map(team => ({ id: team.id, name: team.name }))
      : (await allPages<Member>(`${orgPath(org)}/members`, signal)).filter(member => member.status === 'ACTIVE')
        .map(member => ({ id: member.userId, name: member.fullName })),
  })
  const action = useMutation({
    mutationFn: (id: string) => signedRequest<Task>(`${orgPath(org)}${path}/assignment`, {
      method: 'PUT', json: kind === 'team' ? { teamId: id } : { userId: id },
    }),
    onSuccess: () => client.invalidateQueries({ queryKey: ['organization', org] }),
  })
  return <form className="form-stack task-action" onSubmit={event => {
    event.preventDefault()
    const id = field(event.currentTarget, 'target')
    if (id) action.mutate(id)
  }}>
    <label>Assignment type<select value={kind} onChange={event => setKind(event.target.value)}>
      <option value="user">User</option><option value="team">Team</option>
    </select></label>
    <label>New assignee<select name="target" key={kind} defaultValue="" required disabled={targets.isPending}>
      <option value="">Select an assignee</option>
      {targets.data?.map(target => <option key={target.id} value={target.id}>{target.name}</option>)}
    </select></label>
    <Result error={targets.error ?? action.error} />
    <Button className="primary" type="submit" disabled={action.isPending || !targets.data?.length}>Reassign task</Button>
  </form>
}

function History({ org, path, page, onPage }: Paged) {
  const query = useOrgData<Page<Assignment>>(org, `${path}/assignment-history?page=${page}`, 15000)
  return <Result pending={query.isPending} error={query.error}>
    {query.data?.items.length === 0 && <p>No assignment changes recorded.</p>}
    <ul className="directory">{query.data?.items.map(item => <li className="directory-row" key={item.id}>
      <strong>{item.kind === 'BASELINE' ? 'Assignment at migration' : label(item.kind)}</strong>
      {(item.previousUserId || item.previousTeamId) && <small>Previous · {item.previousUserId ?? item.previousTeamId}</small>}
      <small>{item.userId ? 'User' : 'Team'} · {item.userId ?? item.teamId}</small>
      <small>{time(item.createdAt)}{item.actorId && ` · Changed by ${item.actorId}`}</small>
    </li>)}</ul>
    <Pager data={query.data} onPage={onPage} />
  </Result>
}

