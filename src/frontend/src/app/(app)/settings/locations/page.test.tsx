// req: S1-T15, FR-ORG-002 (gazetteer import), API-LOC-04 (SYSTEM_ADMIN, text/csv)
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { toast } from "sonner";
import { beforeEach, describe, expect, it } from "vitest";
import { json, renderWithProviders, routeFetch } from "@/test/render";
import LocationsPage from "./page";

const CSV = "level,code,parent_code,name_kh,name_en\nDISTRICT,1201,12,ដូនពេញ,Doun Penh\n";

type Routes = Parameters<typeof routeFetch>[0];
const routes = (extra: Routes = []) => routeFetch([
  ["GET", "/api/v1/provinces", () => json(200, [{ id: "12", parentId: null, code: "12", nameKh: "ភ្នំពេញ", nameEn: "Phnom Penh" }])],
  ...extra,
]);
const posts = (fetch: ReturnType<typeof routeFetch>) => fetch.mock.calls.filter(([, i]) => i?.method === "POST");

describe("Locations page", () => {
  beforeEach(() => {
    toast.dismiss();
    document.cookie = "XSRF-TOKEN=t; path=/";
  });

  it("lists the provinces and needs a file before importing", async () => {
    routes();
    renderWithProviders(<LocationsPage />);
    expect(await screen.findByText("Phnom Penh")).toBeInTheDocument();
    expect(screen.getByText("ភ្នំពេញ")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Import" })).toBeDisabled();
  });

  it("uploads the CSV as text and shows how many places were imported", async () => {
    const fetch = routes([["POST", "/api/v1/locations/import", () => json(200, { districts: 14, communes: 105 })]]);
    renderWithProviders(<LocationsPage />);
    const ui = userEvent.setup();
    await ui.upload(screen.getByLabelText("CSV file"), new File([CSV], "gazetteer.csv", { type: "text/csv" }));
    await ui.click(screen.getByRole("button", { name: "Import" }));
    expect(await screen.findByText("Imported 14 districts and 105 communes.")).toBeInTheDocument();
    expect(screen.getByText("Saved.")).toBeInTheDocument();
    const [, init] = posts(fetch)[0];
    expect(init!.body).toBe(CSV);
    expect((init!.headers as Record<string, string>)["Content-Type"]).toBe("text/csv");

    // choosing another file hides the old result
    await ui.upload(screen.getByLabelText("CSV file"), new File([CSV], "again.csv", { type: "text/csv" }));
    await waitFor(() => expect(screen.queryByText(/Imported 14/)).not.toBeInTheDocument());
  });

  it("refuses a file over 5 MB without uploading it", async () => {
    const fetch = routes();
    renderWithProviders(<LocationsPage />);
    const ui = userEvent.setup();
    const big = new File(["x"], "big.csv", { type: "text/csv" });
    Object.defineProperty(big, "size", { value: 5 * 1024 * 1024 + 1 });
    await ui.upload(screen.getByLabelText("CSV file"), big);
    await ui.click(screen.getByRole("button", { name: "Import" }));
    expect(await screen.findByText("The file is too big (largest 5 MB).")).toBeInTheDocument();
    expect(posts(fetch)).toHaveLength(0);
  });

  it("shows the server's refusal as a toast", async () => {
    routes([["POST", "/api/v1/locations/import", () =>
      json(400, { code: "CSV_INVALID", detail: "Line 2: unknown parent code 99." })]]);
    renderWithProviders(<LocationsPage />);
    const ui = userEvent.setup();
    await ui.upload(screen.getByLabelText("CSV file"), new File([CSV], "bad.csv", { type: "text/csv" }));
    await ui.click(screen.getByRole("button", { name: "Import" }));
    expect(await screen.findByText("Line 2: unknown parent code 99.")).toBeInTheDocument();
    expect(screen.getByText("Code: CSV_INVALID")).toBeInTheDocument();
  });

  it("shows counts and codes with Khmer digits in Khmer", async () => {
    routes([["POST", "/api/v1/locations/import", () => json(200, { districts: 14, communes: 105 })]]);
    renderWithProviders(<LocationsPage />, "km");
    expect(await screen.findByText("១២")).toBeInTheDocument();
    const ui = userEvent.setup();
    await ui.upload(document.getElementById("csv") as HTMLInputElement, new File([CSV], "g.csv", { type: "text/csv" }));
    await ui.click(screen.getByRole("button", { name: /នាំចូល/ }));
    expect(await screen.findByText(/១៤.*១០៥/)).toBeInTheDocument();
  });
});
