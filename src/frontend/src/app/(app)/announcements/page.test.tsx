// req: S6-T09/T10, FR-COM-003, API-COM-01..03 — reading, posting, editing and removing announcements
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Announcement } from "@/lib/types";
import { meWith } from "../fixtures";
import AnnouncementsPage from "./page";

const NEWS: Announcement = {
  id: "41", schoolId: "1", classId: null, className: null, districtId: null, provinceId: null, audience: "PARENTS",
  title: "Parents meeting", body: "Friday at 8:00\nin the hall", sendTelegram: true, createdBy: "Admin",
  createdAt: "2026-12-08T03:00:00Z", updatedAt: null, version: 1,
};
const LIST = "/api/v1/announcements";
const READ = "/api/v1/me/notifications/read";
type Routes = Parameters<typeof routeFetch>[0];

const calls = (fetch: ReturnType<typeof routeFetch>, method: string, path = LIST) =>
  fetch.mock.calls.filter(([u, i]) => (i?.method ?? "GET") === method && String(u).split("?")[0].includes(path));
const body = (call: unknown[]) => JSON.parse(String((call[1] as RequestInit).body));

const routes = (permissions: string[], list: () => Announcement[], extra: Routes = []) => routeFetch([
  ["GET", "/api/v1/me", () => json(200, meWith(permissions))],
  ["GET", LIST, () => json(200, list())],
  ["POST", READ, () => new Response(null, { status: 204 })],
  ["GET", "/api/v1/schools/1/classes", () => json(200, {
    academicYearId: "3",
    items: [{ id: "5", name: "7A", gradeId: 7, trackId: null, shift: "MORNING", homeroomId: null, homeroomName: null, room: null, students: 40 }],
  })],
  ...extra,
]);

describe("Announcements page", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("shows readers their announcements without the manager's buttons", async () => {
    routes([], () => [NEWS]);
    renderWithProviders(<AnnouncementsPage />);
    expect(await screen.findByText("Parents meeting")).toBeInTheDocument();
    expect(screen.getByText("Admin · 08/12/2026")).toBeInTheDocument();
    expect(screen.getByText("Parents")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "New announcement" })).not.toBeInTheDocument();
    expect(screen.queryByRole("tab")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Edit Parents meeting" })).not.toBeInTheDocument();
  });

  it("marks announcements read when the reader opens the list, once", async () => {
    const fetch = routes([], () => [NEWS]);
    renderWithProviders(<AnnouncementsPage />);
    expect(await screen.findByText("Parents meeting")).toBeInTheDocument();
    await waitFor(() => expect(calls(fetch, "POST", READ)).toHaveLength(1));
    expect(body(calls(fetch, "POST", READ)[0])).toEqual({ announcements: true });
  });

  it("shows the empty state and Khmer digits in Khmer", async () => {
    routes([], () => []);
    const { unmount } = renderWithProviders(<AnnouncementsPage />);
    expect(await screen.findByText("No announcements yet")).toBeInTheDocument();
    unmount();

    routes([], () => [NEWS]);
    renderWithProviders(<AnnouncementsPage />, "km");
    expect(await screen.findByText(/០៨\/១២\/២០២៦/)).toBeInTheDocument();
  });

  it("posts an announcement to one class, for parents, also on Telegram", async () => {
    const fetch = routes(["ANNOUNCEMENT_MANAGE"], () => [], [
      ["POST", LIST, (b) => json(201, { ...NEWS, ...(b as object), id: "42" })],
    ]);
    renderWithProviders(<AnnouncementsPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "New announcement" }));
    const dialog = await screen.findByRole("dialog", { name: "New announcement" });
    // a school admin posts only to their own school: no place or school choice
    expect(within(dialog).queryByRole("combobox", { name: "Where" })).not.toBeInTheDocument();

    await ui.click(within(dialog).getByRole("combobox", { name: "Class" }));
    await ui.click(await screen.findByRole("option", { name: "7A" }));
    await ui.click(within(dialog).getByRole("combobox", { name: "Who should read it" }));
    await ui.click(await screen.findByRole("option", { name: "Parents" }));
    await ui.type(within(dialog).getByLabelText("Title"), "  Sports day ");
    await ui.type(within(dialog).getByLabelText("Message"), "Bring water.");
    await ui.click(within(dialog).getByLabelText("Also send on Telegram"));
    await ui.click(within(dialog).getByRole("button", { name: "Post" }));

    expect(await screen.findByText("Announcement posted")).toBeInTheDocument();
    expect(body(calls(fetch, "POST")[0])).toEqual({
      schoolId: "1", classId: "5", audience: "PARENTS", title: "Sports day", body: "Bring water.", sendTelegram: true,
    });
  });

  it("asks for a title and a message before posting", async () => {
    const fetch = routes(["ANNOUNCEMENT_MANAGE"], () => []);
    renderWithProviders(<AnnouncementsPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "New announcement" }));
    const dialog = await screen.findByRole("dialog");
    await ui.click(within(dialog).getByRole("button", { name: "Post" }));
    expect(await within(dialog).findAllByText("Please fill this in.")).toHaveLength(2);
    expect(calls(fetch, "POST")).toHaveLength(0);
  });

  it("edits with the version and removes after asking, in the \"I manage\" tab", async () => {
    let items = [NEWS];
    const fetch = routes(["ANNOUNCEMENT_MANAGE"], () => items, [
      ["PATCH", `${LIST}/41`, (b) => { items = [{ ...NEWS, ...(b as object), version: 2 }]; return json(200, items[0]); }],
      ["DELETE", `${LIST}/41`, () => { items = []; return new Response(null, { status: 204 }); }],
    ]);
    renderWithProviders(<AnnouncementsPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("tab", { name: "I manage" }));
    await ui.click(await screen.findByRole("button", { name: "Edit Parents meeting" }));
    const dialog = await screen.findByRole("dialog", { name: "Edit announcement" });
    expect(within(dialog).queryByLabelText("Also send on Telegram")).not.toBeInTheDocument();
    await ui.clear(within(dialog).getByLabelText("Title"));
    await ui.type(within(dialog).getByLabelText("Title"), "Parents meeting moved");
    await ui.click(within(dialog).getByRole("button", { name: "Save" }));
    expect(await screen.findByText("Parents meeting moved")).toBeInTheDocument();
    expect(body(calls(fetch, "PATCH")[0])).toEqual({
      version: 1, audience: "PARENTS", title: "Parents meeting moved", body: NEWS.body,
    });

    await ui.click(screen.getByRole("button", { name: "Remove Parents meeting moved" }));
    await ui.click(await screen.findByRole("button", { name: "Yes" }));
    expect(await screen.findByText("No announcements yet")).toBeInTheDocument();
    expect(calls(fetch, "DELETE")).toHaveLength(1);
  });

  it("loads older announcements before the last one shown", async () => {
    const page1 = Array.from({ length: 20 }, (_, i) => ({ ...NEWS, id: String(100 - i), title: `News ${100 - i}` }));
    let served = 0;
    const fetch = routes([], () => (served++ === 0 ? page1 : [{ ...NEWS, id: "12", title: "Old news" }]));
    renderWithProviders(<AnnouncementsPage />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Load more" }));
    expect(await screen.findByText("Old news")).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole("button", { name: "Load more" })).not.toBeInTheDocument());
    const urls = calls(fetch, "GET").map(([u]) => String(u)).filter((u) => u.startsWith(LIST));
    expect(urls.at(-1)).toContain("before=81");
  });
});
