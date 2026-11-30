import dayjs from 'dayjs';
import relativeTime from 'dayjs/plugin/relativeTime';

dayjs.extend(relativeTime);

export function formatDateTime(value: string | null | undefined, format = 'DD MMM YYYY, HH:mm'): string {
  return value ? dayjs(value).format(format) : '-';
}

export function formatDate(value: string | null | undefined, format = 'DD MMM YYYY'): string {
  return value ? dayjs(value).format(format) : '-';
}

export function fromNow(value: string | null | undefined): string {
  return value ? dayjs(value).fromNow() : '-';
}

/** "STORE_CREATED" -> "Store created" */
export function humanize(code: string | null | undefined): string {
  if (!code) return '';
  const text = code.toLowerCase().replace(/_/g, ' ');
  return text.charAt(0).toUpperCase() + text.slice(1);
}

export function limitText(used: number, limit: number | null): string {
  return limit == null ? `${used} (unlimited)` : `${used} of ${limit}`;
}

const MONEY = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', minimumFractionDigits: 2 });

/** 1234.5 -> "₹1,234.50"; null/undefined -> "-". */
export function formatMoney(value: number | null | undefined): string {
  return value == null ? '-' : MONEY.format(value);
}
