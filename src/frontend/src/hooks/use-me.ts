// req: API-AUTH-08 (/me), FR-AUTH-008
"use client";
import { useQuery } from "@tanstack/react-query";
import { useLocale } from "next-intl";
import { api } from "@/lib/api";
import type { Locale } from "@/lib/khmer";
import type { Me } from "@/lib/types";

export const ME_KEY = ["me"] as const;

/** The logged-in user, their roles and permissions. */
export function useMe() {
  return useQuery({ queryKey: ME_KEY, queryFn: () => api<Me>("/api/v1/me"), retry: false, staleTime: 60_000 });
}

/** The current screen language as our {@link Locale} type. */
export function useAppLocale(): Locale {
  return useLocale() as Locale;
}
