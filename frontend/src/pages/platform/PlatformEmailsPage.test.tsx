import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { platformApi } from '@/api/endpoints';
import { PlatformEmailsPage } from './PlatformEmailsPage';
import type { EmailRow } from '@/types/api';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
    platformApi: { ...actual.platformApi, emailStatus: vi.fn(), emails: vi.fn(), resendEmail: vi.fn(), cancelEmail: vi.fn(), testEmail: vi.fn() },
  };
});

const failed: EmailRow = {
  id: 'e1', recipient: 'owner@gupta.in', subject: 'Your Finsure account', status: 'FAILED', attempts: 6,
  lastError: '535 Authentication failed', nextAttemptAt: '2026-12-06T10:00:00Z', createdAt: '2026-12-06T09:00:00Z', sentAt: null,
};

describe('PlatformEmailsPage', () => {
  beforeEach(() => {
    vi.mocked(platformApi.emailStatus).mockResolvedValue({
      transport: 'log', host: null, from: null, maxAttempts: 6, retentionDays: 30, counts: { FAILED: 1, SENT: 4 },
    });
    vi.mocked(platformApi.emails).mockResolvedValue({ items: [failed], page: 0, size: 25, totalItems: 1, totalPages: 1 });
    vi.mocked(platformApi.resendEmail).mockResolvedValue({ ...failed, status: 'PENDING', attempts: 0 });
    vi.mocked(platformApi.testEmail).mockResolvedValue({ sent: false, error: 'Connection refused' });
  });

  it('warns when emails only go to the log and lists failures', async () => {
    renderWithProviders(<PlatformEmailsPage />);
    expect(await screen.findByText(/Emails are not delivered/)).toBeInTheDocument();
    expect(await screen.findByText('owner@gupta.in')).toBeInTheDocument();
    expect(screen.getAllByText('535 Authentication failed').length).toBeGreaterThan(0);
    expect(screen.getByText('Failed: 1')).toBeInTheDocument();
  });

  it('sends a failed email again', async () => {
    renderWithProviders(<PlatformEmailsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Send again' }));
    await waitFor(() => expect(platformApi.resendEmail).toHaveBeenCalledWith('e1', expect.anything()));
    expect(await screen.findByText(/queued again/)).toBeInTheDocument();
  });

  it('shows the result of a test email', async () => {
    renderWithProviders(<PlatformEmailsPage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Send test email' }));
    const dialog = await screen.findByRole('dialog');
    const send = within(dialog).getByRole('button', { name: 'Send' });
    expect(send).toBeDisabled();
    await userEvent.type(within(dialog).getByLabelText(/Send to/), 'admin@finsure.in');
    await userEvent.click(send);
    expect(await within(dialog).findByText(/Sending failed: Connection refused/)).toBeInTheDocument();
    expect(platformApi.testEmail).toHaveBeenCalledWith('admin@finsure.in');
  });
});
