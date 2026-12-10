import { Activity, ArrowRight, Play } from 'lucide-react'
import { useState } from 'react'
import { Link, Outlet, useNavigate, useParams } from 'react-router'
import { Button, Notice, PageHeading, Panel } from '../../components/ui'
import { useSession } from '../auth/session'
import { field, Pager, Result } from '../organizations/ManagementUi'
import { useOrganization } from '../organizations/OrganizationPages'
import { useOrgData, useOrganizations } from '../organizations/model'
import type { Page } from '../organizations/model'
import { jsonObject, label, runtimeUrl, time, useCommand } from './model'
import type { Event, Instance, LaunchOption } from './model'

type RunDefinition = { nodes: { id: string; name: string }[] }
export function RuntimeOrganizations({ section }: { section: 'runs' | 'tasks' }) {
  const orgs = useOrganizations()
  const available = orgs.data?.filter(org => org.permissions.includes('workflow:run'))
  return <>
    <PageHeading title={section === 'runs' ? 'Workflow runs' : 'My tasks'} description="Choose an organization." />
    <Result pending={orgs.isPending} error={orgs.error}>
      {available?.length === 0 && <Notice>No active organizations with workflow access.</Notice>}
      <div className="modules">{available?.map(org => <Link key={org.id} className="panel module-link" to={runtimeUrl(org.id, section)}>
        <span className="tile-icon blue"><Activity size={19} /></span>
        <span><strong>{org.name}</strong><small>{org.slug}</small></span><ArrowRight size={17} />
      </Link>)}</div>
    </Result>
  </>
}

export function RuntimeAccess() {
  const org = useOrganization()
  return org.permissions.includes('workflow:run')
    ? <Outlet context={org} /> : <Notice tone="error">You do not have workflow execution access.</Notice>
}

export function RunsPage() {
  const { id } = useOrganization()
  return <Runs key={id} org={id} />
}

function Runs({ org }: { org: string }) {
  const [page, setPage] = useState(0)
  const runs = useOrgData<Page<Instance>>(org, `/workflow-instances?page=${page}`, 15000)
  return <div className="overview">
    <Panel className="form-panel">
      <div className="directory-heading"><h2>Workflow runs</h2><Button onClick={() => void runs.refetch()}>Refresh</Button></div>
      <Result pending={runs.isPending} error={runs.error}>
        {runs.data?.items.length === 0 && <p>No workflow runs yet.</p>}
        <ul className="directory">{runs.data?.items.map(run => <li className="directory-row" key={run.id}>
          <div className="directory-heading">
            <div><Link className="text-link" to={run.id}>{run.templateName ?? 'Workflow run'}</Link>
              <small>Version {run.versionNumber} · {time(run.startedAt)}</small></div>
            <span className="status-label">{label(run.status)}</span>
          </div>
        </li>)}</ul>
        <Pager data={runs.data} onPage={setPage} />
      </Result>
    </Panel>
    <Launch org={org} />
  </div>
}

function Launch({ org }: { org: string }) {
  const options = useOrgData<LaunchOption[]>(org, '/workflow-launch-options')
  const command = useCommand<Instance>(org)
  const navigate = useNavigate()
  const [error, setError] = useState('')
  return <Panel className="form-panel">
    <h2>Launch workflow</h2>
    <Result pending={options.isPending} error={options.error}>
      {options.data?.length === 0 ? <p>No published templates are available.</p> : <form className="form-stack" onSubmit={event => {
        event.preventDefault()
        setError('')
        const selected = options.data?.find(option => option.versionId === field(event.currentTarget, 'version'))
        if (!selected || command.isPending) return
        try {
          const input = jsonObject(field(event.currentTarget, 'input'))
          command.mutate({ path: '/workflow-instances', json: {
            templateId: selected.templateId, versionId: selected.versionId, input,
          } }, { onSuccess: run => { void navigate(runtimeUrl(org, `runs/${run.id}`)) } })
        } catch { setError('Workflow input must be a valid JSON object.') }
      }}>
        <label>Published version<select name="version" defaultValue="" required>
          <option value="">Choose a workflow</option>
          {options.data?.map(option => <option key={option.versionId} value={option.versionId}>
            {option.name} · Version {option.versionNumber}
          </option>)}
        </select></label>
        <label>Workflow input (JSON)<textarea name="input" rows={4} placeholder="{}" /></label>
        {error && <Notice tone="error">{error}</Notice>}
        <Result error={command.error} />
        <Button type="submit" className="primary" disabled={command.isPending}><Play size={14} />Launch workflow</Button>
      </form>}
    </Result>
  </Panel>
}

export function RunPage() {
  const org = useOrganization()
  const { runId = '' } = useParams()
  return <RunDetail key={org.id + runId} org={org.id} id={runId} manage={org.permissions.includes('workflow:manage')} />
}

function RunDetail({ org, id, manage }: { org: string; id: string; manage: boolean }) {
  const path = `/workflow-instances/${encodeURIComponent(id)}`
  const query = useOrgData<Instance>(org, path, 15000)
  const session = useSession()
  const cancel = useCommand<Instance>(org)
  const run = query.data
  return <div className="form-stack">
    <Link className="text-link" to={runtimeUrl(org, 'runs')}>All workflow runs</Link>
    <Result pending={query.isPending} error={query.error}>
      {run && <>
        <Panel className="form-panel">
          <div className="directory-heading"><h2>{run.templateName ?? 'Workflow run'}</h2><span className="status-label">{label(run.status)}</span></div>
          <dl className="details">
            <dt>Run ID</dt><dd>{run.id}</dd><dt>Pinned version</dt><dd>{run.versionNumber}</dd>
            <dt>Started</dt><dd>{time(run.startedAt)}</dd>
            {run.finishedAt && <><dt>Finished</dt><dd>{time(run.finishedAt)}</dd></>}
          </dl>
          {run.failureReason && <Notice tone="error">{run.failureReason}</Notice>}
          <div className="actions">
            <Button onClick={() => void query.refetch()}>Refresh run</Button>
            {run.status === 'RUNNING' && (manage || (session.status === 'signed-in' && run.startedBy === session.profile.id)) &&
              <Button disabled={cancel.isPending} onClick={() => {
                if (window.confirm('Cancel this run and close its open tasks?')) cancel.mutate({ path: path + '/cancel' })
              }}>Cancel run</Button>}
          </div>
          <Result error={cancel.error} />
        </Panel>
        <Progress org={org} path={path} run={run} />
        <Timeline org={org} path={path} />
      </>}
    </Result>
  </div>
}

function Progress({ org, path, run }: { org: string; path: string; run: Instance }) {
  const definition = useOrgData<RunDefinition>(org, path + '/definition')
  const names = new Map(definition.data?.nodes.map(node => [node.id, node.name]))
  return <Panel className="form-panel">
    <h2>Execution progress</h2>
    {run.activeTokens.length ? <ul className="run-progress" aria-label="Active branches">
      {run.activeTokens.map(token => <li key={token.tokenId}><span aria-hidden="true" className="progress-dot" />
        <div><strong>{names.get(token.nodeId) ?? token.nodeKey}</strong>
          <small>{token.waitingAtJoin ? 'Waiting for other branches' : 'Active'}</small></div>
      </li>)}
    </ul> : <p>{run.currentNodeId && `Last position: ${names.get(run.currentNodeId) ?? run.currentNodeKey ?? 'Unknown'}. `}
      {run.status === 'RUNNING' ? 'No active branches are available.' : `Run ${label(run.status).toLowerCase()}.`}</p>}
  </Panel>
}

function Timeline({ org, path }: { org: string; path: string }) {
  const [page, setPage] = useState(0)
  const history = useOrgData<Page<Event>>(org, `${path}/history?page=${page}`, 15000)
  const definition = useOrgData<RunDefinition>(org, path + '/definition')
  const names = new Map(definition.data?.nodes.map(node => [node.id, node.name]))
  return <Panel className="form-panel">
    <div className="directory-heading"><h2>Execution timeline</h2><Button onClick={() => void history.refetch()}>Refresh timeline</Button></div>
    <Result pending={history.isPending} error={history.error}>
      {history.data?.items.length === 0 && <p>No events recorded on this page.</p>}
      <ol className="execution-timeline">{history.data?.items.map(event => <li key={event.id}>
        <strong>{label(event.eventType)}{event.nodeId && names.has(event.nodeId) && ` · ${names.get(event.nodeId)}`}</strong>
        <small><time dateTime={event.occurredAt}>{time(event.occurredAt)}</time> · Actor {event.actorId}</small>
        {event.taskId && <Link className="text-link" to={runtimeUrl(org, `tasks/${event.taskId}`)}>Open task</Link>}
      </li>)}</ol>
      <Pager data={history.data} onPage={setPage} />
    </Result>
  </Panel>
}

