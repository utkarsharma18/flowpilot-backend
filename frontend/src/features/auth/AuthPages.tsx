import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, Navigate, Outlet, useLocation, useNavigate } from 'react-router'
import { Button, Notice, PageHeading, Panel } from '../../components/ui'
import { ApiError, apiRequest } from '../../lib/api'
import { restoreSession, signIn, signOut, useSession } from './session'

function destination(state: unknown) {
  const from = (state as { from?: unknown } | null)?.from
  return typeof from === 'string' && /^\/(?![\\/])/.test(from) ? from : '/'
}

export function RequireSession() {
  const session = useSession()
  const { pathname, search } = useLocation()
  if (session.status === 'loading') return <Notice>Restoring your session…</Notice>
  if (session.status === 'unavailable') {
    return <div className="form-stack">
      <Notice tone="error">{session.message}</Notice>
      <div className="actions">
        <Button onClick={() => void restoreSession()}>Retry</Button>
        <Button onClick={() => void signOut().catch(() => undefined)}>Return to sign in</Button>
      </div>
    </div>
  }
  if (session.status !== 'signed-in') return <Navigate to="/login" state={{ from: pathname + search }} replace />
  return <Outlet />
}

export function AuthPage({ registration = false }: { registration?: boolean }) {
  const session = useSession()
  const location = useLocation()
  const navigate = useNavigate()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const loginState = location.state as { registered?: boolean; from?: string } | null
  if (session.status === 'signed-in') return <Navigate replace to={destination(location.state)} />
  if (session.status === 'loading') return <Notice>Restoring your session…</Notice>

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    setBusy(true)
    setError('')
    const form = new FormData(event.currentTarget)
    const email = String(form.get('email')).trim()
    const password = String(form.get('password'))
    try {
      if (registration) {
        await apiRequest('/api/auth/register', {
          method: 'POST', json: { email, password, fullName: String(form.get('fullName')).trim() },
        })
        await navigate('/login', { replace: true, state: { from: destination(location.state), registered: true } })
      } else {
        await signIn(email, password)
        await navigate(destination(location.state), { replace: true })
      }
    } catch (failure) {
      setError(failure instanceof ApiError && failure.status === 401
        ? 'The email or password is incorrect, or the account is unavailable.'
        : failure instanceof Error ? failure.message : 'The request could not be completed.')
    } finally {
      setBusy(false)
    }
  }

  return <div className="auth-page">
    <PageHeading title={registration ? 'Create an account' : 'Sign in to FlowPilot'}
      description={registration ? 'Use an email address you can share with your organization admin.' : 'Sign in to access your organizations.'} />
    <Panel className="form-panel">
      <form onSubmit={submit} className="form-stack">
        {!registration && loginState?.registered && <Notice tone="success">Account created. Sign in to continue.</Notice>}
        {error && <Notice tone="error">{error}</Notice>}
        {registration && <label>Full name<input name="fullName" autoComplete="name" maxLength={160} required /></label>}
        <label>Email<input name="email" type="email" autoComplete="username" maxLength={320} required /></label>
        <label>Password<input name="password" type="password" minLength={registration ? 15 : undefined} maxLength={128}
          autoComplete={registration ? 'new-password' : 'current-password'} required
          aria-describedby={registration ? 'password-length' : undefined} /></label>
        {registration && <small id="password-length">Use at least 15 characters.</small>}
        <Button className="primary" disabled={busy} type="submit">{busy ? 'Submitting…' : registration ? 'Create account' : 'Sign in'}</Button>
      </form>
    </Panel>
    <Link className="text-link" state={{ from: destination(location.state) }} to={registration ? '/login' : '/register'}>
      {registration ? 'Already have an account? Sign in' : 'Create an account'}
    </Link>
  </div>
}

