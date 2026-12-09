// req: S6-T10, FR-PAR-001, UC-006, API-COM-06/07 — link, see linked, unlink my Telegram
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { LinkStatus } from "@/lib/types";
import { TelegramLinkCard } from "./telegram-link-card";

const STATUS = "/api/v1/me/telegram";
const NOT_LINKED: LinkStatus = { linked: false, linkedAt: null, botUsername: "sms_school_bot" };
const LINKED: LinkStatus = { linked: true, linkedAt: "2026-12-08T03:00:00Z", botUsername: "sms_school_bot" };
const CODE = {
  code: "482915", expiresAt: "2026-12-09T07:45:00Z", botUsername: "sms_school_bot",
  link: "https://t.me/sms_school_bot?start=482915",
};

describe("TelegramLinkCard", () => {
  beforeEach(() => {
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("gets a code with a button that opens the bot, then shows the link once the bot has it", async () => {
    let status = NOT_LINKED;
    routeFetch([
      ["GET", STATUS, () => json(200, status)],
      ["POST", `${STATUS}/link-code`, () => json(201, CODE)],
    ]);
    renderWithProviders(<TelegramLinkCard />);
    expect(await screen.findByText(/Not linked/)).toBeInTheDocument();
    const ui = userEvent.setup();
    await ui.click(screen.getByRole("button", { name: "Link Telegram" }));

    expect(await screen.findByTestId("my-link-code")).toHaveTextContent("482915");
    expect(screen.getByText(/Send this code to @sms_school_bot within 10 minutes/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Open the bot" })).toHaveAttribute("href", CODE.link);

    status = LINKED;   // the parent sent the code to the bot
    await ui.click(screen.getByRole("button", { name: "I have sent it" }));
    expect(await screen.findByText("Linked")).toBeInTheDocument();
    expect(screen.getByText(/Linked since 08\/12\/2026/)).toBeInTheDocument();
    expect(screen.queryByTestId("my-link-code")).not.toBeInTheDocument();
  });

  it("unlinks after asking", async () => {
    let status = LINKED;
    const fetch = routeFetch([
      ["GET", STATUS, () => json(200, status)],
      ["DELETE", STATUS, () => { status = NOT_LINKED; return new Response(null, { status: 204 }); }],
    ]);
    renderWithProviders(<TelegramLinkCard />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Unlink" }));
    expect(fetch.mock.calls.filter(([, i]) => i?.method === "DELETE")).toHaveLength(0);
    await ui.click(await screen.findByRole("button", { name: "Yes" }));
    expect(await screen.findByText("Telegram unlinked")).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Link Telegram" })).toBeInTheDocument();
  });

  it("shows the date in Khmer digits", async () => {
    routeFetch([["GET", STATUS, () => json(200, LINKED)]]);
    renderWithProviders(<TelegramLinkCard />, "km");
    expect(await screen.findByText(/០៨\/១២\/២០២៦/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "ផ្តាច់" })).toBeInTheDocument();
  });

  it("tells when no code can be made", async () => {
    routeFetch([
      ["GET", STATUS, () => json(200, NOT_LINKED)],
      ["POST", `${STATUS}/link-code`, () => json(503, { code: "SERVICE_UNAVAILABLE", detail: "Telegram is not set up." })],
    ]);
    renderWithProviders(<TelegramLinkCard />);
    const ui = userEvent.setup();
    await ui.click(await screen.findByRole("button", { name: "Link Telegram" }));
    await waitFor(() => expect(screen.getByText("Telegram is not set up.")).toBeInTheDocument());
    expect(screen.queryByTestId("my-link-code")).not.toBeInTheDocument();
  });
});
