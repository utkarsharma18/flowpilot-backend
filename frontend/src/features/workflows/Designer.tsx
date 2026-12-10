import { ReactFlowProvider } from '@xyflow/react'
import type { XYPosition } from '@xyflow/react'
import { useQueryClient } from '@tanstack/react-query'
import { useCallback, useRef, useState } from 'react'
import { Link, useBeforeUnload, useBlocker, useParams } from 'react-router'
import { Button, Notice, Panel } from '../../components/ui'
import { ApiError } from '../../lib/api'
import { signedRequest } from '../auth/session'
import { Pager, Result } from '../organizations/ManagementUi'
import { useOrganization } from '../organizations/OrganizationPages'
import { useOrgData } from '../organizations/model'
import type { Page } from '../organizations/model'
import { FlowCanvas } from './FlowCanvas'
import { MetadataForm } from './Library'
import { nodeLabels, nodeTypes, pathsFor, useDraftGraph, workflowKey, workflowPath } from './model'
import type { Graph, Issue, NodeType, Template, Validation, Version, VersionDetail, WorkflowNode, Transition } from './model'
import { NodeProperties, TransitionProperties } from './Properties'

type ConnectionDraft = { sourceNodeId: string; targetNodeId: string }
type Selection = { kind: 'item'; id: string } | { kind: 'connection'; endpoints?: ConnectionDraft }
const date = (value: string | null) => value ? new Date(value).toLocaleString() : ''

export function WorkflowDesigner() {
  const { id } = useOrganization()
  const { templateId = '' } = useParams()
  const template = useOrgData<Template>(id, `/workflow-templates/${encodeURIComponent(templateId)}`)
  if (!template.data) return <Result pending={template.isPending} error={template.error} />
  return <>
    <Result error={template.error} />
    <TemplateWorkspace key={template.data.id} org={id} template={template.data} />
  </>
}

function TemplateWorkspace({ org, template }: { org: string; template: Template }) {
  const [view, setView] = useState<string | null>(null)
  const [page, setPage] = useState(0)
  const [creating, setCreating] = useState(false)
  const [error, setError] = useState<Error | null>(null)
  const client = useQueryClient()
  const history = useOrgData<Page<Version>>(org, `/workflow-templates/${template.id}/versions?page=${page}`)
  const draft = template.status === 'ARCHIVED' ? null : template.draftVersionId
  async function startDraft() {
    setCreating(true)
    setError(null)
    try {
      await signedRequest(`${workflowPath(org, template.id)}/versions/draft`, { method: 'POST' })
      await client.invalidateQueries({ queryKey: ['organization', org] })
      setView(null)
    } catch (failure) {
      setError(failure instanceof Error ? failure : new Error('Unable to create draft.'))
    } finally { setCreating(false) }
  }
  return <div className="form-stack">
    <Link className="text-link" to={pathsFor(org)}>Workflow library</Link>
    <header className="designer-heading">
      <div><h2>{template.name}</h2>{template.description && <p>{template.description}</p>}</div>
      <span className="status-label">{template.status.toLowerCase()}</span>
    </header>
    {draft && <DraftGraph key={draft} org={org} template={template} draft={draft} />}
    {!draft && template.status === 'PUBLISHED' && <Panel className="form-panel">
      <h2>Published workflow</h2>
      <p>Start a new draft from the latest published version to make changes.</p>
      <Button className="primary" disabled={creating} onClick={() => void startDraft()}>Create new draft</Button>
      <Result error={error} />
    </Panel>}
    {!draft && template.status === 'ARCHIVED' && <Notice>This template is archived.</Notice>}
    <Panel className="form-panel">
      <h2>Version history</h2>
      <Result pending={history.isPending} error={history.error}>
        <ul className="directory">{history.data?.items.map(version => <li key={version.id} className="directory-row">
          <div className="directory-heading">
            <div><strong>Version {version.versionNumber}</strong>
              <small>{version.status === 'DRAFT' ? 'Draft' : `Published ${date(version.publishedAt)}`}</small>
            </div>
            {version.status === 'PUBLISHED' && <Button aria-expanded={view === version.id}
              onClick={() => setView(view === version.id ? null : version.id)}>
              {view === version.id ? 'Close snapshot' : 'View snapshot'}
            </Button>}
          </div>
        </li>)}</ul>
        <Pager data={history.data} onPage={next => { setPage(next); setView(null) }} />
      </Result>
      {view && <Snapshot key={view} org={org} templateId={template.id} versionId={view} />}
    </Panel>
  </div>
}

function Snapshot({ org, templateId, versionId }: { org: string; templateId: string; versionId: string }) {
  const snapshot = useOrgData<VersionDetail>(org, `/workflow-templates/${templateId}/versions/${versionId}`)
  const [selected, setSelected] = useState<string>()
  const graph = snapshot.data?.definition
  const node = graph?.nodes.find(item => item.id === selected)
  const edge = graph?.edges.find(item => item.id === selected)
  return <Result pending={snapshot.isPending} error={snapshot.error}>
    {graph && <div className="form-stack">
      <h3>Version {snapshot.data?.version.versionNumber}: {graph.name}</h3>
      <ReactFlowProvider><FlowCanvas graph={graph} selected={selected} onSelect={setSelected}
        onClear={() => setSelected(undefined)} /></ReactFlowProvider>
      {node && <div><strong>{node.name}</strong><pre className="snapshot-config">{JSON.stringify(node.config, null, 2)}</pre></div>}
      {edge && <div><strong>{edge.label || edge.edgeKey}</strong><p>{edge.condition?.outcome ?? 'Unconditional'}</p></div>}
    </div>}
  </Result>
}

function DraftGraph({ org, template, draft }: { org: string; template: Template; draft: string }) {
  const graph = useDraftGraph(org, template.id, draft)
  if (!graph.data) return <Result pending={graph.isPending} error={graph.error} />
  return <>
    <Result error={graph.error} />
    <DraftEditor org={org} template={template} graph={graph.data} />
  </>
}

function DraftEditor({ org, template, graph }: { org: string; template: Template; graph: Graph }) {
  const client = useQueryClient()
  const path = workflowPath(org, template.id)
  const [selection, setSelection] = useState<Selection>()
  const [positions, setPositions] = useState<Record<string, XYPosition>>({})
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<Error | null>(null)
  const [feedback, setFeedback] = useState('')
  const [validation, setValidation] = useState<Validation>()
  const [confirmPublish, setConfirmPublish] = useState(false)
  const inFlight = useRef(false)
  const dirty = Object.keys(positions).length > 0
  const blocker = useBlocker(dirty)
  useBeforeUnload(useCallback(event => {
    if (!dirty) return
    event.preventDefault()
    event.returnValue = ''
  }, [dirty]))

  const selected = selection?.kind === 'item' ? selection.id : undefined
  const node = graph.nodes.find(item => item.id === selected)
  const edge = graph.edges.find(item => item.id === selected)
  const invalidate = () => client.invalidateQueries({ queryKey: ['organization', org] })

  async function run(operation: () => Promise<void>, success?: string): Promise<boolean> {
    if (inFlight.current) return false
    inFlight.current = true
    setBusy(true)
    setError(null)
    setFeedback('')
    try {
      await operation()
      if (success) setFeedback(success)
      return true
    } catch (failure) {
      setError(failure instanceof Error ? failure : new Error('The workflow update failed.'))
      if (failure instanceof ApiError && failure.status === 422 && Array.isArray(failure.problem?.issues)) {
        setValidation({ valid: false, issues: failure.problem.issues as Issue[] })
      }
      return false
    } finally {
      inFlight.current = false
      setBusy(false)
    }
  }

  function graphChange(operation: () => Promise<unknown>, success: string) {
    setValidation(undefined)
    return run(async () => { await operation(); await invalidate() }, success)
  }

  function addNode(kind: NodeType, position: XYPosition) {
    void graphChange(async () => {
      const created = await signedRequest<WorkflowNode>(`${path}/nodes`, { method: 'POST', json: {
        nodeKey: workflowKey(kind.toLowerCase()), nodeType: kind, name: nodeLabels[kind], config: {},
        positionX: Math.round(position.x), positionY: Math.round(position.y),
      } })
      setSelection({ kind: 'item', id: created.id })
    }, 'Node added.')
  }

  function savePositions() {
    void run(async () => {
      try {
        for (const [id, position] of Object.entries(positions)) {
          await signedRequest(`${path}/nodes/${id}`, { method: 'PATCH', json: { positionX: position.x, positionY: position.y } })
          setPositions(current => {
            const remaining = { ...current }
            delete remaining[id]
            return remaining
          })
        }
      } finally { await invalidate() }
    }, 'Canvas positions saved.')
  }

  return <>
    <details className="panel form-panel">
      <summary>Template details</summary>
      <MetadataForm template={template} pending={busy} onSave={json => void graphChange(
        () => signedRequest(path, { method: 'PATCH', json }), 'Template details saved.',
      )} />
    </details>
    <div className="designer-actions actions">
      <Button disabled={!dirty || busy} onClick={savePositions}>Save layout</Button>
      <Button disabled={dirty || busy} onClick={() => void run(async () => {
        setValidation(undefined)
        setValidation(await signedRequest<Validation>(`${path}/validate`, { method: 'POST' }))
      })}>Validate draft</Button>
      <Button className="primary" disabled={dirty || busy} onClick={() => setConfirmPublish(true)}>Publish draft</Button>
      {dirty && <span>Save the layout before validating or publishing.</span>}
    </div>
    {confirmPublish && <Panel className="form-panel">
      <h2>Publish immutable version?</h2>
      <p>Future changes will require a new draft.</p>
      <div className="actions">
        <Button className="primary" disabled={dirty || busy} onClick={() => {
          setConfirmPublish(false)
          void run(async () => { await signedRequest(`${path}/publish`, { method: 'POST' }); await invalidate() })
        }}>Confirm publish</Button>
        <Button onClick={() => setConfirmPublish(false)}>Cancel</Button>
      </div>
    </Panel>}
    {blocker.state === 'blocked' && <Notice tone="error">The layout has unsaved changes.
      <Button onClick={blocker.reset}>Keep editing</Button><Button onClick={blocker.proceed}>Leave without saving</Button>
    </Notice>}
    <Result error={error} />
    {feedback && <Notice tone="success">{feedback}</Notice>}
    {validation && <Panel className="form-panel">
      <h2>Validation</h2>
      {validation.valid ? <Notice tone="success">Draft is ready to publish.</Notice> : <ul className="validation-list">
        {validation.issues.map((issue, index) => {
          const item = graph.nodes.find(candidate => candidate.nodeKey === issue.nodeKey)
            ?? graph.edges.find(candidate => candidate.edgeKey === issue.edgeKey)
          return <li key={index}>{issue.message} {item && <button type="button" className="link-button"
            onClick={() => setSelection({ kind: 'item', id: item.id })}>Show {graph.nodes.some(n => n.id === item.id) ? 'node' : 'transition'}</button>}</li>
        })}
      </ul>}
    </Panel>}
    <div className="designer-grid">
      <Panel className="form-panel">
        <h2>Node palette</h2>
        <div className="actions palette">{nodeTypes.map(kind => <Button key={kind} draggable={!busy} disabled={busy}
          onDragStart={event => {
            event.dataTransfer.setData('application/flowpilot-node', kind)
            event.dataTransfer.effectAllowed = 'copy'
          }}
          onClick={() => addNode(kind, { x: 35 + graph.nodes.length % 3 * 220, y: 35 + Math.floor(graph.nodes.length / 3) * 115 })}
        >Add {nodeLabels[kind].toLowerCase()}</Button>)}</div>
        <ReactFlowProvider><FlowCanvas graph={graph} positions={positions} selected={selected} editable={!busy}
          onSelect={id => setSelection({ kind: 'item', id })} onClear={() => setSelection(undefined)}
          onAdd={addNode}
          onConnect={connection => setSelection({ kind: 'connection', endpoints: {
            sourceNodeId: connection.source, targetNodeId: connection.target,
          } })}
          onPositions={changes => {
            const moves = changes.flatMap(change => change.type === 'position' && change.position
              ? [[change.id, { x: Math.round(change.position.x), y: Math.round(change.position.y) }] as const] : [])
            if (moves.length) setPositions(current => ({ ...current, ...Object.fromEntries(moves) }))
          }} /></ReactFlowProvider>
      </Panel>
      <Panel className="form-panel designer-inspector">
        <h2>Properties</h2>
        {!selection && <p>Select a node or transition to edit its properties.</p>}
        {node && <NodeProperties key={node.id} node={node} nodes={graph.nodes} pending={busy}
          connected={graph.edges.some(item => item.sourceNodeId === node.id || item.targetNodeId === node.id)}
          onSave={(name, config) => graphChange(() => signedRequest(`${path}/nodes/${node.id}`, {
            method: 'PATCH', json: { name, config },
          }), 'Node properties saved.')}
          onDelete={() => { if (window.confirm(`Delete ${node.name}?`)) void graphChange(async () => {
            await signedRequest(`${path}/nodes/${node.id}`, { method: 'DELETE' })
            setPositions(current => Object.fromEntries(Object.entries(current).filter(([id]) => id !== node.id)))
            setSelection(undefined)
          }, 'Node deleted.') }} />}
        {(edge || selection?.kind === 'connection') && <TransitionProperties
          key={edge?.id ?? JSON.stringify(selection)} nodes={graph.nodes} existing={edge}
          endpoints={selection?.kind === 'connection' ? selection.endpoints : undefined} pending={busy}
          onCancel={() => setSelection(undefined)}
          onSave={fields => void graphChange(async () => {
            const saved = await signedRequest<Transition>(`${path}/edges${edge ? '/' + edge.id : ''}`, {
              method: edge ? 'PUT' : 'POST', json: edge ? fields : { ...fields, edgeKey: workflowKey('edge') },
            })
            setSelection({ kind: 'item', id: saved.id })
          }, 'Transition saved.')}
          onDelete={edge ? () => { if (window.confirm('Delete this transition?')) void graphChange(async () => {
            await signedRequest(`${path}/edges/${edge.id}`, { method: 'DELETE' })
            setSelection(undefined)
          }, 'Transition deleted.') } : undefined}
        />}
        <div className="designer-transitions">
          <h3>Transitions</h3>
          <Button disabled={busy || graph.nodes.length < 2}
            onClick={() => setSelection({ kind: 'connection' })}>Add transition</Button>
          <ul className="directory">{graph.edges.map(item => <li key={item.id}><button type="button" className="link-button"
            onClick={() => setSelection({ kind: 'item', id: item.id })}>
            {graph.nodes.find(n => n.id === item.sourceNodeId)?.name} → {graph.nodes.find(n => n.id === item.targetNodeId)?.name}
            {item.condition && ` (${item.condition.outcome})`}
          </button></li>)}</ul>
        </div>
      </Panel>
    </div>
  </>
}

