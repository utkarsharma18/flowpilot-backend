import { useQuery } from '@tanstack/react-query'
import { signedRequest } from '../auth/session'
import { orgPath } from '../organizations/model'
import type { Page } from '../organizations/model'

export type Template = { id: string; name: string; description: string | null; category: string | null
  status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED'; draftVersionId: string | null }
export const nodeTypes = ['START', 'TASK', 'APPROVAL', 'DECISION', 'PARALLEL_SPLIT', 'PARALLEL_JOIN', 'END'] as const
export type NodeType = typeof nodeTypes[number]
export const nodeLabels: Record<NodeType, string> = {
  START: 'Start', TASK: 'Task', APPROVAL: 'Approval', DECISION: 'Decision',
  PARALLEL_SPLIT: 'Parallel split', PARALLEL_JOIN: 'Parallel join', END: 'End',
}
export type Config = Record<string, unknown>
export type WorkflowNode = { id: string; nodeKey: string; nodeType: NodeType; name: string
  config: Config; positionX: number | null; positionY: number | null }
export type Transition = { id: string; edgeKey: string; sourceNodeId: string; targetNodeId: string
  label: string | null; condition: { outcome: string } | null }
export type Graph = { nodes: WorkflowNode[]; edges: Transition[] }
export type Issue = { code: string; message: string; nodeKey: string | null; edgeKey: string | null }
export type Validation = { valid: boolean; issues: Issue[] }
export type Version = { id: string; versionNumber: number; status: 'DRAFT' | 'PUBLISHED'; publishedAt: string | null }
export type VersionDetail = { version: Version; definition: (Graph & {
  name: string; description: string | null; category: string | null
}) | null }

export const workflowsPath = (org: string) => `${orgPath(org)}/workflow-templates` as const
export const workflowPath = (org: string, id: string) => `${workflowsPath(org)}/${encodeURIComponent(id)}` as const
export const pathsFor = (org: string) => `/organizations/${encodeURIComponent(org)}/workflows`

export async function allPages<T>(path: `/${string}`, signal: AbortSignal) {
  const result: T[] = []
  for (let page = 0; ; page++) {
    const data = await signedRequest<Page<T>>(`${path}?size=100&page=${page}`, { signal })
    result.push(...data.items)
    if (page + 1 >= data.totalPages) return result
  }
}

export function useDraftGraph(org: string, id: string, draft: string) {
  const path = workflowPath(org, id)
  return useQuery({
    queryKey: ['organization', org, 'workflow-graph', id, draft],
    queryFn: async ({ signal }): Promise<Graph> => {
      const [nodes, edges] = await Promise.all([
        allPages<WorkflowNode>(`${path}/nodes`, signal), allPages<Transition>(`${path}/edges`, signal),
      ])
      return { nodes, edges }
    },
  })
}

export const workflowKey = (prefix: string) => prefix + '-' + crypto.randomUUID().replaceAll('-', '').slice(0, 16)

