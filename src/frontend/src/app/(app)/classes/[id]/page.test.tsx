// req: FR-CLS-001..004 — the class page shows the class with the ID from the URL.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import ClassPage from "./page";

vi.mock("next/navigation", () => ({ useParams: () => ({ id: "70" }) }));
vi.mock("@/components/classes/class-detail", () => ({ ClassDetailView: ({ id }: { id: string }) => <p>class {id}</p> }));

describe("Class page", () => {
  it("shows the class from the URL", () => {
    render(<ClassPage />);
    expect(screen.getByText("class 70")).toBeInTheDocument();
  });
});
