import type { ComponentPropsWithoutRef, ReactNode } from 'react'

export function Panel({ children, className = '', ...props }: ComponentPropsWithoutRef<'section'>) {
  return <section {...props} className={`panel ${className}`}>{children}</section>
}

export function Button({ className = '', type = 'button', ...props }: ComponentPropsWithoutRef<'button'>) {
  return <button {...props} type={type} className={`button ${className}`} />
}

export function PageHeading({ title, description }: { title: string; description: string }) {
  return <header className="page-heading"><h1>{title}</h1><p>{description}</p></header>
}

export function Notice({ tone = 'neutral', children }: {
  tone?: 'neutral' | 'success' | 'error'
  children: ReactNode
}) {
  return <div className={`notice notice-${tone}`} role="status">{children}</div>
}
