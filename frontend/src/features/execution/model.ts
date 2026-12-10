import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useRef } from 'react'
import { signedRequest } from '../auth/session'
import { orgPath } from '../organizations/model'

export type Instance = {
  id: string; templateName: string | null; versionNumber: number; status: string; startedAt: string
  finishedAt: string | null; startedBy: string; currentNodeId: string | null; currentNodeKey: string | null
  failureReason: string | null; activeTokens: { tokenId: string; nodeId: string; nodeKey: string; waitingAtJoin: boolean }[]
}
export type LaunchOption = { templateId: string; versionId: string; versionNumber: number; name: string }
export type Task = {
  id: string; instanceId: string; name: string; instructions: string | null; status: string
  assigneeUserId: string | null; assigneeTeamId: string | null; dueAt: string | null; completedAt: string | null
  overdue: boolean; nodeType: 'TASK' | 'APPROVAL'; requiresComment: boolean; approvalOutcome: string | null; decisionComment: string | null
}
export type Event = { id: number; actorId: string | null; eventType: string; nodeId: string | null; taskId: string | null; occurredAt: string }
export const runtimeUrl = (org: string, path: string) => `/organizations/${encodeURIComponent(org)}/${path}`
export const time = (value: string) => new Date(value).toLocaleString()
export const label = (value: string) => value.toLowerCase().replaceAll('_', ' ').replace(/^./, first => first.toUpperCase())

export function jsonObject(raw: string) {
  const data: unknown = raw.trim() ? JSON.parse(raw) : {}
  if (!data || typeof data !== 'object' || Array.isArray(data)) throw new Error('Enter a JSON object.')
  return data
}

export function useCommand<T>(org: string) {
  const client = useQueryClient()
  const receipt = useRef<{ request: string; key: string } | null>(null)
  return useMutation({
    mutationFn: async ({ path, json }: { path: string; json?: unknown }) => {
      const request = JSON.stringify([path, json])
      if (receipt.current?.request !== request) receipt.current = { request, key: crypto.randomUUID() }
      const result = await signedRequest<T>(`${orgPath(org)}${path}`, {
        method: 'POST', json, headers: { 'Idempotency-Key': receipt.current.key },
      })
      receipt.current = null
      return result
    },
    onSettled: () => client.invalidateQueries({ queryKey: ['organization', org] }),
  })
}
