// req: NFR-USE-02, QA C-2 (WCAG 2.1.1, axe scrollable-region-focusable) — a table that scrolls sideways can be focused
import { renderWithProviders } from "@/test/render";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Table, TableBody, TableCell, TableRow } from "./table";

function renderTable(scrollWidth: number, clientWidth: number, label?: string) {
  vi.spyOn(HTMLElement.prototype, "scrollWidth", "get").mockReturnValue(scrollWidth);
  vi.spyOn(HTMLElement.prototype, "clientWidth", "get").mockReturnValue(clientWidth);
  vi.stubGlobal("ResizeObserver", class { observe() {} disconnect() {} });
  const { container } = renderWithProviders(
    <Table aria-label={label}><TableBody><TableRow><TableCell>cell</TableCell></TableRow></TableBody></Table>,
  );
  return container.querySelector("[data-slot=table-container]")!;
}

describe("Table", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it("lets the keyboard reach a table that is wider than the screen", () => {
    expect(renderTable(900, 400)).toHaveAttribute("tabindex", "0");
  });

  it("adds no tab stop to a table that fits", () => {
    expect(renderTable(400, 400)).not.toHaveAttribute("tabindex");
    expect(renderTable(400, 400)).not.toHaveAttribute("role");
  });

  it("names the scrolling region so a screen reader does not announce an unnamed tab stop (N-10)", () => {
    const region = renderTable(900, 400);
    expect(region).toHaveAttribute("role", "region");
    expect(region).toHaveAttribute("aria-label", "Table, scrolls sideways");
  });

  it("uses the table label for the region when the page gives one", () => {
    expect(renderTable(900, 400, "Classes")).toHaveAttribute("aria-label", "Classes");
  });
});
