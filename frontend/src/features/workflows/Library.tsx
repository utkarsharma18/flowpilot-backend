import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, Outlet, useNavigate } from 'react-router'
import { ArrowRight, GitFork } from 'lucide-react'
import { Button, Notice, PageHeading, Panel } from '../../components/ui'
import { Pager, Result, field } from '../organizations/ManagementUi'
import { useOrganization } from '../organizations/OrganizationPages'
import { useOrgAction, useOrgData, useOrganizations } from '../organizations/model'
import type { Page } from '../organizations/model'
import { pathsFor, workflowsPath } from './model'
import type { Template } from './model'

export function WorkflowOrganizations() {
  const organizations = useOrganizations()
  const available = organizations.data?.filter(org => org.permissions.includes('workflow:manage'))
  return <>
    <PageHeading title="Workflows" description="Choose an organization to open its workflow library." />
    <Result pending={organizations.isPending} error={organizations.error}>
      <div className="modules">
        {available?.map(org => <Link className="panel module-link" key={org.id} to={pathsFor(org.id)}>
          <span className="tile-icon purple"><GitFork size={20} /></span>
          <span><strong>{org.name}</strong><small>{org.slug}</small></span><ArrowRight size={17} />
        </Link>)}
        {available?.length === 0 && <Notice>You do not have workflow management access in any active organization.</Notice>}
      </div>
    </Result>
  </>
}

export function WorkflowAccess() {
  const org = useOrganization()
  return org.permissions.includes('workflow:manage')
    ? <Outlet context={org} />
    : <Notice tone="error">You do not have permission to manage workflows in this organization.</Notice>
}

export type Metadata = { name: string; description: string; category: string }

export function MetadataForm({ template, pending, onSave }: {
  template?: Template; pending: boolean; onSave: (value: Metadata) => void
}) {
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const name = field(form, 'name')
    if (name) onSave({ name, description: field(form, 'description'), category: field(form, 'category') })
  }
  return <form className="form-stack" onSubmit={submit}>
    <label>Template name<input name="name" required maxLength={180} defaultValue={template?.name} /></label>
    <label>Category<input name="category" maxLength={80} defaultValue={template?.category ?? ''} /></label>
    <label>Description<textarea name="description" maxLength={2000} rows={3} defaultValue={template?.description ?? ''} /></label>
    <Button className="primary" type="submit" disabled={pending}>{template ? 'Save details' : 'Create template'}</Button>
  </form>
}

export function WorkflowLibrary() {
  const org = useOrganization()
  return <Library key={org.id} id={org.id} />
}

function Library({ id }: { id: string }) {
  const [page, setPage] = useState(0)
  const list = useOrgData<Page<Template>>(id, `/workflow-templates?page=${page}`)
  const create = useOrgAction(id)
  const navigate = useNavigate()
  return <div className="overview management-grid">
    <section className="modules" aria-label="Workflow templates">
      <h2>Workflow templates</h2>
      <Result pending={list.isPending} error={list.error}>
        {list.data?.items.length === 0 && <p>No workflow templates on this page.</p>}
        {list.data?.items.map(template => <Link key={template.id} to={template.id} className="panel module-link">
          <span className="tile-icon purple"><GitFork size={20} /></span>
          <span><strong>{template.name}</strong><small>{template.category || template.status.toLowerCase()}</small></span>
          <ArrowRight size={17} />
        </Link>)}
        <Pager data={list.data} onPage={setPage} />
      </Result>
    </section>
    <Panel className="form-panel">
      <h2>New template</h2>
      <MetadataForm pending={create.isPending} onSave={json => create.mutate(
        { path: workflowsPath(id), method: 'POST', json },
        { onSuccess: saved => { if (saved) void navigate(`${pathsFor(id)}/${saved.id}`) } },
      )} />
      <Result error={create.error} />
    </Panel>
  </div>
}

