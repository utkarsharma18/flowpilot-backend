import { useQuery } from '@tanstack/react-query'
import { apiRequest } from '../../lib/api'

export function useBackendHealth() {
  return useQuery({
    queryKey: ['backend', 'health'],
    queryFn: async ({ signal }) => {
      const health = await apiRequest<{ status?: unknown }>('/actuator/health', { signal })
      if (typeof health?.status !== 'string') throw new Error('The backend returned an invalid health status.')
      return health.status
    },
  })
}
