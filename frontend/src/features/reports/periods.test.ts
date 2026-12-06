import dayjs from 'dayjs';
import { describe, expect, it } from 'vitest';
import { initialParams, presetOf, presetRange } from './periods';
import { fileNameFrom } from '@/api/reports';

const today = dayjs('2026-12-03'); // a Thursday

describe('period presets', () => {
  it('computes the ranges', () => {
    expect(presetRange('TODAY', today)).toEqual({ from: '2026-12-03', to: '2026-12-03' });
    expect(presetRange('YESTERDAY', today)).toEqual({ from: '2026-12-02', to: '2026-12-02' });
    expect(presetRange('THIS_WEEK', today)).toEqual({ from: '2026-11-30', to: '2026-12-03' });
    expect(presetRange('THIS_MONTH', today)).toEqual({ from: '2026-12-01', to: '2026-12-03' });
    expect(presetRange('LAST_MONTH', today)).toEqual({ from: '2026-11-01', to: '2026-11-30' });
    expect(presetRange('THIS_FY', today)).toEqual({ from: '2026-04-01', to: '2026-12-03' });
    expect(presetRange('THIS_FY', dayjs('2027-02-10'))).toEqual({ from: '2026-04-01', to: '2027-02-10' });
    expect(presetRange('CUSTOM', today)).toBeNull();
  });

  it('recognises a preset from a range', () => {
    expect(presetOf('2026-11-01', '2026-11-30', today)).toBe('LAST_MONTH');
    expect(presetOf('2026-11-05', '2026-11-30', today)).toBe('CUSTOM');
  });

  it('starts from the defaults and lets the URL override them', () => {
    const params = [
      { key: 'from', type: 'DATE_RANGE', defaultValue: 'THIS_MONTH' },
      { key: 'storeId', type: 'STORE', defaultValue: null },
      { key: 'groupBy', type: 'SELECT', defaultValue: 'PRODUCT' },
    ];
    expect(initialParams(params, {}, today)).toEqual({ from: '2026-12-01', to: '2026-12-03', groupBy: 'PRODUCT' });
    expect(initialParams(params, { from: '2026-10-01', to: '2026-10-31', groupBy: 'CASHIER' }, today))
      .toEqual({ from: '2026-10-01', to: '2026-10-31', groupBy: 'CASHIER' });
  });
});

describe('download names', () => {
  it('reads Content-Disposition', () => {
    expect(fileNameFrom("attachment; filename=\"x.csv\"; filename*=UTF-8''sales-register_2026.xlsx", 'f')).toBe('sales-register_2026.xlsx');
    expect(fileNameFrom('attachment; filename="report.pdf"', 'f')).toBe('report.pdf');
    expect(fileNameFrom(undefined, 'fallback.csv')).toBe('fallback.csv');
  });
});
