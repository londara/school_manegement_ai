// req: API §2.4 (keyset paging), NFR-PERF (cached reference data)
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import { json } from "@/test/render";
import { nameOf, useDebounced, useDistricts, usePaged } from "./use-reference";

function wrapper() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
  };
}

describe("usePaged", () => {
  it("loads the next page with the cursor until hasMore is false", async () => {
    const fetch = vi.fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(json(200, { items: [{ id: "1" }], page: { limit: 1, nextCursor: "c1", hasMore: true } }))
      .mockResolvedValueOnce(json(200, { items: [{ id: "2" }], page: { limit: 1, nextCursor: null, hasMore: false } }));
    vi.stubGlobal("fetch", fetch);
    const { result } = renderHook(() => usePaged<{ id: string }>("t", "/api/v1/things", { q: "a" }, 1), { wrapper: wrapper() });
    await waitFor(() => expect(result.current.hasNextPage).toBe(true));
    expect(fetch.mock.calls[0][0]).toBe("/api/v1/things?q=a&limit=1");
    await act(() => result.current.fetchNextPage());
    await waitFor(() => expect(result.current.data?.pages).toHaveLength(2));
    expect(fetch.mock.calls[1][0]).toBe("/api/v1/things?q=a&cursor=c1&limit=1");
    expect(result.current.hasNextPage).toBe(false);
  });
});

describe("reference hooks", () => {
  it("does not ask for districts before a province is chosen", () => {
    const fetch = vi.fn();
    vi.stubGlobal("fetch", fetch);
    const { result } = renderHook(() => useDistricts(undefined), { wrapper: wrapper() });
    expect(result.current.fetchStatus).toBe("idle");
    expect(fetch).not.toHaveBeenCalled();
  });

  it("names places in the reader's language", () => {
    expect(nameOf({ nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" }, "km")).toBe("ភ្នំពេញ");
    expect(nameOf({ nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" }, "en")).toBe("Phnom Penh");
    expect(nameOf({ nameKh: "ភ្នំពេញ", nameEn: null }, "en")).toBe("ភ្នំពេញ");
    expect(nameOf(undefined, "en")).toBe("");
  });
});

describe("useDebounced", () => {
  it("updates only after the user stops typing", () => {
    vi.useFakeTimers();
    const { result, rerender } = renderHook(({ v }) => useDebounced(v, 300), { initialProps: { v: "a" } });
    rerender({ v: "ab" });
    expect(result.current).toBe("a");
    act(() => vi.advanceTimersByTime(300));
    expect(result.current).toBe("ab");
    vi.useRealTimers();
  });
});
