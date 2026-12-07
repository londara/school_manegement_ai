// req: FR-CLS-001, FR-CLS-002 — the classes page shows the class list.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import ClassesPage from "./page";

vi.mock("@/components/classes/class-list", () => ({ ClassListView: () => <p>class list</p> }));

describe("Classes page", () => {
  it("shows the class list", () => {
    render(<ClassesPage />);
    expect(screen.getByText("class list")).toBeInTheDocument();
  });
});
