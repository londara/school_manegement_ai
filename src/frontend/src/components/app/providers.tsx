// req: S1-T02, NFR-USE-01, NFR-USE-04, API Appendix A.3 (login-required codes)
"use client";

import { MutationCache, QueryCache, QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NextIntlClientProvider } from "next-intl";
import { ThemeProvider } from "next-themes";
import { useEffect, useState, type ReactNode } from "react";
import { Toaster } from "@/components/ui/sonner";
import { TooltipProvider } from "@/components/ui/tooltip";
import { ApiError, LOGIN_REQUIRED, setApiLocale } from "@/lib/api";
import { useLocaleState } from "@/lib/locale-store";
import { MESSAGES } from "@/messages";


/** Sends the user to the right page when the server says the session is over. */
function onAuthError(error: unknown) {
  if (!(error instanceof ApiError) || typeof window === "undefined") return;
  const path = window.location.pathname;
  if (LOGIN_REQUIRED.has(error.code) && path !== "/login") {
    window.location.replace(`/login?next=${encodeURIComponent(path)}`);
  } else if (error.code === "PASSWORD_CHANGE_REQUIRED" && path !== "/change-password") {
    window.location.replace("/change-password");
  }
}

function makeClient() {
  return new QueryClient({
    queryCache: new QueryCache({ onError: onAuthError }),
    mutationCache: new MutationCache({ onError: onAuthError }),
    defaultOptions: {
      queries: {
        staleTime: 30_000,
        refetchOnWindowFocus: false,
        // Retry only network and server errors; a 4xx will not change on retry.
        retry: (count, error) => !(error instanceof ApiError && error.status < 500) && count < 2,
      },
      mutations: { retry: false },
    },
  });
}

/** App-wide providers: data cache, language, theme, tooltips and toasts. */
export function Providers({ children }: { children: ReactNode }) {
  const [client] = useState(makeClient);
  const locale = useLocaleState();
  // Set during render so the very first request already carries the right language.
  setApiLocale(locale);

  useEffect(() => {
    document.documentElement.lang = locale;
  }, [locale]);

  return (
    <QueryClientProvider client={client}>
      <NextIntlClientProvider locale={locale} messages={MESSAGES[locale]} timeZone="Asia/Phnom_Penh">
        <ThemeProvider attribute="class" defaultTheme="system" enableSystem disableTransitionOnChange>
          <TooltipProvider delayDuration={300}>
            {children}
            <Toaster richColors closeButton position="top-center" />
          </TooltipProvider>
        </ThemeProvider>
      </NextIntlClientProvider>
    </QueryClientProvider>
  );
}
