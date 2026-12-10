import { Activity, Building2, GitFork, ListTodo } from 'lucide-react'

export const sections = [
  { path: '/organizations', label: 'Organizations', icon: Building2, color: 'blue',
    description: 'Manage workspaces, members, and roles.', availability: 'Organization screens are planned for Phase 6B.' },
  { path: '/workflows', label: 'Workflows', icon: GitFork, color: 'purple',
    description: 'Build workflow templates and track runs.', availability: 'Workflow screens are planned for the workflow management phase.' },
  { path: '/runs', label: 'Workflow runs', icon: Activity, color: 'blue',
    description: 'Launch published workflows and track progress.' },
  { path: '/tasks', label: 'My tasks', icon: ListTodo, color: 'amber',
    description: 'Review assignments and approvals.' },
]
