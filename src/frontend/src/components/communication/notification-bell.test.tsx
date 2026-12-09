// req: S6-T09/T10, FR-COM-002, API-COM-04/05 — the bell: unread count, list, mark read
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { NotificationPage } from "@/lib/types";
import { badgeText, NotificationBell } from "./notification-bell";

const URL = "/api/v1/me/notifications";
const READ = "/api/v1/me/notifications/read";
const PAGE: NotificationPage = {
  unread: 2,
  announcements: 1,
  items: [
    { id: "9", kind: "RESULTS_READY", message: "Results of Dara are ready", relatedType: null, relatedId: null,
      createdAt: "2026-12-08T03:00:00Z", read: false },
    { id: "8", kind: "ABSENCE_ALERT", message: "Dara was absent today", relatedType: null, relatedId: null,
      createdAt: "2026-12-07T03:00:00Z", read: true },
  ],
};
const posted = (fetch: ReturnType<typeof routeFetch>) =>
  fetch.mock.calls.filter(([u, i]) => i?.method === "POST" && u === READ).map(([, i]) => JSON.parse(String(i!.body)));

describe("NotificationBell", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("caps the badge at 99+ and writes it in Khmer digits", () => {
    expect(badgeText(7, "en")).toBe("7");
    expect(badgeText(99, "en")).toBe("99+");
    expect(badgeText(12, "km")).toBe("១២");
    expect(badgeText(150, "km")).toBe("៩៩+");
  });

  it("counts unread notifications and new announcements, and marks one read when opened", async () => {
    let page = PAGE;
    const fetch = routeFetch([
      ["GET", URL, () => json(200, page)],
      ["POST", READ, () => { page = { ...PAGE, unread: 1 }; return new Response(null, { status: 204 }); }],
    ]);
    renderWithProviders(<NotificationBell />);
    expect(await screen.findByTestId("bell-count")).toHaveTextContent("3");
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Notifications (3 unread)" }));
    expect(await screen.findByRole("menuitem", { name: /1 new announcements/ })).toHaveAttribute("href", "/announcements");
    await ui.click(screen.getByRole("menuitem", { name: /Results of Dara are ready/ }));
    await waitFor(() => expect(posted(fetch)).toEqual([{ ids: [9] }]));
    await waitFor(() => expect(screen.getByTestId("bell-count")).toHaveTextContent("2"));
  });

  it("does not mark an item that was already read", async () => {
    const fetch = routeFetch([["GET", URL, () => json(200, PAGE)]]);
    renderWithProviders(<NotificationBell />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: /Notifications/ }));
    await ui.click(await screen.findByRole("menuitem", { name: /Dara was absent today/ }));
    expect(posted(fetch)).toHaveLength(0);
  });

  it("marks everything read, announcements included", async () => {
    let page = PAGE;
    const fetch = routeFetch([
      ["GET", URL, () => json(200, page)],
      ["POST", READ, () => { page = { ...PAGE, unread: 0, announcements: 0 }; return new Response(null, { status: 204 }); }],
    ]);
    renderWithProviders(<NotificationBell />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: /Notifications/ }));
    await ui.click(await screen.findByRole("button", { name: "Mark all as read" }));
    await waitFor(() => expect(posted(fetch)).toEqual([{ all: true }]));
    await waitFor(() => expect(screen.queryByTestId("bell-count")).not.toBeInTheDocument());
  });

  it("says when there is nothing, in Khmer", async () => {
    routeFetch([["GET", URL, () => json(200, { unread: 0, announcements: 0, items: [] })]]);
    renderWithProviders(<NotificationBell />, "km");
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button"));
    expect(await screen.findByText(/មិនទាន់មាន/)).toBeInTheDocument();
    expect(screen.queryByTestId("bell-count")).not.toBeInTheDocument();
  });
});
