import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Button, Notice, Panel } from '../../components/ui'
import { signedRequest } from '../auth/session'
import { field, Pager, Result } from './ManagementUi'
import { useOrganization } from './OrganizationPages'
import { orgPath, useOrgAction, useOrgData } from './model'
import type { Member, Page, Team, TeamMember } from './model'

export function Teams() {
  const org = useOrganization()
  return org.permissions.includes('team:read')
    ? <TeamDirectory key={org.id} id={org.id} canManage={org.permissions.includes('team:manage')} />
    : <Notice tone="error">You do not have permission to view teams.</Notice>
}

function TeamDirectory({ id, canManage }: { id: string; canManage: boolean }) {
  const [page, setPage] = useState(0)
  const list = useOrgData<Page<Team>>(id, `/teams?page=${page}`)
  return <div className="form-stack">
    {canManage && <Panel className="form-panel"><h2>Create team</h2>
      <TeamForm id={id} onSaved={() => setPage(0)} />
    </Panel>}
    <Panel className="form-panel">
      <h2>Teams</h2>
      <Result pending={list.isPending} error={list.error}>
        {list.data?.items.length === 0 && <p>No teams on this page.</p>}
        <ul className="directory">{list.data?.items.map(team =>
          <TeamRow key={team.id} id={id} team={team} canManage={canManage} />)}</ul>
        <Pager data={list.data} onPage={setPage} />
      </Result>
    </Panel>
  </div>
}

function TeamForm({ id, team, onSaved }: { id: string; team?: Team; onSaved: () => void }) {
  const save = useOrgAction(id)
  return <form className="form-stack" onSubmit={event => {
    event.preventDefault()
    const form = event.currentTarget
    save.mutate({ path: `${orgPath(id)}/teams${team ? '/' + team.id : ''}`,
      method: team ? 'PATCH' : 'POST', json: { name: field(form, 'name'), description: field(form, 'description') },
    }, { onSuccess: () => { if (!team) form.reset(); onSaved() } })
  }}>
    <label>Team name<input name="name" defaultValue={team?.name} maxLength={120} required /></label>
    <label>Description<textarea name="description" defaultValue={team?.description ?? ''} maxLength={2000} rows={2} /></label>
    <Result error={save.error} />
    <Button className="primary" type="submit" disabled={save.isPending}>{team ? 'Save team' : 'Create team'}</Button>
  </form>
}

function TeamRow({ id, team, canManage }: { id: string; team: Team; canManage: boolean }) {
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState(false)
  return <li className="directory-row">
    <div className="directory-heading"><div><strong>{team.name}</strong><small>{team.description}</small></div>
      <div className="actions">
        <Button aria-expanded={open} onClick={() => setOpen(value => !value)}>{open ? 'Hide team members' : 'View team members'}</Button>
        {canManage && <Button aria-expanded={editing} onClick={() => setEditing(value => !value)}>{editing ? 'Cancel edit' : 'Edit team'}</Button>}
      </div>
    </div>
    {editing && canManage && <TeamForm id={id} team={team} onSaved={() => setEditing(false)} />}
    {open && <TeamMembership id={id} teamId={team.id} canManage={canManage} />}
  </li>
}

function TeamMembership({ id, teamId, canManage }: { id: string; teamId: string; canManage: boolean }) {
  const [page, setPage] = useState(0)
  const path = `/teams/${teamId}/members` as const
  const members = useOrgData<Page<TeamMember>>(id, `${path}?page=${page}`)
  const change = useOrgAction(id)
  return <div className="team-members">
    {canManage && <AddTeamMember id={id} path={path} />}
    <Result pending={members.isPending} error={members.error}>
      {members.data?.items.length === 0 && <p>No active team members on this page.</p>}
      <ul className="directory">{members.data?.items.map(member => <li className="directory-heading" key={member.userId}>
        <span>{member.fullName}</span>
        {canManage && <Button disabled={change.isPending} onClick={() => {
          if (window.confirm(`Remove ${member.fullName} from this team?`)) {
            change.mutate({ path: `${orgPath(id)}${path}/${member.userId}`, method: 'DELETE' })
          }
        }}>Remove from team</Button>}
      </li>)}</ul>
      <Pager data={members.data} onPage={setPage} />
    </Result>
    <Result error={change.error} />
  </div>
}

function AddTeamMember({ id, path }: { id: string; path: string }) {
  const [page, setPage] = useState(0)
  const change = useOrgAction(id)
  const candidates = useQuery({
    queryKey: ['organization', id, 'team-candidates', path, page],
    queryFn: async ({ signal }) => {
      const eligible = await signedRequest<Page<Member>>(`${orgPath(id)}/members?page=${page}&size=50`, { signal })
      return { ...eligible, items: eligible.items.filter(member => member.status === 'ACTIVE') }
    },
  })
  return <Result pending={candidates.isPending} error={candidates.error}>
    {candidates.data && <>
      <form className="inline-form" onSubmit={event => {
        event.preventDefault()
        const form = event.currentTarget
        change.mutate({ path: `${orgPath(id)}${path}`, method: 'POST', json: { userId: field(form, 'member') } },
          { onSuccess: () => form.reset() })
      }}>
        <label>Active organization member<select name="member" defaultValue="" required>
          <option value="">Select a member</option>
          {candidates.data.items.map(member => <option key={member.userId} value={member.userId}>{member.fullName} ({member.email})</option>)}
        </select></label>
        <Button type="submit" disabled={change.isPending || candidates.data.items.length === 0}>Add to team</Button>
      </form>
      <Pager data={candidates.data} onPage={setPage} />
      <Result error={change.error} />
    </>}
  </Result>
}

