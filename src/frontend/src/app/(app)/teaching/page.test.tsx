// req: NFR-USE-03 (teacher home), API-CLS-12 — "My classes" for teachers.
import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import TeachingPage from "./page";

vi.mock("@/components/classes/teacher-home", () => ({ TeacherHome: () => <p>teacher home</p> }));

describe("Teaching page", () => {
  it("shows the classes of the teacher", () => {
    render(<TeachingPage />);
    expect(screen.getByText("teacher home")).toBeInTheDocument();
  });
});
