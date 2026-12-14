// req: FR-AUTH-001, FR-AUTH-002, FR-AUTH-003, S1-T14
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, renderWithProviders } from "@/test/render";
import { LoginForm, safeNext } from "./login-form";

const replace = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ replace, push: vi.fn(), back: vi.fn() }) }));

const me = (mustChangePassword = false) => ({
  id: "7", username: "dara", displayName: "Dara", phone: null, email: null, preferredLanguage: "km",
  mustChangePassword, roles: [], permissions: [],
});

async function fillAndSubmit(username = "dara", password = "secret-123") {
  const ui = userEvent.setup();
  await ui.type(screen.getByLabelText("Username"), username);
  await ui.type(screen.getByLabelText("Password"), password);
  await ui.click(screen.getByRole("button", { name: "Log in" }));
}

describe("safeNext", () => {
  it("allows only same-site paths", () => {
    expect(safeNext("/users/3")).toBe("/users/3");
    expect(safeNext(null)).toBe("/");
    expect(safeNext("https://evil.example")).toBe("/");
    expect(safeNext("//evil.example")).toBe("/");
    expect(safeNext("/\\evil.example")).toBe("/");
    expect(safeNext("/login")).toBe("/");
    expect(safeNext("/reports?level=district#top")).toBe("/reports?level=district#top");
  });

  it("refuses paths the browser would turn into another site (SEC-02)", () => {
    for (const trick of ["/\t/evil.example", "/\n/evil.example", "/%09/evil.example", "/\r//evil.example",
      "/ /evil.example", "/\u0000/evil.example", "/login?x=1", "/change-password#a"]) {
      const next = safeNext(trick);
      expect(new URL(next, "https://sms.example").origin, trick).toBe("https://sms.example");
      expect(next.startsWith("//"), trick).toBe(false);
    }
    expect(safeNext("/\t/evil.example")).toBe("/");
  });
});

describe("LoginForm", () => {
  beforeEach(() => {
    replace.mockReset();
    document.cookie = "XSRF-TOKEN=t; path=/";
    window.history.replaceState(null, "", "/login");
  });

  it("asks for both fields before calling the server", async () => {
    const fetch = vi.fn();
    vi.stubGlobal("fetch", fetch);
    renderWithProviders(<LoginForm />);
    await userEvent.setup().click(screen.getByRole("button", { name: "Log in" }));
    expect(await screen.findAllByText(/Username|Password/)).not.toHaveLength(0);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("logs in and goes to the page the user came from", async () => {
    window.history.replaceState(null, "", "/login?next=%2Fschools");
    const fetch = vi.fn<typeof globalThis.fetch>().mockResolvedValue(json(200, me()));
    vi.stubGlobal("fetch", fetch);
    renderWithProviders(<LoginForm />);
    await fillAndSubmit(" dara ");
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/schools"));
    expect(JSON.parse(String(fetch.mock.calls[0][1]?.body))).toEqual({ username: "dara", password: "secret-123" });
  });

  it("sends a first-login user to change the password", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(json(200, me(true))));
    renderWithProviders(<LoginForm />);
    await fillAndSubmit();
    await waitFor(() => expect(replace).toHaveBeenCalledWith("/change-password"));
  });

  it("shows the server's message and clears the password on failure", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(
      json(401, { code: "INVALID_CREDENTIALS", detail: "Wrong username or password." })));
    renderWithProviders(<LoginForm />);
    await fillAndSubmit();
    expect(await screen.findByRole("alert")).toHaveTextContent("Wrong username or password.");
    expect(screen.getByLabelText("Password")).toHaveValue("");
    expect(replace).not.toHaveBeenCalled();
  });

  it("shows a network hint when the server cannot be reached", async () => {
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    renderWithProviders(<LoginForm />);
    await fillAndSubmit();
    expect(await screen.findByRole("alert")).toHaveTextContent("Cannot reach the server");
  });

  it("renders in Khmer", () => {
    renderWithProviders(<LoginForm />, "km");
    expect(screen.getByRole("button", { name: "ចូល" })).toBeInTheDocument();
  });
});
