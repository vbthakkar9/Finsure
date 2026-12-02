import { Button, Menu, MenuItem, Stack, TextField, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { inventoryDocApi } from '@/api/inventory';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { DocStatusChip, InventoryTabs, StoreRequiredHint } from '@/features/inventory/InventoryParts';
import { DOC_TYPES, DOC_TYPE_LABEL, DOC_TYPE_PERMISSION, STATUS_LABEL } from '@/features/inventory/documentRules';
import { formatDate } from '@/utils/format';
import type { InventoryDocListItem, InventoryDocStatus } from '@/types/inventory';

/** Opening stock, adjustments, write-offs, counts and transfers. */
export function InventoryDocumentsPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const [params, setParams] = useSearchParams();
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [menu, setMenu] = useState<HTMLElement | null>(null);
  const type = params.get('type') ?? '';
  const status = params.get('status') ?? '';
  const setFilter = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value); else next.delete(key);
    setParams(next, { replace: true });
    setPage(0);
  };
  const query = { q: q || undefined, type: type || undefined, status: status || undefined, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['inventory-docs', ctx.contextKey, query],
    queryFn: () => inventoryDocApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const atStore = ctx.level === 'STORE';
  const creatable = DOC_TYPES.filter((t) => can(DOC_TYPE_PERMISSION[t.value]));
  const showStore = !atStore;

  return (
    <>
      <PageHeader title="Inventory" subtitle="Stock documents of the store"
        actions={atStore && creatable.length > 0 && (
          <>
            <Button variant="contained" startIcon={<AddIcon />} onClick={(e) => setMenu(e.currentTarget)}
              aria-haspopup="menu">New document</Button>
            <Menu anchorEl={menu} open={!!menu} onClose={() => setMenu(null)}>
              {creatable.map((t) => (
                <MenuItem key={t.value} onClick={() => navigate(`/inventory/documents/new?type=${t.value}`)}>
                  <Stack>
                    <Typography variant="body2" fontWeight={600}>{t.label}</Typography>
                    <Typography variant="caption" color="text.secondary">{t.description}</Typography>
                  </Stack>
                </MenuItem>
              ))}
            </Menu>
          </>
        )} />
      <InventoryTabs />
      {!atStore && creatable.length > 0 && <StoreRequiredHint action="create stock documents" />}
      <ServerDataTable<InventoryDocListItem>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }} searchPlaceholder="Search number or reason"
        rowKey={(d) => d.id}
        onRowClick={(d) => navigate(`/inventory/documents/${d.id}`)}
        emptyMessage="No stock documents"
        toolbar={
          <Stack direction="row" spacing={2}>
            <TextField select size="small" label="Type" value={type} sx={{ minWidth: 170 }} onChange={(e) => setFilter('type', e.target.value)}>
              <MenuItem value="">All types</MenuItem>
              {DOC_TYPES.map((t) => <MenuItem key={t.value} value={t.value}>{t.label}</MenuItem>)}
            </TextField>
            <TextField select size="small" label="Status" value={status} sx={{ minWidth: 170 }} onChange={(e) => setFilter('status', e.target.value)}>
              <MenuItem value="">All statuses</MenuItem>
              {(Object.keys(STATUS_LABEL) as InventoryDocStatus[]).map((s) => <MenuItem key={s} value={s}>{STATUS_LABEL[s]}</MenuItem>)}
            </TextField>
          </Stack>
        }
        columns={[
          { key: 'no', header: 'Number', render: (d) => <Typography variant="body2" fontWeight={600}>{d.docNo}</Typography> },
          { key: 'date', header: 'Date', render: (d) => formatDate(d.docDate) },
          { key: 'type', header: 'Type', render: (d) => DOC_TYPE_LABEL[d.docType] },
          ...(showStore ? [{ key: 'store', header: 'Store', render: (d: InventoryDocListItem) => d.storeName }] : []),
          { key: 'target', header: 'To store', render: (d) => d.targetStoreName ?? '-' },
          { key: 'lines', header: 'Lines', align: 'right', render: (d) => d.lineCount },
          { key: 'reason', header: 'Reason', render: (d) => d.reason ?? '-' },
          { key: 'by', header: 'Created by', render: (d) => d.createdByName ?? '-' },
          { key: 'status', header: 'Status', render: (d) => <DocStatusChip status={d.status} /> },
        ]}
      />
    </>
  );
}
