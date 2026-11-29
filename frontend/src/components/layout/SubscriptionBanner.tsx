import { Alert } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { meApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';
import { formatDate } from '@/utils/format';
import type { SubscriptionBanner as Banner } from '@/types/api';

/** The last day of a period (endsAt is exclusive). */
export function lastDay(endsAt: string): string {
  return formatDate(new Date(new Date(endsAt).getTime() - 1000).toISOString());
}

/** Banner text for the subscription state, or null when nothing needs saying. */
export function bannerMessage(b: Banner): { severity: 'warning' | 'error'; text: string } | null {
  if (b.readOnly) {
    const when = b.state === 'ENDED' && b.endsAt ? ` on ${lastDay(b.endsAt)}` : '';
    return {
      severity: 'error',
      text: b.state === 'NONE'
        ? 'No subscription is active yet. You can view data, but changes are not possible. Contact your Finsure administrator.'
        : `Your subscription ended${when}. Data is read-only until it is renewed. Contact your Finsure administrator.`,
    };
  }
  if (b.endingSoon && b.endsAt && b.daysLeft != null) {
    const days = b.daysLeft <= 1 ? 'today' : `in ${b.daysLeft} days`;
    return { severity: 'warning', text: `Your ${b.planName ?? ''} subscription ends ${days} (last day ${lastDay(b.endsAt)}). After that, data becomes read-only until it is renewed.` };
  }
  return null;
}

/** Shown above every organization page when the subscription ends soon or has ended. */
export function SubscriptionBanner() {
  const ctx = useBusinessContext();
  const { data } = useQuery({
    queryKey: ['me-subscription', ctx.selection?.organizationId],
    queryFn: meApi.subscription,
    enabled: ctx.ready && !!ctx.selection,
    staleTime: 60_000,
  });
  const message = data ? bannerMessage(data) : null;
  if (!message) return null;
  return <Alert severity={message.severity} sx={{ mb: 2 }} role="status">{message.text}</Alert>;
}
