import { Activity, CircleAlert, CircleCheck, LoaderCircle, RefreshCw } from 'lucide-react'
import { Button, Notice, Panel } from '../../components/ui'
import { useBackendHealth } from './useBackendHealth'

export function BackendStatus() {
  const health = useBackendHealth()
  const healthy = health.data === 'UP' && !health.isError

  return (
    <Panel aria-labelledby="backend-heading" className="backend-panel">
      <div className="panel-heading">
        <span className="tile-icon green"><Activity size={20} /></span>
        <div><h2 id="backend-heading">Backend status</h2><p>Spring Boot health endpoint</p></div>
      </div>
      {health.isFetching ? (
        <Notice><LoaderCircle size={18} className="spin" /> Checking connection…</Notice>
      ) : healthy ? (
        <Notice tone="success"><CircleCheck size={18} /> Backend is operational</Notice>
      ) : (
        <Notice tone="error"><CircleAlert size={18} />
          {health.isError ? 'Backend health check failed' : `Backend reported ${health.data ?? 'an unknown status'}`}
        </Notice>
      )}
      {health.isError && !health.isFetching && <p className="error-detail">{health.error.message}</p>}
      <div className="panel-footer">
        <code>/actuator/health</code>
        <Button disabled={health.isFetching} onClick={() => void health.refetch()}>
          <RefreshCw size={15} /> Retry check
        </Button>
      </div>
    </Panel>
  )
}
