// req: API-LOC-01..03, API-REF-01 — reference data changes rarely, so it stays cached for an hour.
"use client";
import { keepPreviousData, useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { api } from "@/lib/api";
import type { Locale } from "@/lib/khmer";
import type { Level, Page, Place } from "@/lib/types";

const HOUR = 60 * 60 * 1000;

export function useProvinces() {
  return useQuery({ queryKey: ["provinces"], queryFn: () => api<Place[]>("/api/v1/provinces"), staleTime: HOUR });
}

export function useDistricts(provinceId: string | undefined) {
  return useQuery({
    queryKey: ["districts", provinceId],
    queryFn: () => api<Place[]>(`/api/v1/provinces/${provinceId}/districts`),
    enabled: !!provinceId,
    staleTime: HOUR,
  });
}

export function useCommunes(districtId: string | undefined) {
  return useQuery({
    queryKey: ["communes", districtId],
    queryFn: () => api<Place[]>(`/api/v1/districts/${districtId}/communes`),
    enabled: !!districtId,
    staleTime: HOUR,
  });
}

export function useLevels() {
  return useQuery({ queryKey: ["levels"], queryFn: () => api<Level[]>("/api/v1/education-levels"), staleTime: HOUR });
}

/** Name in the reader's language (English falls back to Khmer when missing). */
export function nameOf(item: { nameKh: string; nameEn: string | null } | undefined, locale: Locale): string {
  if (!item) return "";
  return locale === "en" ? item.nameEn || item.nameKh : item.nameKh;
}

type Query = Record<string, string | number | boolean | undefined | null>;

/**
 * Keyset-paged list ("load more"), API §2.4. The previous result stays on screen while filters change.
 */
export function usePaged<T>(key: string, path: string, query: Query, limit = 25) {
  return useInfiniteQuery({
    queryKey: [key, path, query],
    queryFn: ({ pageParam }) => api<Page<T>>(path, { query: { ...query, cursor: pageParam, limit } }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => (last.page.hasMore ? (last.page.nextCursor ?? undefined) : undefined),
    placeholderData: keepPreviousData,
  });
}

/** The value, updated only after the user stops typing for {@code ms}. */
export function useDebounced<T>(value: T, ms = 300): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const id = setTimeout(() => setDebounced(value), ms);
    return () => clearTimeout(id);
  }, [value, ms]);
  return debounced;
}
