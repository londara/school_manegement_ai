// req: TEST-PLAN §3 — shared test data for the page tests under (app) (not used by the app).
import type { Mock } from "vitest";
import type { Me, Page } from "@/lib/types";

/** A user with the given permissions and roles (default: school admin of school 1). */
export const meWith = (permissions: string[], roles: Me["roles"] = [
  { code: "SCHOOL_ADMIN", nameKh: "អ្នកគ្រប់គ្រងសាលា", nameEn: "School admin", scopeType: "SCHOOL", scopeId: "1" },
]): Me => ({
  id: "7", username: "admin1", displayName: "Admin", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions, roles,
});

/** A nationwide user (no school role): school screens ask for a school first. */
export const SUPER_ADMIN: Me = meWith(["SYSTEM_ADMIN", "SCHOOL_MANAGE", "USER_MANAGE", "STUDENT_EDIT", "STAFF_MANAGE"], [
  { code: "SUPER_ADMIN", nameKh: "អ្នកគ្រប់គ្រងកំពូល", nameEn: "Super admin", scopeType: "SYSTEM", scopeId: null },
]);

/** One keyset page (API §2.4). */
export const page = <T>(items: T[], nextCursor: string | null = null): Page<T> => ({
  items, page: { limit: 25, nextCursor, hasMore: nextCursor !== null },
});

/**
 * The query of the request being answered. {@code routeFetch} gives a responder only the body, but it runs
 * synchronously inside the fetch stub, so the last recorded call is the current one.
 */
export const currentQuery = (): URLSearchParams => {
  const calls = (globalThis.fetch as unknown as Mock).mock.calls;
  return new URL(String(calls[calls.length - 1][0]), "http://localhost").searchParams;
};

/** Query strings of all GET calls to a path, in order. */
export const queriesOf = (fetch: Mock, path: string): URLSearchParams[] => fetch.mock.calls
  .filter(([u, i]) => String(u).split("?")[0] === path && (i as RequestInit | undefined)?.method === "GET")
  .map(([u]) => new URL(String(u), "http://localhost").searchParams);
