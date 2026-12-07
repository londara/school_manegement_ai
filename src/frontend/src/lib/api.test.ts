// req: API §2.3 (Problem Details), API §3 (CSRF, refresh), ERR-04
import { describe, expect, it, vi } from "vitest";
import { json } from "@/test/render";
import { api, ApiError, newIdempotencyKey, setApiLocale } from "./api";

function mockFetch(...responses: Response[]) {
  const fn = vi.fn<typeof fetch>();
  responses.forEach((r) => fn.mockResolvedValueOnce(r));
  vi.stubGlobal("fetch", fn);
  return fn;
}

const headersOf = (fn: ReturnType<typeof mockFetch>, call: number) =>
  (fn.mock.calls[call][1]?.headers ?? {}) as Record<string, string>;

describe("api()", () => {
  it("sends the language and builds the query, skipping empty values", async () => {
    setApiLocale("en");
    const fetch = mockFetch(json(200, { ok: true }));
    await expect(api("/api/v1/schools", { query: { q: "abc", districtId: undefined, isActive: false, x: "" } }))
      .resolves.toEqual({ ok: true });
    expect(fetch.mock.calls[0][0]).toBe("/api/v1/schools?q=abc&isActive=false");
    expect(headersOf(fetch, 0)["Accept-Language"]).toBe("en");
    expect(fetch.mock.calls[0][1]?.credentials).toBe("same-origin");
    setApiLocale("km");
  });

  it("adds the CSRF header from the cookie on changes, plus the idempotency key", async () => {
    document.cookie = "XSRF-TOKEN=tok%2B1; path=/";
    const fetch = mockFetch(json(201, { id: "1" }));
    await api("/api/v1/schools", { method: "POST", body: { a: 1 }, idempotencyKey: "k-1" });
    const h = headersOf(fetch, 0);
    expect(h["X-XSRF-TOKEN"]).toBe("tok+1");
    expect(h["Idempotency-Key"]).toBe("k-1");
    expect(h["Content-Type"]).toBe("application/json");
    expect(fetch.mock.calls[0][1]?.body).toBe('{"a":1}');
  });

  it("fetches a CSRF token first when there is no cookie", async () => {
    const fetch = mockFetch(json(200, { headerName: "X-XSRF-TOKEN", token: "fresh" }), new Response(null, { status: 204 }));
    await expect(api("/api/v1/auth/logout", { method: "POST" })).resolves.toBeUndefined();
    expect(fetch.mock.calls[0][0]).toBe("/api/v1/auth/csrf");
    expect(headersOf(fetch, 1)["X-XSRF-TOKEN"]).toBe("fresh");
  });

  it("sends raw text with its content type", async () => {
    document.cookie = "XSRF-TOKEN=t; path=/";
    const fetch = mockFetch(json(200, { districts: 1, communes: 2 }));
    await api("/api/v1/locations/import", { method: "POST", text: "a,b", contentType: "text/csv" });
    expect(headersOf(fetch, 0)["Content-Type"]).toBe("text/csv");
    expect(fetch.mock.calls[0][1]?.body).toBe("a,b");
  });

  it("turns Problem Details into ApiError with code, request ID and field problems", async () => {
    mockFetch(json(422, {
      code: "VALIDATION_FAILED", detail: "Check the fields", requestId: "req-9",
      errors: [{ field: "nameKh", code: "REQUIRED", message: "Required" }],
    }));
    const error = (await api("/api/v1/schools").catch((e: unknown) => e)) as ApiError;
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 422, code: "VALIDATION_FAILED", message: "Check the fields", requestId: "req-9" });
    expect(error.errors).toHaveLength(1);
  });

  it("uses a fallback code when the body is not JSON", async () => {
    mockFetch(new Response("oops", { status: 502, statusText: "Bad Gateway" }));
    await expect(api("/x")).rejects.toMatchObject({ code: "INTERNAL_ERROR", status: 502 });
    mockFetch(new Response("no", { status: 400, statusText: "Bad Request" }));
    await expect(api("/x")).rejects.toMatchObject({ code: "INVALID_REQUEST" });
  });

  it("refreshes once on TOKEN_EXPIRED and retries the request", async () => {
    document.cookie = "XSRF-TOKEN=t; path=/";
    const fetch = mockFetch(
      json(401, { code: "TOKEN_EXPIRED", detail: "expired" }),
      json(200, { id: "me" }), // refresh
      json(200, { id: "me" }), // retry
    );
    await expect(api("/api/v1/me")).resolves.toEqual({ id: "me" });
    expect(fetch.mock.calls[1][0]).toBe("/api/v1/auth/refresh");
    expect(fetch).toHaveBeenCalledTimes(3);
  });

  it("reports UNAUTHENTICATED when the refresh fails", async () => {
    document.cookie = "XSRF-TOKEN=t; path=/";
    mockFetch(json(401, { code: "TOKEN_EXPIRED", detail: "expired" }), json(401, { code: "SESSION_REVOKED" }));
    await expect(api("/api/v1/me")).rejects.toMatchObject({ code: "UNAUTHENTICATED", status: 401 });
  });

  it("makes a new idempotency key each time", () => {
    expect(newIdempotencyKey()).not.toBe(newIdempotencyKey());
  });
});
