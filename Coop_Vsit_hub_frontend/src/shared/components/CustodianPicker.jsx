import React from 'react';

/** Picks everyone responsible for a room. `selected` holds { id, fullName, email } entries. */
export const CustodianPicker = ({ users = [], selected = [], onChange, isLoading = false }) => {
  const remaining = users.filter((u) => !selected.some((s) => String(s.id) === String(u.id)));

  return (
    <div className="space-y-2">
      {selected.length > 0 && (
        <ul className="space-y-1.5">
          {selected.map((person) => (
            <li key={person.id} className="flex items-center justify-between gap-2 px-3 py-2 rounded-xl bg-white border border-slate-200 text-xs">
              <div className="min-w-0">
                <p className="font-semibold text-slate-800 truncate">{person.fullName}</p>
                <p className="text-[11px] text-slate-500 font-mono truncate">{person.email}</p>
              </div>
              <button
                type="button"
                onClick={() => onChange(selected.filter((s) => s.id !== person.id))}
                className="px-1.5 text-slate-400 hover:text-rose-600 cursor-pointer shrink-0"
                aria-label={`Remove ${person.fullName}`}
              >
                ✕
              </button>
            </li>
          ))}
        </ul>
      )}
      <select
        value=""
        disabled={isLoading}
        onChange={(e) => {
          const user = users.find((u) => String(u.id) === e.target.value);
          if (user) {
            onChange([...selected, { id: user.id, fullName: user.fullName || user.username, email: user.email || '' }]);
          }
        }}
        className="w-full px-3.5 py-2 text-xs rounded-xl border border-slate-200 bg-white focus:outline-none focus:ring-2 focus:ring-[#00adef] font-medium text-slate-800"
      >
        <option value="">
          {isLoading ? 'Loading staff...' : selected.length ? '+ Add another person' : '-- Select a responsible person --'}
        </option>
        {remaining.map((u) => (
          <option key={u.id} value={u.id}>
            {u.fullName || u.username}{u.department ? ` • ${u.department}` : ''}{u.email ? ` — ${u.email}` : ''}
          </option>
        ))}
      </select>
    </div>
  );
};

export default CustodianPicker;
