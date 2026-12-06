import dayjs, { type Dayjs } from 'dayjs';

/** Date presets of the report period selector. */
export const PERIOD_PRESETS = [
  { value: 'TODAY', label: 'Today' },
  { value: 'YESTERDAY', label: 'Yesterday' },
  { value: 'THIS_WEEK', label: 'This week' },
  { value: 'THIS_MONTH', label: 'This month' },
  { value: 'LAST_MONTH', label: 'Last month' },
  { value: 'THIS_FY', label: 'This financial year' },
  { value: 'CUSTOM', label: 'Custom' },
] as const;

export type PeriodPreset = (typeof PERIOD_PRESETS)[number]['value'];

const fmt = (d: Dayjs) => d.format('YYYY-MM-DD');

/** The from/to dates of a preset; the financial year starts in April by default. */
export function presetRange(preset: string, today: Dayjs = dayjs(), fyStartMonth = 4): { from: string; to: string } | null {
  switch (preset) {
    case 'TODAY': return { from: fmt(today), to: fmt(today) };
    case 'YESTERDAY': { const y = today.subtract(1, 'day'); return { from: fmt(y), to: fmt(y) }; }
    case 'THIS_WEEK': {
      // Weeks start on Monday.
      const offset = (today.day() + 6) % 7;
      return { from: fmt(today.subtract(offset, 'day')), to: fmt(today) };
    }
    case 'THIS_MONTH': return { from: fmt(today.startOf('month')), to: fmt(today) };
    case 'LAST_MONTH': {
      const last = today.subtract(1, 'month');
      return { from: fmt(last.startOf('month')), to: fmt(last.endOf('month')) };
    }
    case 'THIS_FY': {
      const startYear = today.month() + 1 >= fyStartMonth ? today.year() : today.year() - 1;
      return { from: fmt(dayjs(new Date(startYear, fyStartMonth - 1, 1))), to: fmt(today) };
    }
    default: return null;
  }
}

/** The preset matching a range, or CUSTOM. */
export function presetOf(from: string | null, to: string | null, today: Dayjs = dayjs()): string {
  if (!from || !to) return 'THIS_MONTH';
  for (const p of PERIOD_PRESETS) {
    const r = presetRange(p.value, today);
    if (r && r.from === from && r.to === to) return p.value;
  }
  return 'CUSTOM';
}

/** Initial parameter values: defaults of the definition, overridden by the URL. */
export function initialParams(parameters: { key: string; type: string; defaultValue: string | null }[],
  fromUrl: Record<string, string>, today: Dayjs = dayjs()): Record<string, string> {
  const out: Record<string, string> = {};
  for (const p of parameters) {
    if (p.type === 'DATE_RANGE') {
      const r = presetRange(p.defaultValue ?? 'THIS_MONTH', today) ?? presetRange('THIS_MONTH', today)!;
      out.from = fromUrl.from ?? r.from;
      out.to = fromUrl.to ?? r.to;
    } else if (fromUrl[p.key] !== undefined) {
      out[p.key] = fromUrl[p.key];
    } else if (p.defaultValue) {
      out[p.key] = p.defaultValue;
    }
  }
  return out;
}
