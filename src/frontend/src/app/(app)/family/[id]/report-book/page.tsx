// req: S5-T10, FR-PAR-002/003, API-PAR-04, API-RES-09 — a published report book on the family screens:
// ?year=&type=PERIOD&period= / ?type=SEMESTER&semester= / ?type=YEAR.
"use client";

import { useParams, useSearchParams } from "next/navigation";
import { ReportBookView } from "@/components/scores/report-book";
import { useMe } from "@/hooks/use-me";
import type { ResultType } from "@/lib/types";

const TYPES: ResultType[] = ["PERIOD", "SEMESTER", "YEAR"];

export default function FamilyReportBookPage() {
  const { id } = useParams<{ id: string }>();
  const params = useSearchParams();
  const { data: me } = useMe();
  const raw = params.get("type") as ResultType | null;
  const type = raw && TYPES.includes(raw) ? raw : "PERIOD";
  const student = me?.roles.some((r) => r.code === "STUDENT") && !me.roles.some((r) => r.code === "PARENT");
  return (
    <ReportBookView family studentId={id} yearId={params.get("year") ?? ""}
      backHref={student ? "/my-results" : `/my-children?child=${id}`}
      target={{
        type,
        periodId: params.get("period") ?? undefined,
        semesterId: params.get("semester") ?? undefined,
      }} />
  );
}
