// req: S1-T14, FR-AUTH-003 (forced change), FR-AUTH-005 (logout), FR-AUTH-008 (role-based menu)
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import { AppShell } from "./app-shell";

const replace = vi.fn();
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }),
  usePathname: () => "/users",
}));

// Every screen up to Sprint 7 exists, so a screen of a later sprint is added here to test its badge.
vi.mock("@/lib/menu", async (importOriginal) => {
  const menu = await importOriginal<typeof import("@/lib/menu")>();
  return {
    ...menu,
    menuFor: (me: Parameters<typeof menu.menuFor>[0]) => menu.menuFor(me).map((g, i) => i === 0
      ? { ...g, items: [...g.items, { key: "schools", href: "/soon/schools", icon: "school" as const, sprint: 9 }] }
      : g),
  };
});

const ME = {
  id: "1", username: "director1", displayName: "Sok Dara", phone: null, email: null, preferredLanguage: "en",
  mustChangePassword: false, permissions: ["USER_MANAGE", "STUDENT_EDIT", "REPORT_VIEW_SCHOOL"],
  roles: [{ code: "DIRECTOR", nameKh: "នាយក", nameEn: "Director", scopeType: "SCHOOL", scopeId: "3" }],
};

// the bell in the top bar asks for my notifications (S6-T09)
const BELL: Parameters<typeof routeFetch>[0][number] =
  ["GET", "/api/v1/me/notifications", () => json(200, { items: [], unread: 0, announcements: 0 })];

describe("AppShell", () => {
  beforeEach(() => {
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows the menu the user's permissions allow, with the current page active", async () => {
    routeFetch([BELL, ["GET", "/api/v1/me", () => json(200, ME)]]);
    renderWithProviders(<AppShell><p>page body</p></AppShell>);
    expect(await screen.findByText("page body")).toBeInTheDocument();
    const users = screen.getByRole("link", { name: "Users" });
    expect(users).toHaveAttribute("href", "/users");
    expect(users).toHaveAttribute("data-active", "true");
    expect(screen.getByRole("link", { name: "Students" })).toHaveAttribute("href", "/students");
    expect(screen.getByRole("link", { name: "Reports" })).toHaveAttribute("href", "/reports");
    expect(screen.getByRole("link", { name: "Schools" })).toHaveAttribute("href", "/soon/schools");
    expect(screen.getByText("Sprint 9")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Roles & permissions" })).not.toBeInTheDocument();
  });

  it("shows sprint numbers in Khmer digits on Khmer screens", async () => {
    routeFetch([BELL, ["GET", "/api/v1/me", () => json(200, ME)]]);
    renderWithProviders(<AppShell><p>body</p></AppShell>, "km");
    expect(await screen.findByText("ដំណាក់កាល ៩")).toBeInTheDocument();
  });

  it("sends a first-login user to change the password before showing anything", async () => {
    routeFetch([BELL, ["GET", "/api/v1/me", () => json(200, { ...ME, mustChangePassword: true })]]);
    renderWithProviders(<AppShell><p>secret page</p></AppShell>);
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/change-password"));
    expect(screen.queryByText("secret page")).not.toBeInTheDocument();
  });

  it("shows a server error with a retry button", async () => {
    const fetch = routeFetch([BELL, ["GET", "/api/v1/me", () => json(503, { code: "SERVICE_UNAVAILABLE", detail: "Try later" })]]);
    renderWithProviders(<AppShell><p>body</p></AppShell>);
    expect(await screen.findByText("Try later")).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole("button", { name: "Try again" }));
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(2));
  });

  it("logs out from the user menu and goes to the login page", async () => {
    const fetch = routeFetch([BELL, 
      ["GET", "/api/v1/me", () => json(200, ME)],
      ["POST", "/api/v1/auth/logout", () => new Response(null, { status: 204 })],
    ]);
    renderWithProviders(<AppShell><p>body</p></AppShell>);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: /Sok Dara/ }));
    await ui.click(await screen.findByRole("menuitem", { name: "Log out" }));
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/login"));
    expect(fetch.mock.calls.some(([u, i]) => u === "/api/v1/auth/logout" && i?.method === "POST")).toBe(true);
  });

  it("saves a language change to the profile", async () => {
    const fetch = routeFetch([BELL, 
      ["GET", "/api/v1/me", () => json(200, ME)],
      ["PATCH", "/api/v1/me", (body) => json(200, { ...ME, ...(body as object) })],
    ]);
    renderWithProviders(<AppShell><p>body</p></AppShell>);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Language" }));
    const menu = await screen.findByRole("menu");
    await ui.click(within(menu).getByRole("menuitemradio", { name: "ភាសាខ្មែរ" }));
    await waitFor(() =>
      expect(fetch.mock.calls.find(([, i]) => i?.method === "PATCH")?.[1]?.body).toBe('{"preferredLanguage":"km"}'));
  });
});
