import { useState } from 'react'
import { Link } from 'react-router'
import { Button, Notice, Panel } from '../../components/ui'
import { field, Pager, Result } from '../organizations/ManagementUi'
import { useOrganization } from '../organizations/OrganizationPages'
import { useOrgData } from '../organizations/model'
import type { Page } from '../organizations/model'
import { label, runtimeUrl, time } from './model'
import type { Template } from '../workflows/model'

type RunMetrics = { completed: number; rejected: number; running: number; failed: number; cancelled: number
  averageCompletionSeconds: number | null; successRate: number | null; rejectionRate: number | null }
type TaskMetrics = { completed: number; averageCompletionSeconds: number | null; completedWithDeadline: number
  completedOnTime: number; openWithDeadline: number; overdue: number; slaCompliance: number | null; overdueRate: number | null }
type Overview = { runs: RunMetrics; tasks: TaskMetrics }
type Bottleneck = { nodeId: string; name: string; versionId: string; sampleCount: number
  averageSeconds: number; late: number; withDeadline: number }
type Workload = { assigneeId: string; kind: string; name: string; openTasks: number; overdue: number; averageAgeSeconds: number }
type Sample = { instanceId: string; taskId: string; completedAt: string; seconds: number }
type AuditEvent = { source: string; id: number; actorName: string; eventType: string; resourceType: string
  resourceId: string; instanceId: string | null; occurredAt: string }
const percent = (value: number | null) => value === null ? '—' : new Intl.NumberFormat(undefined, {
  style: 'percent', maximumFractionDigits: 1,
}).format(value)
const duration = (seconds: number | null) => {
  if (seconds === null) return '—'
  if (seconds < 60) return `${Math.round(seconds)} s`
  if (seconds < 3600) return `${(seconds / 60).toFixed(1)} min`
  return `${(seconds / 3600).toFixed(1)} h`
}

function dateBounds(form: HTMLFormElement) {
  const from = field(form, 'from')
  const to = field(form, 'to')
  const params = new URLSearchParams()
  if (from) params.set('from', new Date(from + 'T00:00:00').toISOString())
  if (to) {
    const end = new Date(to + 'T00:00:00')
    end.setDate(end.getDate() + 1)
    params.set('to', end.toISOString())
  }
  return params
}

function RangeFields() {
  return <><label>From date<input name="from" type="date" /></label>
    <label>Through date<input name="to" type="date" /></label></>
}

export function ReportsPage({ audit = false }: { audit?: boolean }) {
  const org = useOrganization()
  if (!org.permissions.includes('workflow:manage')) {
    return <Notice tone="error">You do not have permission to view these reports.</Notice>
  }
  return audit ? <Audit key={org.id} org={org.id} /> : <Analytics key={org.id} org={org.id} />
}

function Analytics({ org }: { org: string }) {
  const [filters, setFilters] = useState(() => new URLSearchParams())
  const [templatePage, setTemplatePage] = useState(0)
  const [template, setTemplate] = useState<Template>()
  const templates = useOrgData<Page<Template>>(org, `/workflow-templates?page=${templatePage}`)
  const [workloadPage, setWorkloadPage] = useState(0)
  const [selected, setSelected] = useState<Bottleneck>()
  const summary = useOrgData<Overview>(org, `/analytics/overview?${filters}`)
  const bottlenecks = useOrgData<Bottleneck[]>(org, `/analytics/bottlenecks?${filters}`)
  const workload = useOrgData<Page<Workload>>(org, `/analytics/assignees?${filters}&page=${workloadPage}`)
  return <div className="form-stack">
    <Panel className="form-panel">
      <h2>Analytics</h2>
      <form className="inline-form" onSubmit={event => {
        event.preventDefault()
        const next = dateBounds(event.currentTarget)
        const templateId = field(event.currentTarget, 'template')
        if (templateId) next.set('templateId', templateId)
        setSelected(undefined)
        setWorkloadPage(0)
        setFilters(next)
      }}>
        <RangeFields />
        <label>Workflow<select name="template" value={template?.id ?? ''} onChange={event => {
          setTemplate(templates.data?.items.find(item => item.id === event.target.value)
            ?? (event.target.value === template?.id ? template : undefined))
        }}>
          <option value="">All workflows</option>
          {template && !templates.data?.items.some(item => item.id === template.id) &&
            <option value={template.id}>{template.name}</option>}
          {templates.data?.items.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
        </select></label>
        <Button className="primary" type="submit">Apply filters</Button>
      </form>
      <Result error={templates.error} />
      <Pager data={templates.data} onPage={setTemplatePage} />
      <small>Default range is the last 30 days. Runs are grouped by start date and tasks by creation date.</small>
    </Panel>
    <Result pending={summary.isPending} error={summary.error}>
      {summary.data && <Metrics data={summary.data} />}
    </Result>
    <Panel className="form-panel">
      <h2>Bottlenecks by average task duration</h2>
      <Result pending={bottlenecks.isPending} error={bottlenecks.error}>
        {bottlenecks.data?.length === 0 && <p>No steps have at least three completed tasks in this range.</p>}
        <ul className="directory">{bottlenecks.data?.map(step => <li key={step.nodeId} className="directory-row">
          <div className="directory-heading">
            <div><strong>{step.name}</strong><small>{step.sampleCount} completed · {step.late}/{step.withDeadline} late with a deadline</small></div>
            <Button aria-pressed={selected?.nodeId === step.nodeId}
              onClick={() => setSelected(selected?.nodeId === step.nodeId ? undefined : step)}>Inspect {step.name}</Button>
          </div>
          <Bar value={step.averageSeconds} max={bottlenecks.data![0].averageSeconds} text={duration(step.averageSeconds)} />
          {selected?.nodeId === step.nodeId && <Samples key={step.nodeId} org={org} step={step} filters={filters} />}
        </li>)}</ul>
      </Result>
    </Panel>
    <Panel className="form-panel">
      <h2>Open workload</h2>
      <Result pending={workload.isPending} error={workload.error}>
        {workload.data?.items.length === 0 && <p>No open assignments in this range.</p>}
        <ul className="directory">{workload.data?.items.map(item => <li className="directory-row" key={item.kind + item.assigneeId}>
          <div><strong>{item.name}</strong><small className="report-detail">
            {label(item.kind)} · {item.overdue} overdue · {duration(item.averageAgeSeconds)} average age
          </small></div>
          <Bar value={item.openTasks} max={workload.data!.items[0].openTasks} text={`${item.openTasks} open`} />
        </li>)}</ul>
        <Pager data={workload.data} onPage={setWorkloadPage} />
      </Result>
    </Panel>
  </div>
}

function Metrics({ data }: { data: Overview }) {
  const { runs, tasks } = data
  const finished = runs.completed + runs.rejected + runs.failed + runs.cancelled
  const metrics = [
    ['Average workflow completion', duration(runs.averageCompletionSeconds), `${runs.completed} completed runs`],
    ['Average task completion', duration(tasks.averageCompletionSeconds), `${tasks.completed} completed tasks`],
    ['Workflow success', percent(runs.successRate), `${runs.completed} of ${finished} finished runs`],
    ['Workflow rejection', percent(runs.rejectionRate), `${runs.rejected} of ${finished} finished runs`],
    ['SLA compliance', percent(tasks.slaCompliance), `${tasks.completedOnTime} of ${tasks.completedWithDeadline} completed with a deadline`],
    ['Open overdue rate', percent(tasks.overdueRate), `${tasks.overdue} of ${tasks.openWithDeadline} open with a deadline`],
  ]
  return <section className="report-metrics" aria-label="Key metrics">{metrics.map(([name, value, note]) =>
    <Panel className="form-panel" key={name}><h3>{name}</h3><strong>{value}</strong><small>{note}</small></Panel>)}</section>
}

function Bar({ value, max, text }: { value: number; max: number; text: string }) {
  return <div className="report-bar"><span aria-hidden="true"><span style={{ width: `${max ? value / max * 100 : 0}%` }} /></span><strong>{text}</strong></div>
}

function Samples({ org, step, filters }: { org: string; step: Bottleneck; filters: URLSearchParams }) {
  const [page, setPage] = useState(0)
  const samples = useOrgData<Page<Sample>>(org, `/analytics/bottlenecks/${step.nodeId}/tasks?${filters}&page=${page}`)
  return <Result pending={samples.isPending} error={samples.error}>
    <ul className="directory">{samples.data?.items.map(item => <li key={item.taskId} className="directory-heading">
      <Link className="text-link" to={runtimeUrl(org, `runs/${item.instanceId}`)}>Run {item.instanceId.slice(0, 8)}</Link>
      <small>{duration(item.seconds)} · {time(item.completedAt)}</small>
    </li>)}</ul>
    <Pager data={samples.data} onPage={setPage} />
  </Result>
}

function Audit({ org }: { org: string }) {
  const [page, setPage] = useState(0)
  const [filters, setFilters] = useState(() => new URLSearchParams())
  const events = useOrgData<Page<AuditEvent>>(org, `/audit?${filters}&page=${page}`)
  return <Panel className="form-panel">
    <h2>Audit history</h2>
    <form className="inline-form" onSubmit={event => {
      event.preventDefault()
      const form = event.currentTarget
      const values = dateBounds(form)
      for (const name of ['search', 'actorId', 'resourceId']) {
        const value = field(form, name)
        if (value) values.set(name, value)
      }
      setPage(0)
      setFilters(values)
    }}>
      <label>Search events<input name="search" maxLength={100} placeholder="Event, actor name or resource type" /></label>
      <label>Actor UUID<input name="actorId" /></label>
      <label>Resource UUID<input name="resourceId" /></label>
      <RangeFields />
      <Button className="primary" type="submit">Search audit history</Button>
    </form>
    <Result pending={events.isPending} error={events.error}>
      {events.data?.items.length === 0 && <p>No audit events in this view.</p>}
      <ul className="directory">{events.data?.items.map(event => <li key={event.source + event.id} className="directory-row">
        <div className="directory-heading"><strong>{label(event.eventType)}</strong>
          <small>{event.actorName} · {time(event.occurredAt)}</small></div>
        <small className="report-detail">{label(event.resourceType)} · {event.resourceId}</small>
        {event.instanceId && <Link className="text-link" to={runtimeUrl(org, `runs/${event.instanceId}`)}>View run</Link>}
      </li>)}</ul>
      <Pager data={events.data} onPage={setPage} />
    </Result>
  </Panel>
}

