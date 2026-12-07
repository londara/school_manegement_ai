import { vi } from "vitest";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render } from "@testing-library/react";
import { NextIntlClientProvider } from "next-intl";
import type { ReactElement } from "react";
import { Toaster } from "@/components/ui/sonner";
import { TooltipProvider } from "@/components/ui/tooltip";
import { MESSAGES } from "@/messages";

/** Renders like the real Providers: real messages, tooltips, toasts and a fresh query client (no retries). */
export function renderWithProviders(ui: ReactElement, locale: "km" | "en" = "en") {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  const result = render(
    <QueryClientProvider client={client}>
      <NextIntlClientProvider locale={locale} messages={MESSAGES[locale]} timeZone="Asia/Phnom_Penh">
        <TooltipProvider>
          {ui}
          <Toaster />
        </TooltipProvider>
      </NextIntlClientProvider>
    </QueryClientProvider>,
  );
  return { ...result, client };
}

/** A fetch Response with a JSON body. */
export function json(status: number, body: unknown, headers: Record<string, string> = {}) {
  return new Response(status === 204 ? null : JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", ...headers },
  });
}

type Route = [method: string, path: string | RegExp, respond: (body: unknown) => Response];

/**
 * A fetch stub that answers by method + path; unknown calls fail the test loudly.
 * Returns the mock so tests can inspect calls.
 */
export function routeFetch(routes: Route[]) {
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const path = url.split("?")[0];
    const method = init?.method ?? "GET";
    const body = typeof init?.body === "string" && init.body.startsWith("{") ? JSON.parse(init.body) : init?.body;
    const hit = routes.find(([m, p]) => m === method && (typeof p === "string" ? p === path : p.test(path)));
    if (!hit) throw new Error(`unexpected fetch ${method} ${url}`);
    return hit[2](body);
  });
  vi.stubGlobal("fetch", fn);
  return fn;
}
