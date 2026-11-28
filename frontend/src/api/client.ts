import axios, { AxiosError, type AxiosRequestConfig } from 'axios';
import type { ApiEnvelope, ApiErrorBody } from '@/types/api';

/**
 * HTTP client. Authentication relies solely on the HTTP-only session cookie set by the
 * backend. Nothing auth-related is kept in localStorage/sessionStorage.
 */
export const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? '/api/v1',
  withCredentials: true,
  headers: { 'Content-Type': 'application/json' },
});

/** Business context requested by the UI. The backend validates it against the database. */
export interface RequestedContext {
  organizationId?: string | null;
  companyId?: string | null;
  storeId?: string | null;
}

let currentContext: RequestedContext = {};
let unauthorizedHandler: (() => void) | null = null;

export function setRequestedContext(ctx: RequestedContext) {
  currentContext = ctx;
}

export function onUnauthorized(handler: () => void) {
  unauthorizedHandler = handler;
}

http.interceptors.request.use((config) => {
  const { organizationId, companyId, storeId } = currentContext;
  if (organizationId && !config.headers.has('X-Organization-Id')) config.headers.set('X-Organization-Id', organizationId);
  if (storeId && !config.headers.has('X-Store-Id')) config.headers.set('X-Store-Id', storeId);
  else if (companyId && !config.headers.has('X-Company-Id')) config.headers.set('X-Company-Id', companyId);
  return config;
});

/** Error carrying the backend's error code and field errors. */
export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
    public readonly fieldErrors: { field: string; message: string }[] = [],
    public readonly requestId?: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

http.interceptors.response.use(
  (response) => response,
  (error: AxiosError<ApiEnvelope<unknown>>) => {
    const status = error.response?.status ?? 0;
    const body: ApiErrorBody | undefined = error.response?.data?.error;
    const url = error.config?.url ?? '';
    if (status === 401 && unauthorizedHandler && !url.includes('/auth/login') && !url.includes('/auth/me')) {
      unauthorizedHandler();
    }
    if (body) {
      return Promise.reject(new ApiError(status, body.code, body.message, body.fieldErrors ?? [], body.requestId));
    }
    const message = status === 0 ? 'Cannot reach the server. Check your connection.' : `Request failed (${status})`;
    return Promise.reject(new ApiError(status, status === 0 ? 'NETWORK_ERROR' : 'HTTP_ERROR', message));
  },
);

async function unwrap<T>(promise: Promise<{ data: ApiEnvelope<T> }>): Promise<T> {
  const response = await promise;
  return response.data.data as T;
}

export const api = {
  get: <T>(url: string, config?: AxiosRequestConfig) => unwrap<T>(http.get(url, config)),
  post: <T>(url: string, body?: unknown, config?: AxiosRequestConfig) => unwrap<T>(http.post(url, body, config)),
  put: <T>(url: string, body?: unknown, config?: AxiosRequestConfig) => unwrap<T>(http.put(url, body, config)),
  delete: <T>(url: string, config?: AxiosRequestConfig) => unwrap<T>(http.delete(url, config)),
};

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) return error.message;
  if (error instanceof Error) return error.message;
  return 'Something went wrong';
}
