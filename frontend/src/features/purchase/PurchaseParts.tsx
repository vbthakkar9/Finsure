import { Autocomplete, Card, CardContent, Chip, Stack, Tab, Tabs, TextField, Typography } from '@mui/material';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink, useLocation } from 'react-router-dom';
import { supplierApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';
import { useDebouncedValue } from '@/components/tables/ServerDataTable';
import { formatMoney } from '@/utils/format';
import type { Supplier } from '@/types/api';
import { PURCHASE_STATUS_COLOR, PURCHASE_STATUS_LABEL } from './purchaseRules';

const TABS = [
  { path: '/purchases', label: 'Invoices' },
  { path: '/purchases/orders', label: 'Orders' },
  { path: '/purchases/returns', label: 'Returns' },
  { path: '/purchases/payments', label: 'Payments' },
];

export function PurchaseTabs() {
  const { pathname } = useLocation();
  const current = [...TABS].reverse().find((t) => pathname === t.path || pathname.startsWith(`${t.path}/`));
  const value = current?.path === '/purchases' || pathname.startsWith('/purchases/invoices') ? '/purchases' : current?.path ?? false;
  return (
    <Tabs value={value} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
      {TABS.map((t) => <Tab key={t.path} value={t.path} label={t.label} component={RouterLink} to={t.path} />)}
    </Tabs>
  );
}

export function PurchaseStatusChip({ status }: { status: string }) {
  return <Chip size="small" variant="outlined" color={PURCHASE_STATUS_COLOR[status] ?? 'default'} label={PURCHASE_STATUS_LABEL[status] ?? status} />;
}

/** Searchable supplier field (active suppliers). */
export function SupplierSelect({ value, onChange, error, helperText, disabled }: {
  value: { id: string; name: string } | null; onChange: (s: Supplier | null) => void;
  error?: boolean; helperText?: string; disabled?: boolean;
}) {
  const ctx = useBusinessContext();
  const [input, setInput] = useState('');
  const q = useDebouncedValue(input, 250);
  const options = useQuery({
    queryKey: ['supplier-search', ctx.selection?.organizationId, q],
    queryFn: () => supplierApi.list({ q: q || undefined, status: 'ACTIVE', page: 0, size: 20 }),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const items = options.data?.items ?? [];
  const selected = value ? (items.find((s) => s.id === value.id) ?? ({ id: value.id, name: value.name } as Supplier)) : null;
  return (
    <Autocomplete<Supplier>
      options={items} value={selected} disabled={disabled}
      onChange={(_, s) => onChange(s)}
      inputValue={input} onInputChange={(_, v, reason) => { if (reason !== 'reset') setInput(v); }}
      getOptionLabel={(s) => s.name} isOptionEqualToValue={(a, b) => a.id === b.id} filterOptions={(x) => x}
      loading={options.isFetching} noOptionsText={q ? 'No supplier found' : 'Type to search'}
      renderOption={(props, s) => (
        <li {...props} key={s.id}>
          <Stack>
            <Typography variant="body2">{s.name}</Typography>
            <Typography variant="caption" color="text.secondary">{[s.code, s.gstin, s.city].filter(Boolean).join(' · ')}</Typography>
          </Stack>
        </li>
      )}
      renderInput={(params) => <TextField {...params} size="small" label="Supplier" required error={error} helperText={helperText} />}
    />
  );
}

/** Totals block of a purchase document. */
export function AmountSummary({ rows, total, totalLabel = 'Net amount' }: {
  rows: [string, number | null | undefined][]; total: number; totalLabel?: string;
}) {
  return (
    <Card variant="outlined" sx={{ minWidth: 280 }}>
      <CardContent>
        <Stack spacing={0.5}>
          {rows.filter(([, v]) => v != null && v !== 0).map(([label, v]) => (
            <Stack key={label} direction="row" justifyContent="space-between" spacing={4}>
              <Typography variant="body2" color="text.secondary">{label}</Typography>
              <Typography variant="body2">{formatMoney(v)}</Typography>
            </Stack>
          ))}
          <Stack direction="row" justifyContent="space-between" spacing={4} sx={{ pt: 1, borderTop: 1, borderColor: 'divider' }}>
            <Typography variant="subtitle1" fontWeight={700}>{totalLabel}</Typography>
            <Typography variant="subtitle1" fontWeight={700}>{formatMoney(total)}</Typography>
          </Stack>
        </Stack>
      </CardContent>
    </Card>
  );
}
