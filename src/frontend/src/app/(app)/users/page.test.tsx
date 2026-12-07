// req: S1-T15, FR-AUTH-006, API-USR-01 (users in the caller's scope, keyset paging)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { UserRow } from "@/lib/types";
import { currentQuery, meWith, page, queriesOf } from "../fixtures";
import UsersPage from "./page";

const push = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn(), push, back: vi.fn() }) }));

const DARA: UserRow = { id: "42", username: "sok.dara", displayName: "Sok Dara", phoneMasked: "012***678", active: true, locked: true };
const VIRAK: UserRow = { id: "43", username: "virak", displayName: "Chan Virak", phoneMasked: null, active: false, locked: false };

describe("Users page", () => {
  beforeEach(() => push.mockReset());

  it("lists users with masked phone, lock and status badges", async () => {
    routeFetch([
      ["GET", "/api/v1/users", () => json(200, page([DARA, VIRAK]))],
      ["GET", "/api/v1/me", () => json(200, meWith(["USER_MANAGE"]))],
    ]);
    renderWithProviders(<UsersPage />);
    expect(await screen.findByRole("link", { name: "New user" })).toHaveAttribute("href", "/users/new");
    expect(await screen.findByRole("link", { name: "Sok Dara" })).toHaveAttribute("href", "/users/42");
    expect(screen.getByText("012***678")).toBeInTheDocument();
    expect(screen.getByText("—")).toBeInTheDocument();
    expect(screen.getByText("Locked")).toBeInTheDocument();
    expect(screen.getByText("Active")).toBeInTheDocument();
    expect(screen.getByText("Inactive")).toBeInTheDocument();
  });

  it("offers \"New user\" only with USER_MANAGE", async () => {
    routeFetch([
      ["GET", "/api/v1/users", () => json(200, page([DARA]))],
      ["GET", "/api/v1/me", () => json(200, meWith(["STUDENT_VIEW"]))],
    ]);
    renderWithProviders(<UsersPage />);
    expect(await screen.findByRole("link", { name: "Sok Dara" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "New user" })).not.toBeInTheDocument();
  });

  it("opens a user when the row is clicked", async () => {
    routeFetch([["GET", "/api/v1/users", () => json(200, page([VIRAK]))]]);
    renderWithProviders(<UsersPage />);
    await userEvent.setup().click(await screen.findByText("Inactive"));
    expect(push).toHaveBeenCalledWith("/users/43");
  });

  it("sends the search and the status filter", async () => {
    const fetch = routeFetch([["GET", "/api/v1/users", () => json(200, page([DARA]))]]);
    renderWithProviders(<UsersPage />);
    const ui = userEvent.setup();
    await screen.findByText("Sok Dara");
    await ui.type(screen.getByRole("textbox", { name: "Search" }), "០១២");
    await ui.click(screen.getByRole("combobox", { name: "Status" }));
    await ui.click(await screen.findByRole("option", { name: "Inactive" }));
    await waitFor(() => expect(Object.fromEntries(queriesOf(fetch, "/api/v1/users").at(-1)!))
      .toEqual({ q: "012", isActive: "false", limit: "25" }));
  });

  it("loads more with the cursor", async () => {
    const fetch = routeFetch([["GET", "/api/v1/users", () =>
      json(200, currentQuery().get("cursor") === "u2" ? page([VIRAK]) : page([DARA], "u2"))]]);
    renderWithProviders(<UsersPage />);
    await screen.findByText("Sok Dara");
    await userEvent.setup().click(screen.getByRole("button", { name: "Load more" }));
    expect(await screen.findByText("Chan Virak")).toBeInTheDocument();
    expect(queriesOf(fetch, "/api/v1/users")[1].get("cursor")).toBe("u2");
  });

  it("says when nothing is found, and shows errors", async () => {
    routeFetch([["GET", "/api/v1/users", () => json(200, page([]))]]);
    const view = renderWithProviders(<UsersPage />);
    expect(await screen.findByText("Nothing found.")).toBeInTheDocument();
    view.unmount();

    routeFetch([["GET", "/api/v1/users", () => json(403, { code: "FORBIDDEN", detail: "You may not manage users." })]]);
    renderWithProviders(<UsersPage />);
    expect(await screen.findByText("You may not manage users.")).toBeInTheDocument();
  });

  it("shows phone digits in Khmer", async () => {
    routeFetch([["GET", "/api/v1/users", () => json(200, page([DARA]))]]);
    renderWithProviders(<UsersPage />, "km");
    expect(await screen.findByText("០១២***៦៧៨")).toBeInTheDocument();
  });
});
