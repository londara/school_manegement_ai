// req: API §2.3 (RFC 9457 errors), API §3 (cookies + CSRF), ADR-006 #5, ERR-04 (decide by code, not text)
import type { Locale } from "./khmer";

/** One field problem from {@code errors[]}. */
export type FieldProblem = { field: string; code: string; message: string };

/** Error returned by the API (Problem Details with a catalog {@code code}). */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly requestId?: string;
  readonly errors: FieldProblem[];

  constructor(status: number, code: string, message: string, requestId?: string, errors: FieldProblem[] = []) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.requestId = requestId;
    this.errors = errors;
  }
}

/** Codes after which the user has to log in again. */
export const LOGIN_REQUIRED = new Set(["UNAUTHENTICATED", "SESSION_REVOKED"]);

const UNSAFE = new Set(["POST", "PUT", "PATCH", "DELETE"]);
const CSRF_COOKIE = "XSRF-TOKEN";
const CSRF_HEADER = "X-XSRF-TOKEN";

let currentLocale: Locale = "km";
let refreshing: Promise<boolean> | null = null;

/** Sets the language sent as {@code Accept-Language} (the backend answers errors in it). */
export function setApiLocale(locale: Locale) {
  currentLocale = locale;
}

function readCookie(name: string): string | undefined {
  if (typeof document === "undefined") return undefined;
  const match = document.cookie.split("; ").find((c) => c.startsWith(`${name}=`));
  return match ? decodeURIComponent(match.substring(name.length + 1)) : undefined;
}

async function csrfToken(): Promise<string | undefined> {
  const existing = readCookie(CSRF_COOKIE);
  if (existing) return existing;
  const res = await fetch("/api/v1/auth/csrf", { credentials: "same-origin" });
  if (!res.ok) return undefined;
  const body = (await res.json()) as { token?: string };
  return readCookie(CSRF_COOKIE) ?? body.token;
}

async function toError(res: Response): Promise<ApiError> {
  try {
    const body = (await res.json()) as {
      code?: string;
      detail?: string;
      title?: string;
      requestId?: string;
      errors?: FieldProblem[];
    };
    return new ApiError(res.status, body.code ?? "INTERNAL_ERROR", body.detail ?? body.title ?? res.statusText,
      body.requestId, body.errors ?? []);
  } catch {
    return new ApiError(res.status, res.status >= 500 ? "INTERNAL_ERROR" : "INVALID_REQUEST", res.statusText);
  }
}

/** Refreshes the access token once, shared by all requests waiting on it. */
async function refreshSession(): Promise<boolean> {
  if (!refreshing) {
    refreshing = (async () => {
      const token = await csrfToken();
      const res = await fetch("/api/v1/auth/refresh", {
        method: "POST",
        credentials: "same-origin",
        headers: token ? { [CSRF_HEADER]: token } : {},
      });
      return res.ok;
    })().finally(() => {
      refreshing = null;
    });
  }
  return refreshing;
}

export type RequestOptions = {
  method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  body?: unknown;
  /** Raw body (e.g. CSV) instead of JSON. */
  text?: string;
  /** Multipart body (file upload); the browser sets the content type with its boundary. */
  form?: FormData;
  contentType?: string;
  /** Idempotency-Key for safe retries of creates (API §8). */
  idempotencyKey?: string;
  query?: Record<string, string | number | boolean | undefined | null>;
};

/**
 * Calls the backend API on the same origin. Sends cookies, the CSRF header on changes and the current
 * language. On {@code TOKEN_EXPIRED} it refreshes the session once and retries (API Appendix A.3).
 */
export async function api<T>(path: string, options: RequestOptions = {}, retried = false): Promise<T> {
  const method = options.method ?? "GET";
  const headers: Record<string, string> = { "Accept-Language": currentLocale, Accept: "application/json" };
  let body: BodyInit | undefined;
  if (options.form !== undefined) {
    body = options.form;
  } else if (options.text !== undefined) {
    body = options.text;
    headers["Content-Type"] = options.contentType ?? "text/plain";
  } else if (options.body !== undefined) {
    body = JSON.stringify(options.body);
    headers["Content-Type"] = "application/json";
  }
  if (UNSAFE.has(method)) {
    const token = await csrfToken();
    if (token) headers[CSRF_HEADER] = token;
  }
  if (options.idempotencyKey) headers["Idempotency-Key"] = options.idempotencyKey;

  let url = path;
  if (options.query) {
    const params = new URLSearchParams();
    for (const [k, v] of Object.entries(options.query)) {
      if (v !== undefined && v !== null && v !== "") params.set(k, String(v));
    }
    const qs = params.toString();
    if (qs) url += `?${qs}`;
  }

  const res = await fetch(url, { method, headers, body, credentials: "same-origin" });
  if (res.ok) {
    if (res.status === 204) return undefined as T;
    return (await res.json()) as T;
  }
  const error = await toError(res);
  if (error.code === "TOKEN_EXPIRED" && !retried && (await refreshSession())) {
    return api<T>(path, options, true);
  }
  if (error.code === "TOKEN_EXPIRED") {
    throw new ApiError(401, "UNAUTHENTICATED", error.message, error.requestId);
  }
  throw error;
}

/** New idempotency key for one user action. */
export function newIdempotencyKey(): string {
  return crypto.randomUUID();
}

/** A failure worth trying again with the same key: no answer, a server error, or the first try still running. */
export function retryable(error: unknown): boolean {
  if (!(error instanceof ApiError)) return true;
  return error.status >= 500 || error.code === "REQUEST_IN_PROGRESS";
}

export type RetryOptions = { attempts?: number; pause?: (ms: number) => Promise<unknown> };

const wait = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * Runs a save; on a weak connection tries again (up to {@code attempts} times, waiting 1 s, 2 s, …). The caller
 * sends the same Idempotency-Key each time, so a save that reached the server is never done twice (NFR-USE-03).
 */
export async function withRetry<T>(call: () => Promise<T>, options: RetryOptions = {}): Promise<T> {
  const attempts = options.attempts ?? 4;
  const pause = options.pause ?? wait;
  for (let i = 0; ; i++) {
    try {
      return await call();
    } catch (error) {
      if (!retryable(error) || i >= attempts - 1) throw error;
      await pause(1000 * 2 ** i);
    }
  }
}
