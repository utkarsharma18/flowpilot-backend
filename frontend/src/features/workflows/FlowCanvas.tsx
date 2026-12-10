import { Background, Controls, Handle, MarkerType, Position, ReactFlow, useReactFlow } from '@xyflow/react'
import type { Connection, Edge, Node, NodeChange, NodeProps, XYPosition } from '@xyflow/react'
import type { DragEvent } from 'react'
import '@xyflow/react/dist/style.css'
import { nodeLabels, nodeTypes } from './model'
import type { Graph, NodeType } from './model'

type CanvasNode = Node<{ name: string; kind: NodeType }, 'workflow'>

function WorkspaceNode({ data }: NodeProps<CanvasNode>) {
  return <div className={`workflow-node kind-${data.kind.toLowerCase()}`}>
    {data.kind !== 'START' && <Handle type="target" position={Position.Left} />}
    <small>{nodeLabels[data.kind]}</small><strong>{data.name}</strong>
    {data.kind !== 'END' && <Handle type="source" position={Position.Right} />}
  </div>
}

const customNodes = { workflow: WorkspaceNode }

type Props = { graph: Graph; positions?: Record<string, XYPosition>; selected?: string; editable?: boolean
  onPositions?: (changes: NodeChange<CanvasNode>[]) => void
  onSelect?: (id: string) => void; onClear?: () => void
  onConnect?: (connection: Connection) => void; onAdd?: (kind: NodeType, position: XYPosition) => void }

export function FlowCanvas({ graph, positions, selected, editable = false, onPositions, onSelect, onClear, onConnect, onAdd }: Props) {
  const { screenToFlowPosition } = useReactFlow<CanvasNode, Edge>()
  const nodes: CanvasNode[] = graph.nodes.map((node, index) => ({
    id: node.id, type: 'workflow', data: { name: node.name, kind: node.nodeType }, selected: selected === node.id,
    position: positions?.[node.id] ?? { x: node.positionX ?? index % 3 * 220, y: node.positionY ?? Math.floor(index / 3) * 115 },
    ariaLabel: `${nodeLabels[node.nodeType]} node ${node.name}`,
  }))
  const edges: Edge[] = graph.edges.map(edge => ({
    id: edge.id, source: edge.sourceNodeId, target: edge.targetNodeId, selected: selected === edge.id,
    label: [edge.label, edge.condition?.outcome].filter(Boolean).join(' · '),
    markerEnd: { type: MarkerType.ArrowClosed, color: '#6256ac' },
    style: { stroke: '#6256ac', strokeWidth: selected === edge.id ? 3 : 2 },
  }))
  function drop(event: DragEvent) {
    event.preventDefault()
    const kind = event.dataTransfer.getData('application/flowpilot-node') as NodeType
    if (editable && nodeTypes.includes(kind)) {
      onAdd?.(kind, screenToFlowPosition({ x: event.clientX, y: event.clientY }))
    }
  }
  return <div className="workflow-canvas" aria-label="Workflow canvas">
    <ReactFlow nodes={nodes} edges={edges} nodeTypes={customNodes} fitView minZoom={0.2}
      nodesDraggable={editable} nodesConnectable={editable} deleteKeyCode={null} multiSelectionKeyCode={null}
      onNodesChange={editable ? changes => onPositions?.(changes.toArray()) : undefined}
      onNodeClick={(_, node) => onSelect?.(node.id)} onEdgeClick={(_, edge) => onSelect?.(edge.id)}
      onPaneClick={onClear}
      onConnect={editable ? onConnect : undefined}
      isValidConnection={connection => connection.source !== connection.target}
      onDragOver={editable ? event => { event.preventDefault(); event.dataTransfer.dropEffect = 'copy' } : undefined}
      onDrop={editable ? drop : undefined}>
      <Background gap={20} />
      <Controls showInteractive={false} />
    </ReactFlow>
  </div>
}

