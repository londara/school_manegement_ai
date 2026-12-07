// req: S1-T14, FR-AUTH-008 — every page in this group needs a session and shows the role-based menu.
// Suspense: pages read ?school= with useSearchParams (Cache Components needs a boundary for that).
import { Suspense } from "react";
import { AppShell } from "@/components/app/app-shell";

export default function AppLayout({ children }: LayoutProps<"/">) {
  return (
    <AppShell>
      <Suspense fallback={null}>{children}</Suspense>
    </AppShell>
  );
}
