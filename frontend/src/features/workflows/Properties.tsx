import { useId, useState } from 'react'
import type { FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Button, Notice } from '../../components/ui'
import { field } from '../organizations/ManagementUi'
import { useOrganization } from '../organizations/OrganizationPages'
import { orgPath } from '../organizations/model'
import type { Member, Team } from '../organizations/model'
import { allPages, nodeLabels } from './model'
import type { Config, Transition, WorkflowNode } from './model'

const operators = ['EQUALS', 'NOT_EQUALS', 'GREATER_THAN', 'GREATER_THAN_OR_EQUAL', 'LESS_THAN',
  'LESS_THAN_OR_EQUAL', 'CONTAINS', 'IN', 'IS_EMPTY', 'IS_NOT_EMPTY']
const blankComparison = (op: string) => op === 'IS_EMPTY' || op === 'IS_NOT_EMPTY'
const uuidPattern = '[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}'

function jsonObject(text: string, label: string): Config | undefined {
  if (!text) return
  try {
    const value: unknown = JSON.parse(text)
    if (value !== null && typeof value === 'object' && !Array.isArray(value)) return value as Config
  } catch { /* Use the field-specific error below. */ }
  throw new Error(label + ' must be a JSON object.')
}

function scalar(value: unknown) {
  return value === null || ['string', 'number', 'boolean'].includes(typeof value)
}

function comparison(raw: string, operator: string) {
  let value: unknown
  try { value = JSON.parse(raw) } catch { throw new Error('Enter a valid JSON comparison value. Wrap strings in quotes.') }
  const valid = operator === 'IN' ? Array.isArray(value) && value.length > 0 && value.every(scalar)
    : operator === 'CONTAINS' ? typeof value === 'string'
    : operator === 'EQUALS' || operator === 'NOT_EQUALS' ? scalar(value)
    : typeof value === 'number' && Number.isFinite(value)
  if (!valid) throw new Error('The comparison value has the wrong type for this operator.')
  return value
}

function AssignmentFields({ label, assignment }: { label: string; assignment?: { type?: string; id?: string } }) {
  const org = useOrganization()
  const [kind, setKind] = useState(assignment?.type ?? 'USER')
  const [id, setId] = useState(assignment?.id ?? '')
  const optionsId = useId()
  const allowed = org.permissions.includes(kind === 'TEAM' ? 'team:read' : 'membership:manage')
  const options = useQuery({
    queryKey: ['organization', org.id, 'workflow-assignment', kind],
    enabled: allowed,
    queryFn: async ({ signal }) => kind === 'TEAM'
      ? (await allPages<Team>(`${orgPath(org.id)}/teams`, signal)).map(team => ({ value: team.id, name: team.name }))
      : (await allPages<Member>(`${orgPath(org.id)}/members`, signal))
        .filter(member => member.status === 'ACTIVE').map(member => ({ value: member.userId, name: member.fullName })),
  })
  return <>
    <label>Assignment type<select name="assignmentType" value={kind} onChange={event => {
      setKind(event.target.value)
      setId('')
    }}>
      <option value="USER">User</option><option value="TEAM">Team</option>
    </select></label>
    {options.data && options.data.length > 0 && <label>Choose {kind === 'TEAM' ? 'a team' : 'a user'}
      <select value={options.data.some(option => option.value === id) ? id : ''}
        onChange={event => setId(event.target.value)}>
        <option value="">Select an assignment</option>
        {options.data.map(option => <option key={option.value} value={option.value}>{option.name}</option>)}
      </select>
    </label>}
    <label>{label}<input name="assignmentId" value={id} onChange={event => setId(event.target.value)}
      pattern={uuidPattern} placeholder="User or team UUID" aria-describedby={options.isError ? optionsId : undefined} /></label>
    {options.isError && <small id={optionsId}>Could not load assignments. You can enter a UUID directly.</small>}
  </>
}

export function NodeProperties({ node, nodes, pending, onSave, onDelete, connected }: {
  node: WorkflowNode; nodes: WorkflowNode[]; pending: boolean; connected: boolean
  onSave: (name: string, config: Config) => Promise<boolean>; onDelete: () => void
}) {
  const [error, setError] = useState('')
  const config = node.config
  const escalation = config.escalation as { role: string; afterOverdueHours: number } | undefined
  const type = node.nodeType
  const assignmentField = type === 'APPROVAL' ? 'approver' : 'assignee'
  const assignment = config[assignmentField] as { type?: string; id?: string } | undefined
  const [operator, setOperator] = useState(String(config.operator ?? 'EQUALS'))
  const joins = nodes.filter(candidate => candidate.nodeType === 'PARALLEL_JOIN')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    setError('')
    try {
      const name = field(form, 'displayName')
      if (!name) throw new Error('Enter a node name.')
      const next: Config = {}
      if (type === 'TASK' || type === 'APPROVAL') {
        const id = field(form, 'assignmentId')
        if (id) next[assignmentField] = { type: field(form, 'assignmentType'), id }
        const instructions = field(form, 'instructions')
        if (instructions) next.instructions = instructions
        const hours = field(form, 'hours')
        if (hours) next.dueInHours = Number(hours)
        const reminder = field(form, 'reminder')
        const role = field(form, 'escalationRole')
        if ((reminder || role) && !hours) throw new Error('Set a due date before adding a reminder or escalation.')
        if (reminder && Number(reminder) > Number(hours)) throw new Error('The reminder lead time must fit within the deadline.')
        if (reminder) next.reminderBeforeHours = Number(reminder)
        if (role) next.escalation = { role, afterOverdueHours: Number(field(form, 'escalationDelay')) }
        if (type === 'TASK') {
          const schema = jsonObject(field(form, 'schema'), 'Form schema')
          if (schema) next.formSchema = schema
        } else next.requireComment = new FormData(form).has('requireComment')
      }
      if (type === 'START') {
        const schema = jsonObject(field(form, 'schema'), 'Input schema')
        if (schema) next.inputSchema = schema
      }
      if (type === 'END') {
        const outcome = field(form, 'endOutcome')
        if (outcome) next.outcome = outcome
      }
      if (type === 'PARALLEL_SPLIT') {
        const join = field(form, 'joinNodeKey')
        if (join) next.joinNodeKey = join
      }
      if (type === 'DECISION') {
        const path = field(form, 'field')
        if (path) {
          next.field = path
          next.operator = operator
          if (!blankComparison(operator)) next.value = comparison(field(form, 'value'), operator)
        }
      }
      await onSave(name, next)
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Unable to save node properties.')
    }
  }

  return <form className="form-stack" onSubmit={event => void submit(event)}>
    <div><h3>{nodeLabels[type]} properties</h3><code>{node.nodeKey}</code></div>
    <label>Node name<input name="displayName" defaultValue={node.name} required maxLength={180} /></label>
    {(type === 'TASK' || type === 'APPROVAL') && <>
      <AssignmentFields label={type === 'APPROVAL' ? 'Approver ID' : 'Assignee ID'} assignment={assignment} />
      <label>Instructions<textarea name="instructions" rows={3} maxLength={2000} defaultValue={String(config.instructions ?? '')} /></label>
      <label>Due in hours<input name="hours" type="number" min={1} max={8760} step={1} defaultValue={String(config.dueInHours ?? '')} /></label>
      <label>Reminder hours before due<input name="reminder" type="number" min={1} max={8760} step={1}
        defaultValue={String(config.reminderBeforeHours ?? '')} /></label>
      <label>Escalate to<select name="escalationRole" defaultValue={escalation?.role ?? ''}>
        <option value="">No escalation</option><option value="OWNER">Owner</option><option value="ADMIN">Admin</option>
      </select></label>
      <label>Escalation delay (hours overdue)<input name="escalationDelay" type="number" min={0} max={8760} step={1}
        defaultValue={escalation?.afterOverdueHours ?? 0} /></label>
      {type === 'APPROVAL' && <label className="check-line"><input name="requireComment" type="checkbox"
        defaultChecked={config.requireComment === true} /> Require a decision comment</label>}
    </>}
    {(type === 'START' || type === 'TASK') && <label>{type === 'START' ? 'Input schema (JSON)' : 'Form schema (JSON)'}
      <textarea name="schema" rows={3} defaultValue={JSON.stringify(type === 'START' ? config.inputSchema : config.formSchema, null, 2)} />
    </label>}
    {type === 'END' && <label>End outcome<select name="endOutcome" defaultValue={String(config.outcome ?? '')}>
      <option value="">Completed (default)</option><option>COMPLETED</option><option>REJECTED</option><option>CANCELLED</option>
    </select></label>}
    {type === 'PARALLEL_SPLIT' && <label>Matching join<select name="joinNodeKey" defaultValue={String(config.joinNodeKey ?? '')}>
      <option value="">Select a join</option>
      {joins.map(join => <option key={join.id} value={join.nodeKey}>{join.name} ({join.nodeKey})</option>)}
    </select></label>}
    {type === 'DECISION' && <>
      <label>Field path<input name="field" maxLength={200} defaultValue={String(config.field ?? '')} placeholder="input.amount" /></label>
      <label>Operator<select value={operator} onChange={event => setOperator(event.target.value)}>
        {operators.map(op => <option key={op} value={op}>{op.replaceAll('_', ' ').toLowerCase()}</option>)}
      </select></label>
      {!blankComparison(operator) && <label>Comparison value (JSON)
        <input name="value" defaultValue={JSON.stringify(config.value)} placeholder='500 or "urgent"' />
      </label>}
    </>}
    {error && <Notice tone="error">{error}</Notice>}
    <div className="actions">
      <Button type="submit" className="primary" disabled={pending}>Save node</Button>
      <Button disabled={pending || connected} onClick={onDelete}>Delete node</Button>
    </div>
    {connected && <small>Remove connected transitions before deleting this node.</small>}
  </form>
}

export type EdgeFields = Omit<Transition, 'id' | 'edgeKey'>
type Endpoints = Pick<Transition, 'sourceNodeId' | 'targetNodeId'>

export function TransitionProperties({ nodes, endpoints, existing, pending, onSave, onDelete, onCancel }: {
  nodes: WorkflowNode[]; endpoints?: Endpoints; existing?: Transition; pending: boolean
  onSave: (fields: EdgeFields) => void; onDelete?: () => void; onCancel: () => void
}) {
  const [source, setSource] = useState(existing?.sourceNodeId ?? endpoints?.sourceNodeId ?? '')
  const [target, setTarget] = useState(existing?.targetNodeId ?? endpoints?.targetNodeId ?? '')
  const [error, setError] = useState('')
  const kind = nodes.find(node => node.id === source)?.nodeType
  const outcomes = kind === 'DECISION' ? ['TRUE', 'FALSE'] : kind === 'APPROVAL' ? ['APPROVED', 'REJECTED'] : []
  return <form className="form-stack" onSubmit={event => {
    event.preventDefault()
    if (source === target) { setError('Choose different source and target nodes.'); return }
    const form = event.currentTarget
    const outcome = outcomes.length ? field(form, 'outcome') : ''
    setError('')
    onSave({ sourceNodeId: source, targetNodeId: target, label: field(form, 'label') || null,
      condition: outcome ? { outcome } : null })
  }}>
    <h3>{existing ? 'Transition properties' : 'New transition'}</h3>
    <label>From<select value={source} onChange={e => setSource(e.target.value)} required>
      <option value="">Select source</option>
      {nodes.filter(node => node.nodeType !== 'END').map(node =>
        <option key={node.id} value={node.id}>{node.name} ({node.nodeKey})</option>)}
    </select></label>
    <label>To<select value={target} onChange={e => setTarget(e.target.value)} required>
      <option value="">Select target</option>
      {nodes.filter(node => node.nodeType !== 'START').map(node =>
        <option key={node.id} value={node.id}>{node.name} ({node.nodeKey})</option>)}
    </select></label>
    <label>Label<input name="label" maxLength={120} defaultValue={existing?.label ?? ''} /></label>
    {outcomes.length > 0 && <label>Outcome<select key={kind} name="outcome" required
      defaultValue={existing?.condition?.outcome ?? ''}><option value="">Select outcome</option>
      {outcomes.map(outcome => <option key={outcome}>{outcome}</option>)}
    </select></label>}
    {error && <Notice tone="error">{error}</Notice>}
    <div className="actions">
      <Button type="submit" className="primary" disabled={pending}>Save transition</Button>
      {onDelete && <Button disabled={pending} onClick={onDelete}>Delete transition</Button>}
      <Button disabled={pending} onClick={onCancel}>Close</Button>
    </div>
  </form>
}

