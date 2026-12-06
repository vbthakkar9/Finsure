import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { signedIn } from '@/test/signedIn';
import { businessDashboardApi, reportApi } from '@/api/reports';
import { ReportRunPage } from './ReportPages';
import { BusinessOverview } from '@/features/reports/BusinessOverview';
import type { BusinessDashboard, ReportInfo } from '@/types/reports';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return { ...actual, authApi: { ...actual.authApi, me: vi.fn() }, meApi: { ...actual.meApi, context: vi.fn(), permissions: vi.fn() } };
});
vi.mock('@/api/reports', async (orig) => {
  const actual = await orig<typeof import('@/api/reports')>();
  return {
    ...actual,
    reportApi: { ...actual.reportApi, catalogue: vi.fn(), run: vi.fn(), export: vi.fn() },
    businessDashboardApi: { get: vi.fn() },
  };
});

const summary: ReportInfo = {
  code: 'SALES_SUMMARY', title: 'Sales summary', description: 'Per day', area: 'SALES', canExport: true,
  parameters: [
    { key: 'from', label: 'Period', type: 'DATE_RANGE', required: true, options: [], defaultValue: 'THIS_MONTH' },
    { key: 'storeId', label: 'Store', type: 'STORE', required: false, options: [], defaultValue: null },
    { key: 'unit', label: 'Show by', type: 'SELECT', required: true, options: [{ value: 'DAY', label: 'Day' }, { value: 'MONTH', label: 'Month' }], defaultValue: 'DAY' },
  ],
};

describe('ReportRunPage', () => {
  beforeEach(() => {
    signedIn(['SALES_VIEW', 'REPORT_EXPORT']);
    vi.mocked(reportApi.catalogue).mockResolvedValue([summary]);
    vi.mocked(reportApi.run).mockResolvedValue({
      columns: [{ key: 'period', label: 'Date', type: 'DATE', total: false }, { key: 'bills', label: 'Bills', type: 'NUMBER', total: true },
        { key: 'net', label: 'Net sales', type: 'MONEY', total: true }],
      rows: [{ period: '2026-12-01', bills: 2, net: 135 }, { period: '2026-12-02', bills: 1, net: 45 }],
      totals: { bills: 3, net: 180 }, totalRows: 2, page: 0, size: 50,
    });
    vi.mocked(reportApi.export).mockReset();
  });

  function renderPage() {
    return renderWithProviders(<Routes><Route path="/reports/:code" element={<ReportRunPage />} /></Routes>,
      { route: '/reports/SALES_SUMMARY?unit=MONTH' });
  }

  it('runs with the URL parameters and shows totals', async () => {
    renderPage();
    expect(await screen.findByText('₹135.00')).toBeInTheDocument();
    expect(screen.getByText('Total')).toBeInTheDocument();
    expect(screen.getByText('₹180.00')).toBeInTheDocument();
    expect(reportApi.run).toHaveBeenCalledWith('SALES_SUMMARY', expect.objectContaining({ unit: 'MONTH' }), 0, 50);
    expect(screen.getByLabelText('Show by')).toHaveTextContent('Month');
  });

  it('queues large exports and points to My exports', async () => {
    vi.mocked(reportApi.export).mockResolvedValue({ kind: 'job', job: { id: 'j1', rowCount: 12000 } as never });
    renderPage();
    await screen.findByText('₹135.00');
    await userEvent.click(screen.getByRole('button', { name: 'Excel' }));
    await waitFor(() => expect(reportApi.export).toHaveBeenCalledWith('SALES_SUMMARY', expect.objectContaining({ unit: 'MONTH' }), 'XLSX'));
    expect(await screen.findByText(/Preparing 12,000 rows in the background/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'My exports' })).toBeInTheDocument();
  });
});

describe('BusinessOverview', () => {
  const base: BusinessDashboard = {
    today: '2026-12-03', consolidated: false, storeCount: 1,
    sales: { todayNet: 135, todayBills: 2, todayReturns: 0, monthNet: 1350, monthBills: 20, monthAverageBill: 67.5, monthReturns: 45,
      monthMargin: null, monthMarginPercent: null, last30: 1350, previous30: 1000, trend: [{ date: '2026-12-03', net: 135 }],
      paymentModes: [{ label: 'CASH', amount: 1350, count: 20 }], topProducts: [] },
    stock: { value: null, nearExpiryBatches: 3, nearExpiryMrpValue: 300, expiredBatches: 0, expiredMrpValue: 0, lowStock: 2,
      deadStock: 1, alertDays: 90, deadStockDays: 90 },
    receivables: { outstanding: 90, overdue: 0, dueThisWeek: 90, parties: 1 },
    payables: null,
    pending: { stockApprovals: 0, purchaseApprovals: 0, myDrafts: 0, reorder: 2 },
    stores: [],
  };

  beforeEach(() => signedIn(['DASHBOARD_VIEW', 'SALES_VIEW']));

  it('shows only the sections the user may see', async () => {
    vi.mocked(businessDashboardApi.get).mockResolvedValue(base);
    renderWithProviders(<BusinessOverview />);
    expect(await screen.findByText('Sales today')).toBeInTheDocument();
    expect(screen.getByText('₹135.00')).toBeInTheDocument();
    expect(screen.getByText('+35% vs previous 30 days')).toBeInTheDocument();
    expect(screen.queryByText('Margin this month')).not.toBeInTheDocument();
    expect(screen.queryByText('Stock value (cost)')).not.toBeInTheDocument();
    expect(screen.queryByText('You owe suppliers')).not.toBeInTheDocument();
    expect(screen.getByText('Customers owe')).toBeInTheDocument();
    expect(screen.getByText('Products to reorder')).toBeInTheDocument();
  });
});
