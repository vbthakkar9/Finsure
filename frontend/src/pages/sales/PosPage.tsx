import {
  Alert, Autocomplete, Box, Button, Card, CardContent, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle,
  Divider, FormControlLabel, Grid, IconButton, List, ListItemButton, ListItemText, Menu, MenuItem, Paper, Stack, Table,
  TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import AddIcon from '@mui/icons-material/Add';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { customerApi } from '@/api/endpoints';
import { posApi, salesInvoiceApi } from '@/api/sales';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { useDebouncedValue } from '@/components/tables/ServerDataTable';
import { StoreRequiredHint } from '@/features/inventory/InventoryParts';
import {
  TENDER_LABEL, applyAllocation, cartTotals, lineAmounts, newTender, productQuantity, tenderBalance, toSaleInput,
  validateSale, type CartLine, type TenderRow,
} from '@/features/sales/posCart';
import { formatDate, formatMoney } from '@/utils/format';
import { randomUuid } from '@/utils/uuid';
import type { Customer } from '@/types/api';
import type { PosProduct, SalesInvoice, Tender } from '@/types/sales';

/**
 * The counter. Keyboard: F2 search, F4 customer, F9 payment, F10 or Ctrl+Enter save. A scanned
 * barcode followed by Enter adds the product; quantities are split over batches first to expire
 * (FEFO) by the server.
 */
export function PosPage() {
  const ctx = useBusinessContext();
  const { can, loading } = usePermissions();
  if (ctx.level !== 'STORE') return <><PageHeader title="Billing" /><StoreRequiredHint action="bill customers" /></>;
  if (!loading && !can('SALES_CREATE')) return <Alert severity="warning">You don't have permission to bill in this store.</Alert>;
  return <Counter key={ctx.contextKey} />;
}

function Counter() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const settings = useQuery({ queryKey: ['counter-settings', ctx.contextKey], queryFn: posApi.settings });
  const s = settings.data;
  const inclusive = s?.pricingMode !== 'TAX_EXCLUSIVE';

  const [lines, setLines] = useState<CartLine[]>([]);
  const [products, setProducts] = useState<Record<string, PosProduct>>({});
  const [tenders, setTenders] = useState<TenderRow[]>([newTender('CASH')]);
  const [cashReceived, setCashReceived] = useState('');
  const [customer, setCustomer] = useState<{ id: string; name: string } | null>(null);
  const [walkInName, setWalkInName] = useState('');
  const [walkInMobile, setWalkInMobile] = useState('');
  const [rxConfirmed, setRxConfirmed] = useState(false);
  const [requestId, setRequestId] = useState(() => randomUuid());
  const [done, setDone] = useState<SalesInvoice | null>(null);
  const [problems, setProblems] = useState<string[]>([]);
  const searchRef = useRef<HTMLInputElement>(null);
  const customerRef = useRef<HTMLInputElement>(null);
  const tenderRef = useRef<HTMLInputElement>(null);

  const totals = useMemo(() => cartTotals(lines, s?.roundOffRule ?? 'NEAREST_1', inclusive), [lines, s?.roundOffRule, inclusive]);
  const balance = tenderBalance(tenders, totals.net);
  const cash = tenders.filter((t) => t.mode === 'CASH').reduce((a, t) => a + (Number(t.amount) || 0), 0);
  const change = cashReceived && Number(cashReceived) > cash ? Number(cashReceived) - cash : 0;
  const rxNeeded = lines.some((l) => l.prescriptionRequired);
  const account = useQuery({
    queryKey: ['customer-account', customer?.id],
    queryFn: () => posApi.account(customer!.id),
    enabled: !!customer,
  });
  const tenderModes = (s?.paymentMethods ?? ['CASH']).filter((m) => m !== 'CREDIT' || (s?.creditSalesEnabled && s.canSellOnCredit));

  // Keep a single tender row equal to the bill while the cashier hasn't split it.
  useEffect(() => {
    setTenders((t) => (t.length === 1 && !t[0].reference ? [{ ...t[0], amount: totals.net ? String(totals.net) : '' }] : t));
  }, [totals.net]);

  const reset = useCallback(() => {
    targetRef.current = {};
    setLines([]); setProducts({}); setTenders([newTender('CASH')]); setCashReceived(''); setCustomer(null);
    setWalkInName(''); setWalkInMobile(''); setRxConfirmed(false); setRequestId(randomUuid()); setProblems([]);
    setDone(null);
    setTimeout(() => searchRef.current?.focus(), 0);
  }, []);

  // The quantity asked for per product, updated at once, so fast repeated scans add up
  // before the server's allocation for the previous scan has come back.
  const linesRef = useRef(lines);
  linesRef.current = lines;
  const targetRef = useRef<Record<string, number>>({});

  const setQuantity = useCallback(async (product: PosProduct, total: number) => {
    targetRef.current[product.id] = total;
    if (total <= 0) {
      delete targetRef.current[product.id];
      setLines((all) => all.filter((l) => l.productId !== product.id));
      return;
    }
    try {
      const allocation = await posApi.allocate(product.id, total);
      if (targetRef.current[product.id] !== total) return; // a newer change is on its way
      setProducts((p) => ({ ...p, [product.id]: product }));
      setLines((all) => applyAllocation(all, product, allocation));
    } catch (e) {
      targetRef.current[product.id] = productQuantity(linesRef.current, product.id);
      enqueueSnackbar(errorMessage(e), { variant: 'warning' });
    }
  }, [enqueueSnackbar]);

  const addProduct = useCallback((product: PosProduct) => {
    if (!product.sellable) { enqueueSnackbar(`${product.name} is not sold at this store`, { variant: 'warning' }); return; }
    const current = targetRef.current[product.id] ?? productQuantity(linesRef.current, product.id);
    void setQuantity(product, current + 1);
  }, [setQuantity, enqueueSnackbar]);

  const save = useMutation({
    mutationFn: () => salesInvoiceApi.create(toSaleInput(lines, tenders, {
      clientRequestId: requestId, customerId: customer?.id, customerName: walkInName, customerMobile: walkInMobile,
      prescriptionConfirmed: rxConfirmed,
    })),
    onSuccess: (inv) => {
      setDone(inv);
      ['stock', 'batches', 'ledger', 'sales-invoices', 'customer-account', 'pos-products'].forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
    },
  });
  const submit = useCallback(() => {
    if (save.isPending || done) return;
    const found = validateSale(lines, tenders, totals.net, {
      prescriptionConfirmed: rxConfirmed, customerId: customer?.id, maxDiscount: s?.maxDiscountPercent ?? 100,
      canOverrideDiscount: !!s?.canOverrideDiscount,
    });
    setProblems(found);
    if (found.length === 0) save.mutate();
  }, [save, done, lines, tenders, totals.net, rxConfirmed, customer?.id, s]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (done) return;
      if (e.key === 'F2') { e.preventDefault(); searchRef.current?.focus(); }
      else if (e.key === 'F4') { e.preventDefault(); customerRef.current?.focus(); }
      else if (e.key === 'F9') { e.preventDefault(); tenderRef.current?.focus(); }
      else if (e.key === 'F10' || (e.key === 'Enter' && e.ctrlKey)) { e.preventDefault(); submit(); }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [submit, done]);

  const updateLine = (key: string, patch: Partial<CartLine>) => setLines((all) => all.map((l) => (l.key === key ? { ...l, ...patch } : l)));

  return (
    <>
      <PageHeader title="Billing" subtitle={`${ctx.store?.name} · F2 search · F4 customer · F9 payment · F10 save`}
        actions={<Button onClick={() => navigate('/sales')}>Sales</Button>} />
      <Grid container spacing={2}>
        <Grid size={{ xs: 12, lg: 8 }}>
          <Stack spacing={2}>
            <ProductFinder inputRef={searchRef} onPick={addProduct} />
            <TableContainer component={Paper} variant="outlined">
              <Table size="small" aria-label="Bill items">
                <TableHead>
                  <TableRow>
                    <TableCell>Item</TableCell><TableCell>Batch</TableCell><TableCell align="right">MRP</TableCell>
                    <TableCell align="right">Price</TableCell><TableCell sx={{ width: 90 }}>Qty</TableCell>
                    <TableCell sx={{ width: 90 }}>Disc %</TableCell><TableCell align="right">Amount</TableCell><TableCell />
                  </TableRow>
                </TableHead>
                <TableBody>
                  {lines.length === 0 && (
                    <TableRow><TableCell colSpan={8}><Typography color="text.secondary" sx={{ py: 3, textAlign: 'center' }}>
                      Scan a barcode or search for a medicine to start the bill.</Typography></TableCell></TableRow>
                  )}
                  {lines.map((l) => (
                    <TableRow key={l.key}>
                      <TableCell>
                        <Typography variant="body2" fontWeight={600}>{l.name}</Typography>
                        {l.prescriptionRequired && <Chip size="small" color="warning" label="Rx" sx={{ mt: 0.5 }} />}
                      </TableCell>
                      <TableCell>
                        <BatchChip line={l} canChange={!!s && (s.canChooseBatch || s.batchSelection === 'MANUAL')}
                          onChange={(b) => updateLine(l.key, { batchId: b.batchId, batchNo: b.batchNo, expiryDate: b.expiryDate,
                            mrp: b.mrp, price: b.price, available: b.available, quantity: Math.min(l.quantity, b.available) })} />
                      </TableCell>
                      <TableCell align="right">{formatMoney(l.mrp)}</TableCell>
                      <TableCell align="right">{formatMoney(l.price)}</TableCell>
                      <TableCell>
                        <TextField size="small" value={l.quantity} slotProps={{ htmlInput: { inputMode: 'numeric', 'aria-label': `Quantity ${l.name} ${l.batchNo}` } }}
                          onChange={(e) => {
                            const q = Math.max(0, Math.floor(Number(e.target.value.replace(/\D/g, '')) || 0));
                            const product = products[l.productId];
                            if (product) void setQuantity(product, productQuantity(lines, l.productId) - l.quantity + q);
                          }} />
                      </TableCell>
                      <TableCell>
                        <TextField size="small" value={l.discountPercent || ''} placeholder="0"
                          error={!s?.canOverrideDiscount && l.discountPercent > (s?.maxDiscountPercent ?? 100)}
                          slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Discount ${l.name}` } }}
                          onChange={(e) => updateLine(l.key, { discountPercent: Math.min(100, Number(e.target.value.replace(/[^0-9.]/g, '')) || 0) })} />
                      </TableCell>
                      <TableCell align="right">{formatMoney(lineAmounts(l, inclusive).total)}</TableCell>
                      <TableCell>
                        <Tooltip title="Remove"><IconButton aria-label={`Remove ${l.name}`} onClick={() => {
                          targetRef.current[l.productId] = productQuantity(lines, l.productId) - l.quantity;
                          setLines((all) => all.filter((x) => x.key !== l.key));
                        }}><DeleteOutlineIcon /></IconButton></Tooltip>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          </Stack>
        </Grid>

        <Grid size={{ xs: 12, lg: 4 }}>
          <Stack spacing={2}>
            <Card variant="outlined">
              <CardContent>
                <Stack spacing={1.5}>
                  <CustomerPicker inputRef={customerRef} value={customer} onChange={(c) => setCustomer(c ? { id: c.id, name: c.name } : null)} />
                  {account.data && (
                    <Typography variant="caption" color="text.secondary">
                      Owes {formatMoney(account.data.balance)} · credit available {formatMoney(account.data.available)}
                    </Typography>
                  )}
                  {!customer && (
                    <Stack direction="row" spacing={1}>
                      <TextField size="small" label="Walk-in name" value={walkInName} onChange={(e) => setWalkInName(e.target.value)} fullWidth />
                      <TextField size="small" label="Mobile" value={walkInMobile} onChange={(e) => setWalkInMobile(e.target.value.replace(/\D/g, '').slice(0, 10))} fullWidth />
                    </Stack>
                  )}
                  {rxNeeded && (
                    <FormControlLabel control={<Checkbox checked={rxConfirmed} onChange={(e) => setRxConfirmed(e.target.checked)} />}
                      label="Prescription seen for the Rx items" />
                  )}
                </Stack>
              </CardContent>
            </Card>

            <Card variant="outlined">
              <CardContent>
                <Stack spacing={0.5}>
                  <Row label={`Items (${totals.items})`} value={formatMoney(totals.gross)} />
                  {totals.discount > 0 && <Row label="Discount" value={`- ${formatMoney(totals.discount)}`} />}
                  <Row label="Taxable" value={formatMoney(totals.taxable)} />
                  <Row label={`GST${inclusive ? ' (included)' : ''}`} value={formatMoney(totals.gst)} />
                  {totals.roundOff !== 0 && <Row label="Round off" value={formatMoney(totals.roundOff)} />}
                  <Divider sx={{ my: 1 }} />
                  <Stack direction="row" justifyContent="space-between">
                    <Typography variant="h6">To pay</Typography>
                    <Typography variant="h5" fontWeight={700} aria-label="Bill total">{formatMoney(totals.net)}</Typography>
                  </Stack>
                </Stack>
              </CardContent>
            </Card>

            <Card variant="outlined">
              <CardContent>
                <Stack spacing={1}>
                  <Typography variant="subtitle2">Payment</Typography>
                  {tenders.map((t, i) => (
                    <Stack key={t.key} direction="row" spacing={1} alignItems="flex-start">
                      <TextField select size="small" label="Mode" value={t.mode} sx={{ minWidth: 110 }}
                        onChange={(e) => setTenders((all) => all.map((x) => (x.key === t.key ? { ...x, mode: e.target.value as Tender } : x)))}>
                        {tenderModes.map((m) => <MenuItem key={m} value={m}>{TENDER_LABEL[m]}</MenuItem>)}
                      </TextField>
                      <TextField size="small" value={t.amount} inputRef={i === 0 ? tenderRef : undefined}
                        slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Payment amount ${i + 1}` } }}
                        onChange={(e) => setTenders((all) => all.map((x) => (x.key === t.key ? { ...x, amount: e.target.value.replace(/[^0-9.]/g, '') } : x)))} />
                      {t.mode !== 'CASH' && t.mode !== 'CREDIT' && (
                        <TextField size="small" placeholder="Ref" value={t.reference} slotProps={{ htmlInput: { 'aria-label': `Payment reference ${i + 1}` } }}
                          onChange={(e) => setTenders((all) => all.map((x) => (x.key === t.key ? { ...x, reference: e.target.value } : x)))} />
                      )}
                      {tenders.length > 1 && (
                        <IconButton size="small" aria-label={`Remove payment ${i + 1}`} onClick={() => setTenders((all) => all.filter((x) => x.key !== t.key))}><DeleteOutlineIcon fontSize="small" /></IconButton>
                      )}
                    </Stack>
                  ))}
                  <Stack direction="row" spacing={1}>
                    <Button size="small" startIcon={<AddIcon />} disabled={balance.remaining <= 0}
                      onClick={() => setTenders((all) => [...all, newTender(tenderModes.find((m) => !all.some((x) => x.mode === m)) ?? 'CASH', String(balance.remaining))])}>
                      Split payment
                    </Button>
                  </Stack>
                  {balance.remaining !== 0 && lines.length > 0 && (
                    <Typography variant="body2" color={balance.remaining > 0 ? 'warning.main' : 'error.main'}>
                      {balance.remaining > 0 ? `${formatMoney(balance.remaining)} still to pay` : `${formatMoney(-balance.remaining)} more than the bill`}
                    </Typography>
                  )}
                  {cash > 0 && (
                    <Stack direction="row" spacing={1} alignItems="center">
                      <TextField size="small" label="Cash received" value={cashReceived}
                        onChange={(e) => setCashReceived(e.target.value.replace(/[^0-9.]/g, ''))} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
                      {change > 0 && <Typography variant="subtitle1" fontWeight={700} aria-label="Change">Change {formatMoney(change)}</Typography>}
                    </Stack>
                  )}
                </Stack>
              </CardContent>
            </Card>

            {problems.length > 0 && <Alert severity="warning">{problems.map((p) => <div key={p}>{p}</div>)}</Alert>}
            {save.error && <Alert severity="error">{errorMessage(save.error)}</Alert>}
            <Stack direction="row" spacing={1}>
              <Button fullWidth size="large" variant="contained" disabled={save.isPending || lines.length === 0} onClick={submit}>
                Save bill (F10)
              </Button>
              <Button size="large" color="inherit" disabled={save.isPending || lines.length === 0} onClick={reset}>Clear</Button>
            </Stack>
          </Stack>
        </Grid>
      </Grid>
      {done && <DoneDialog invoice={done} change={change} onNew={reset}
        onPrint={() => window.open(`/sales/invoices/${done.id}/print`, '_blank', 'noopener')} onOpen={() => navigate(`/sales/invoices/${done.id}`)} />}
    </>
  );
}

function Row({ label, value }: { label: string; value: string }) {
  return (
    <Stack direction="row" justifyContent="space-between">
      <Typography variant="body2" color="text.secondary">{label}</Typography>
      <Typography variant="body2">{value}</Typography>
    </Stack>
  );
}

/** Search box with suggestions; Enter adds the highlighted (or exactly scanned) product. */
function ProductFinder({ inputRef, onPick }: { inputRef: React.RefObject<HTMLInputElement | null>; onPick: (p: PosProduct) => void }) {
  const ctx = useBusinessContext();
  const [text, setText] = useState('');
  const [active, setActive] = useState(0);
  const q = useDebouncedValue(text.trim(), 200);
  const results = useQuery({
    queryKey: ['pos-products', ctx.contextKey, q],
    queryFn: () => posApi.products(q),
    enabled: q.length > 0,
    placeholderData: keepPreviousData,
  });
  const items = q ? results.data ?? [] : [];
  useEffect(() => { inputRef.current?.focus(); }, [inputRef]);
  useEffect(() => { setActive(0); }, [q]);
  const pick = (p: PosProduct) => { onPick(p); setText(''); };
  const onEnter = async () => {
    const term = text.trim();
    if (!term) return;
    // A scanner types fast and presses Enter before the debounced search runs: look it up now.
    const list = term === q && results.data ? results.data : await posApi.products(term);
    const chosen = list[term === q ? active : 0];
    if (chosen) pick(chosen);
  };
  return (
    <Box sx={{ position: 'relative' }}>
      <TextField fullWidth inputRef={inputRef} value={text} placeholder="Scan barcode or type medicine name (F2)"
        slotProps={{ htmlInput: { 'aria-label': 'Search medicine' } }}
        onChange={(e) => setText(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown') { e.preventDefault(); setActive((a) => Math.min(a + 1, items.length - 1)); }
          else if (e.key === 'ArrowUp') { e.preventDefault(); setActive((a) => Math.max(a - 1, 0)); }
          else if (e.key === 'Enter' && !e.ctrlKey) { e.preventDefault(); void onEnter(); }
          else if (e.key === 'Escape') setText('');
        }} />
      {items.length > 0 && (
        <Paper elevation={6} sx={{ position: 'absolute', zIndex: 10, left: 0, right: 0, mt: 0.5, maxHeight: 360, overflow: 'auto' }}>
          <List dense role="listbox" aria-label="Suggestions">
            {items.map((p, i) => (
              <ListItemButton key={p.id} selected={i === active} onMouseDown={(e) => { e.preventDefault(); pick(p); }} role="option" aria-selected={i === active}>
                <ListItemText
                  primary={<Stack direction="row" spacing={1} alignItems="center">
                    <span>{p.name}{p.strength ? ` ${p.strength}` : ''}</span>
                    {p.prescriptionRequired && <Chip size="small" color="warning" label="Rx" />}
                    {!p.sellable && <Chip size="small" label="Not sold here" />}
                  </Stack>}
                  secondary={`${p.code} · MRP ${formatMoney(p.mrp)} · ${p.stock > 0 ? `${p.stock} ${p.packUnitCode} in stock${p.nearestExpiry ? ` · exp ${formatDate(p.nearestExpiry, 'MMM YYYY')}` : ''}` : 'Out of stock'}`} />
                <Typography variant="subtitle2">{formatMoney(p.price)}</Typography>
              </ListItemButton>
            ))}
          </List>
        </Paper>
      )}
    </Box>
  );
}

function BatchChip({ line, canChange, onChange }: {
  line: CartLine; canChange: boolean; onChange: (b: { batchId: string; batchNo: string; expiryDate: string; mrp: number; price: number; available: number }) => void;
}) {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const batches = useQuery({ queryKey: ['batches', 'sale', line.productId], queryFn: () => posApi.batches(line.productId), enabled: !!anchor });
  const label = `${line.batchNo} · ${formatDate(line.expiryDate, 'MMM YY')}`;
  if (!canChange) return <Chip size="small" variant="outlined" label={label} />;
  return (
    <>
      <Chip size="small" variant="outlined" label={label} onClick={(e) => setAnchor(e.currentTarget)} aria-label={`Change batch of ${line.name}`} />
      <Menu anchorEl={anchor} open={!!anchor} onClose={() => setAnchor(null)}>
        {(batches.data ?? []).map((b) => (
          <MenuItem key={b.batchId} selected={b.batchId === line.batchId} onClick={() => { onChange(b); setAnchor(null); }}>
            {b.batchNo} · exp {formatDate(b.expiryDate, 'MMM YYYY')} · {b.available} in stock · {formatMoney(b.price)}{b.fefoFirst ? ' · first to expire' : ''}
          </MenuItem>
        ))}
      </Menu>
    </>
  );
}

function CustomerPicker({ value, onChange, inputRef }: {
  value: { id: string; name: string } | null; onChange: (c: Customer | null) => void; inputRef: React.RefObject<HTMLInputElement | null>;
}) {
  const ctx = useBusinessContext();
  const [input, setInput] = useState('');
  const q = useDebouncedValue(input, 250);
  const options = useQuery({
    queryKey: ['customer-search', ctx.selection?.organizationId, q],
    queryFn: () => customerApi.list({ q: q || undefined, status: 'ACTIVE', page: 0, size: 15 }),
    enabled: ctx.ready && q.length > 0,
    placeholderData: keepPreviousData,
  });
  const items = options.data?.items ?? [];
  const selected = value ? (items.find((c) => c.id === value.id) ?? ({ id: value.id, name: value.name } as Customer)) : null;
  return (
    <Autocomplete<Customer>
      options={items} value={selected} onChange={(_, c) => onChange(c)} inputValue={input}
      onInputChange={(_, v, reason) => { if (reason !== 'reset') setInput(v); }}
      getOptionLabel={(c) => c.name} isOptionEqualToValue={(a, b) => a.id === b.id} filterOptions={(x) => x}
      noOptionsText={q ? 'No customer found' : 'Type a name or mobile'}
      renderOption={(props, c) => <li {...props} key={c.id}>{c.name}{c.mobile ? ` · ${c.mobile}` : ''}</li>}
      renderInput={(params) => <TextField {...params} inputRef={inputRef} size="small" label="Customer (F4)" placeholder="Walk-in if empty" />}
    />
  );
}

function DoneDialog({ invoice, change, onNew, onPrint, onOpen }: {
  invoice: SalesInvoice; change: number; onNew: () => void; onPrint: () => void; onOpen: () => void;
}) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'n' || e.key === 'N' || e.key === 'Escape') { e.preventDefault(); onNew(); }
      if (e.key === 'p' || e.key === 'P') { e.preventDefault(); onPrint(); }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onNew, onPrint]);
  return (
    <Dialog open onClose={onNew} maxWidth="xs" fullWidth>
      <DialogTitle>Bill {invoice.invoiceNo} saved</DialogTitle>
      <DialogContent>
        <Typography variant="h4" fontWeight={700}>{formatMoney(invoice.netAmount)}</Typography>
        {change > 0 && <Typography variant="h6" color="success.main">Give change {formatMoney(change)}</Typography>}
        <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
          {invoice.payments.map((p) => `${TENDER_LABEL[p.mode]} ${formatMoney(p.amount)}`).join(' · ')}
        </Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={onOpen}>Open</Button>
        <Button onClick={onPrint}>Print (P)</Button>
        <Button variant="contained" onClick={onNew} autoFocus>New bill (N)</Button>
      </DialogActions>
    </Dialog>
  );
}
