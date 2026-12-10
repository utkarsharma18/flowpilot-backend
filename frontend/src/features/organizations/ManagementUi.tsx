import type { ReactNode } from 'react'
import { Button, Notice } from '../../components/ui'
import type { Page } from './model'

export function Result({ pending, error, children }: { pending?: boolean; error: Error | null; children?: ReactNode }) {
  if (pending) return <Notice>Loading…</Notice>
  if (error) return <Notice tone="error">{error.message}</Notice>
  return children
}

export function Pager({ data, onPage }: { data?: Page<unknown>; onPage: (page: number) => void }) {
  if (!data || (data.totalPages < 2 && data.page === 0)) return null
  return <div className="actions pager">
    <Button disabled={data.page === 0} onClick={() => onPage(data.page - 1)}>Previous</Button>
    <span>Page {data.page + 1} of {Math.max(data.page + 1, data.totalPages)}</span>
    <Button disabled={data.page + 1 >= data.totalPages} onClick={() => onPage(data.page + 1)}>Next</Button>
  </div>
}

export const field = (form: HTMLFormElement, name: string) => String(new FormData(form).get(name) ?? '').trim()

