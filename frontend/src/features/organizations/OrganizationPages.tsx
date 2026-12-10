import { ArrowRight, Building2 } from 'lucide-react'
import { Link, NavLink, Outlet, useNavigate, useOutletContext, useParams } from 'react-router'
import { Button, PageHeading, Panel } from '../../components/ui'
import { field, Result } from './ManagementUi'
import { useOrganizations, useOrgAction } from './model'
import type { Organization } from './model'

export function Organizations() {
  const list = useOrganizations()
  const create = useOrgAction()
  const navigate = useNavigate()
  return <>
    <PageHeading title="Organizations" description="Open an organization you belong to or create a new workspace." />
    <div className="overview management-grid">
      <section className="modules" aria-label="Your organizations">
        <h2>Your organizations</h2>
        <Result pending={list.isPending} error={list.error}>
          {list.data?.length === 0 && <p>You have no active organizations yet.</p>}
          {list.data?.map(org => (
            <Link className="panel module-link" key={org.id} to={org.id}>
              <span className="tile-icon blue"><Building2 size={20} /></span>
              <span><strong>{org.name}</strong><small>{org.slug}</small></span>
              <ArrowRight size={17} aria-hidden="true" />
            </Link>
          ))}
        </Result>
      </section>
      <Panel className="form-panel">
        <h2>Create organization</h2>
        <form className="form-stack" onSubmit={event => {
          event.preventDefault()
          const form = event.currentTarget
          create.mutate({ path: '/api/organizations', method: 'POST', json: {
            name: field(form, 'name'), slug: field(form, 'slug'),
          } }, { onSuccess: data => { if (data) void navigate(data.id) } })
        }}>
          <label>Name<input name="name" maxLength={160} required /></label>
          <label>Slug<input name="slug" pattern="[a-z0-9]+(?:-[a-z0-9]+)*" maxLength={100}
            aria-describedby="slug-hint" required /></label>
          <small id="slug-hint">Use lowercase letters, digits, and hyphens between words.</small>
          <Result error={create.error} />
          <Button type="submit" className="primary" disabled={create.isPending}>Create organization</Button>
        </form>
      </Panel>
    </div>
  </>
}

export function OrganizationLayout() {
  const { orgId } = useParams()
  const list = useOrganizations()
  const org = list.data?.find(item => item.id === orgId)
  return <Result pending={list.isPending} error={list.error}>
    {org ? <>
      <Link className="text-link back-link" to="/organizations">All organizations</Link>
      <PageHeading title={org.name} description={org.slug} />
      <nav className="tabs" aria-label="Organization navigation">
        <NavLink to="." end>Overview</NavLink>
        {org.permissions.includes('membership:manage') && <NavLink to="members">Members</NavLink>}
        {org.permissions.includes('team:read') && <NavLink to="teams">Teams</NavLink>}
        <NavLink to="notifications">Notifications</NavLink>
        {org.permissions.includes('workflow:manage') && <><NavLink to="workflows">Workflows</NavLink><NavLink to="sla">SLA monitoring</NavLink>
          <NavLink to="analytics">Analytics</NavLink><NavLink to="audit">Audit history</NavLink></>}
        {org.permissions.includes('workflow:run') && <><NavLink to="runs">Workflow runs</NavLink>
          <NavLink to="tasks">My tasks</NavLink></>}
      </nav>
      <Outlet context={org} />
    </> : <><PageHeading title="Organization unavailable" description="This organization is missing or you do not have active access." />
      <Link className="text-link" to="/organizations">All organizations</Link></>}
  </Result>
}

export const useOrganization = () => useOutletContext<Organization>()

export function OrganizationOverview() {
  const org = useOrganization()
  return <Panel className="form-panel">
    <h2>Organization details</h2>
    <dl className="details"><dt>Organization ID</dt><dd>{org.id}</dd><dt>Slug</dt><dd>{org.slug}</dd></dl>
  </Panel>
}

