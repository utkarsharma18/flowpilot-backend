import { useState } from 'react'
import { Button, Notice, Panel } from '../../components/ui'
import { field, Pager, Result } from './ManagementUi'
import { useOrganization } from './OrganizationPages'
import { orgPath, useOrgAction, useOrgData } from './model'
import type { Member, MemberStatus, Page } from './model'

const statusActions: Record<MemberStatus, MemberStatus[]> = {
  INVITED: ['ACTIVE', 'REMOVED'], ACTIVE: ['SUSPENDED', 'REMOVED'],
  SUSPENDED: ['ACTIVE', 'REMOVED'], REMOVED: [],
}
const labels: Record<MemberStatus, string> = { INVITED: 'Invite', ACTIVE: 'Activate', SUSPENDED: 'Suspend', REMOVED: 'Remove' }

export function Members() {
  const org = useOrganization()
  return org.permissions.includes('membership:manage')
    ? <MemberDirectory key={org.id} id={org.id} canAssign={org.permissions.includes('role:assign')} />
    : <Notice tone="error">You do not have permission to manage members.</Notice>
}

function MemberDirectory({ id, canAssign }: { id: string; canAssign: boolean }) {
  const [page, setPage] = useState(0)
  const list = useOrgData<Page<Member>>(id, `/members?page=${page}`)
  const invite = useOrgAction(id)
  return <div className="form-stack">
    <Panel className="form-panel">
      <h2>Invite a member</h2>
      <form className="inline-form" onSubmit={event => {
        event.preventDefault()
        const form = event.currentTarget
        invite.mutate({ path: `${orgPath(id)}/members`, method: 'POST', json: { email: field(form, 'email') } },
          { onSuccess: () => { form.reset(); setPage(0) } })
      }}>
        <label>Member email<input name="email" type="email" maxLength={320} required /></label>
        <Button className="primary" type="submit" disabled={invite.isPending}>Invite member</Button>
      </form>
      <Result error={invite.error} />
    </Panel>
    <Panel className="form-panel">
      <h2>Members</h2>
      <Result pending={list.isPending} error={list.error}>
        {list.data?.items.length === 0 && <p>No members on this page.</p>}
        <ul className="directory">{list.data?.items.map(member =>
          <MemberRow key={member.id} id={id} member={member} canAssign={canAssign} />)}</ul>
        <Pager data={list.data} onPage={setPage} />
      </Result>
    </Panel>
  </div>
}

function MemberRow({ id, member, canAssign }: { id: string; member: Member; canAssign: boolean }) {
  const [roles, setRoles] = useState(false)
  const update = useOrgAction(id)
  const suffix = `/members/${member.id}` as const
  return <li className="directory-row">
    <div className="directory-heading">
      <div><strong>{member.fullName}</strong><small>{member.email}</small></div>
      <span className="status-label">{member.creator ? 'Owner' : member.status.toLowerCase()}</span>
    </div>
    <div className="actions">
      {!member.creator && statusActions[member.status].map(status => (
        <Button key={status} disabled={update.isPending} onClick={() => {
          if (status === 'REMOVED' && !window.confirm(`Remove ${member.fullName} from this organization?`)) return
          update.mutate({ path: orgPath(id) + suffix as `/${string}`, method: 'PATCH', json: { status } })
        }}>{labels[status]}</Button>
      ))}
      {canAssign && !member.creator && member.status === 'ACTIVE' &&
        <Button aria-expanded={roles} onClick={() => setRoles(value => !value)}>{roles ? 'Hide roles' : 'Manage roles'}</Button>}
    </div>
    <Result error={update.error} />
    {roles && canAssign && member.status === 'ACTIVE' && <Roles id={id} path={suffix} />}
  </li>
}

function Roles({ id, path }: { id: string; path: string }) {
  const roles = useOrgData<string[]>(id, path + '/roles')
  const update = useOrgAction(id)
  return <div className="role-controls">
    <Result pending={roles.isPending} error={roles.error}>
      {roles.data && ['ADMIN', 'MEMBER'].map(role => {
        const assigned = roles.data.includes(role)
        return <label key={role}><input type="checkbox" checked={assigned} disabled={update.isPending} onChange={() =>
          update.mutate({ path: `${orgPath(id)}${path}/roles/${role}`, method: assigned ? 'DELETE' : 'PUT' })
        } /> {role === 'ADMIN' ? 'Admin' : 'Member'}</label>
      })}
    </Result>
    <Result error={update.error} />
  </div>
}

