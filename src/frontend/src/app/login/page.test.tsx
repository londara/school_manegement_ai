// req: S1-T14, FR-AUTH-001
import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import LoginPage from "./page";

vi.mock("./login-form", () => ({ LoginForm: () => <p>login form</p> }));

describe("Login page", () => {
  it("shows the login form in the auth frame", () => {
    renderWithProviders(<LoginPage />);
    expect(screen.getByText("Log in", { selector: "[data-slot=card-title]" })).toBeInTheDocument();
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
