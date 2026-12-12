import type { ReactNode } from 'react'

/**
 * Shows why a control is unavailable. A disabled button does not receive the mouse, so the hover text
 * sits on this wrapper, around the greyed-out control. With no reason it adds nothing.
 */
export default function Gated({ reason, children, className = 'inline-flex' }: {
  reason: string | null | undefined
  children: ReactNode
  className?: string
}) {
  if (!reason) return <>{children}</>
  return (
    <span title={reason} className={className}>
      {children}
    </span>
  )
}
