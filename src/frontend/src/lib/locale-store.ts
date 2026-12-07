// req: NFR-USE-01 (Khmer first, English switch), FR-AUTH-008 (preferred language)
"use client";
import { useSyncExternalStore } from "react";
import type { Locale } from "./khmer";

const KEY = "sms-locale";
const listeners = new Set<() => void>();
let memory: Locale | null = null;

function read(): Locale {
  if (memory) return memory;
  try {
    const stored = window.localStorage.getItem(KEY);
    if (stored === "km" || stored === "en") memory = stored;
  } catch {
    // storage blocked (private window): keep the default
  }
  return memory ?? "km";
}

/** Changes the screen language and remembers it on this device. */
export function setLocale(locale: Locale) {
  memory = locale;
  try {
    window.localStorage.setItem(KEY, locale);
  } catch {
    // ignore: the choice still applies until the page reloads
  }
  listeners.forEach((l) => l());
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** Current screen language; the server render always uses Khmer. */
export function useLocaleState(): Locale {
  return useSyncExternalStore(subscribe, read, () => "km");
}
