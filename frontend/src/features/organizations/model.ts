import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { signedRequest } from '../auth/session'

export type Organization = { id: string; name: string; slug: string; membershipId: string; permissions: string[] }
export type MemberStatus = 'INVITED' | 'ACTIVE' | 'SUSPENDED' | 'REMOVED'
export type Member = { id: string; userId: string; fullName: string; email: string; creator: boolean; status: MemberStatus }
export type Team = { id: string; name: string; description: string | null }
export type TeamMember = { userId: string; fullName: string }
export type Page<T> = { items: T[]; page: number; totalPages: number }
export type Action = { path: `/${string}`; method: 'POST' | 'PATCH' | 'PUT' | 'DELETE'; json?: unknown }

export const orgPath = (id: string) => `/api/organizations/${encodeURIComponent(id)}` as const
const orgKey = ['organizations'] as const

export function useOrganizations() {
  return useQuery({ queryKey: orgKey, queryFn: ({ signal }) => signedRequest<Organization[]>('/api/organizations', { signal }) })
}

export function useOrgData<T>(id: string, path: string, refetchInterval?: number) {
  return useQuery({
    queryKey: ['organization', id, path],
    queryFn: ({ signal }) => signedRequest<T>(`${orgPath(id)}${path}`, { signal }),
    refetchInterval,
  })
}

export function useOrgAction(id?: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ path, ...options }: Action) => signedRequest<{ id: string } | undefined>(path, options),
    onSettled: async () => {
      await client.invalidateQueries({ queryKey: orgKey })
      if (id) await client.invalidateQueries({ queryKey: ['organization', id] })
    },
  })
}

