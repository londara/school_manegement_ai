// req: S1-T14, FR-AUTH-001
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import LoginPage from "./page";

vi.mock("./login-form", () => ({ LoginForm: () => <p>login form</p> }));

describe("Login page", () => {
  it("shows the login form in the auth frame", () => {
    renderWithProviders(<LoginPage />);
    // the title is the page's h1, inside its main landmark (QA C-2, WCAG 2.4.1)
    expect(screen.getByRole("main")).toContainElement(screen.getByRole("heading", { level: 1, name: "Log in" }));
    expect(screen.getByText("Use the username and password from your school.")).toBeInTheDocument();
    expect(screen.getByText("School SMS")).toBeInTheDocument();
    expect(screen.getByText("login form")).toBeInTheDocument();
  });

  it("speaks Khmer in the Khmer screen", () => {
    renderWithProviders(<LoginPage />, "km");
    expect(screen.queryByText("Use the username and password from your school.")).not.toBeInTheDocument();
    expect(screen.getByText("login form")).toBeInTheDocument();
  });
});
