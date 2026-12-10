// req: S1-T14, FR-AUTH-008 (home shows the user's roles and their menu as quick links)
import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { SCHOOL_DASHBOARD } from "@/components/reports/test-data";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import type { Me } from "@/lib/types";
import { meWith } from "./fixtures";
import HomePage from "./page";

const TEACHER: Me = meWith(["ATTENDANCE_TAKE", "SCORE_ENTER"], [
  { code: "TEACHER", nameKh: "គ្រូ", nameEn: "Teacher", scopeType: "SCHOOL", scopeId: "15" },
  { code: "PARENT", nameKh: "អាណាព្យាបាល", nameEn: "Parent", scopeType: "SELF", scopeId: null },
]);

const quickLinks = () => screen.getAllByRole("link").map((a) => [a.textContent, a.getAttribute("href")]);

describe("Home page", () => {
  it("renders nothing until /me is loaded", async () => {
    let answer: (r: Response) => void = () => {};
    routeFetch([["GET", "/api/v1/me", () => new Promise<Response>((r) => { answer = r; }) as unknown as Response]]);
    renderWithProviders(<HomePage />);
    expect(screen.queryByRole("heading")).not.toBeInTheDocument();
    answer(json(200, TEACHER));
    expect(await screen.findByRole("heading", { level: 1, name: "Welcome, Admin" })).toBeInTheDocument();
  });

  it("shows each role with its scope, and the user's menu as quick links (later sprints marked)", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, TEACHER)]]);
    renderWithProviders(<HomePage />);
    expect(await screen.findByText("Teacher")).toBeInTheDocument();
    expect(screen.getByText("· School 15")).toBeInTheDocument();
    expect(screen.getByText("Parent")).toBeInTheDocument();
    expect(screen.getByText("· Own data")).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 2, name: "Quick links" })).toBeInTheDocument();
    expect(quickLinks()).toEqual([
      [expect.stringContaining("Announcements"), "/announcements"],
      [expect.stringContaining("My classes"), "/teaching"],
      [expect.stringContaining("Today"), "/attendance/today"],
      [expect.stringContaining("Scores"), "/scores"],
      [expect.stringContaining("My children"), "/my-children"],
    ]);
    // "home" itself is not a quick link; every screen in the menu is there now (none "coming soon")
    expect(screen.getByRole("link", { name: /Announcements/ })).not.toHaveTextContent("Coming soon");
    expect(screen.getByRole("link", { name: /My children/ })).not.toHaveTextContent("Coming soon");
    expect(screen.getByRole("link", { name: /Scores/ })).not.toHaveTextContent("Coming soon");
    expect(screen.getByRole("link", { name: /Today/ })).not.toHaveTextContent("Coming soon");
    expect(screen.getByRole("link", { name: /My classes/ })).not.toHaveTextContent("Coming soon");
  });

  it("shows admin quick links only to admins", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith(["USER_MANAGE", "STUDENT_EDIT", "STAFF_MANAGE"]))]]);
    renderWithProviders(<HomePage />);
    expect(await screen.findByRole("link", { name: /Users/ })).toHaveAttribute("href", "/users");
    expect(screen.getByRole("link", { name: /Students/ })).toHaveAttribute("href", "/students");
    expect(screen.getByRole("link", { name: /Staff/ })).toHaveAttribute("href", "/staff");
    expect(screen.queryByRole("link", { name: /Locations/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /My classes/ })).not.toBeInTheDocument();
  });

  it("tells a user without roles to ask the school admin", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, meWith([], []))]]);
    renderWithProviders(<HomePage />);
    expect(await screen.findByText("You have no role yet. Please ask your school admin.")).toBeInTheDocument();
    // only "Announcements" (open to all) remains
    expect(quickLinks()).toEqual([[expect.stringContaining("Announcements"), "/announcements"]]);
  });

  it("uses Khmer role names and Khmer digits in Khmer", async () => {
    routeFetch([["GET", "/api/v1/me", () => json(200, TEACHER)]]);
    renderWithProviders(<HomePage />, "km");
    expect(await screen.findByText("គ្រូ")).toBeInTheDocument();
    expect(screen.getByText("· សាលា ១៥")).toBeInTheDocument();
  });

  it("shows the director their school's dashboard first (S7-T11)", async () => {
    const director = meWith(["REPORT_VIEW_SCHOOL", "AUDIT_VIEW"], [
      { code: "SCHOOL_DIRECTOR", nameKh: "នាយកសាលា", nameEn: "Director", scopeType: "SCHOOL", scopeId: "1" },
    ]);
    routeFetch([
      ["GET", "/api/v1/me", () => json(200, director)],
      ["GET", "/api/v1/schools/1/dashboard", () => json(200, SCHOOL_DASHBOARD)],
    ]);
    renderWithProviders(<HomePage />);
    expect(await screen.findByText("93.5%")).toBeInTheDocument();
    expect(screen.getByText(/^Data as of /)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Reports/ })).toHaveAttribute("href", "/reports");
    expect(screen.getByRole("link", { name: /Audit log/ })).toHaveAttribute("href", "/audit");
  });
});
