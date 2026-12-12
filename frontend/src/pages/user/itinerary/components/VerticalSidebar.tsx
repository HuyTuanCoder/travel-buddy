import type { LucideIcon } from 'lucide-react'

interface VerticalSidebarProps {
  /** badge: a small count on the icon, such as suggestions waiting */
  tabs: { id: string; icon: LucideIcon; label: string; onClick: () => void; isActive?: boolean; badge?: number }[]
}

export default function VerticalSidebar({ tabs }: VerticalSidebarProps) {
  return (
    <div 
      className="w-14 shrink-0 border-r border-slate-200 flex flex-col items-center py-4 bg-white z-10 space-y-4"
    >
      {tabs.map(tab => (
        <div 
          key={tab.id}
          className={`relative w-10 h-10 flex items-center justify-center rounded-xl cursor-pointer transition-colors ${
            tab.isActive 
              ? 'bg-blue-50 text-blue-600' 
              : 'text-slate-500 hover:bg-slate-100 hover:text-slate-700'
          }`}
          onClick={tab.onClick}
          title={tab.label}
        >
          <tab.icon size={20} />
          {!!tab.badge && (
            <span className="absolute -top-1 -right-1 min-w-4 h-4 px-1 rounded-full bg-violet-600 text-[9px] font-semibold text-white flex items-center justify-center">
              {tab.badge}
            </span>
          )}
        </div>
      ))}
    </div>
  )
}
