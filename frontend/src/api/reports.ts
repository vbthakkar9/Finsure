import { api, ApiError, http } from './client';
import type { BusinessDashboard, ExportFormat, ExportJob, ReportInfo, ReportPage } from '@/types/reports';

export type ExportOutcome = { kind: 'file'; fileName: string } | { kind: 'job'; job: ExportJob };

/** Reads the file name from a Content-Disposition header (RFC 5987 first, then plain). */
export function fileNameFrom(disposition: string | undefined, fallback: string): string {
  if (!disposition) return fallback;
  const star = /filename\*=UTF-8''([^;]+)/i.exec(disposition);
  if (star) return decodeURIComponent(star[1]);
  const plain = /filename="?([^";]+)"?/i.exec(disposition);
  return plain ? plain[1] : fallback;
}

/** Saves a blob through a temporary link. */
export function saveBlob(blob: Blob, fileName: string) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = fileName;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export async function errorFromBlob(status: number, data: unknown): Promise<ApiError> {
  try {
    const text = data instanceof Blob ? await data.text() : JSON.stringify(data);
    const body = JSON.parse(text);
    if (body?.error) return new ApiError(status, body.error.code, body.error.message, body.error.fieldErrors ?? []);
  } catch {
    // fall through
  }
  return new ApiError(status, 'HTTP_ERROR', `Request failed (${status})`);
}

export const reportApi = {
  catalogue: () => api.get<ReportInfo[]>('/reports'),
  run: (code: string, params: Record<string, string>, page = 0, size = 50) =>
    api.post<ReportPage>(`/reports/${code}/run`, { params, page, size }),

  /** Downloads small reports at once; large ones come back as a background job. */
  export: async (code: string, params: Record<string, string>, format: ExportFormat): Promise<ExportOutcome> => {
    const res = await http.post(`/reports/${code}/export`, { params, format }, { responseType: 'blob', validateStatus: () => true });
    if (res.status === 200) {
      const fileName = fileNameFrom(res.headers['content-disposition'], `${code.toLowerCase()}.${format.toLowerCase()}`);
      saveBlob(res.data as Blob, fileName);
      return { kind: 'file', fileName };
    }
    if (res.status === 202) {
      const body = JSON.parse(await (res.data as Blob).text());
      return { kind: 'job', job: body.data as ExportJob };
    }
    throw await errorFromBlob(res.status, res.data);
  },

  jobs: () => api.get<ExportJob[]>('/export-jobs'),
  cancel: (id: string) => api.post<ExportJob>(`/export-jobs/${id}/cancel`, {}),
  download: async (job: ExportJob) => {
    const res = await http.get(`/export-jobs/${job.id}/download`, { responseType: 'blob', validateStatus: () => true });
    if (res.status !== 200) throw await errorFromBlob(res.status, res.data);
    saveBlob(res.data as Blob, fileNameFrom(res.headers['content-disposition'], job.fileName ?? 'export'));
  },
};

export const businessDashboardApi = {
  get: (storeId?: string) => api.get<BusinessDashboard>('/dashboard/business', { params: { storeId } }),
};
