// req: S5-T09, FR-RES-005, API-RES-06/09 — one student's report book:
// ?year=&type=PERIOD&period= / ?type=SEMESTER&semester= / ?type=YEAR (&class= for the way back).
"use client";

import { useParams, useSearchParams } from "next/navigation";
import { ReportBookView } from "@/components/scores/report-book";
import type { ResultType } from "@/lib/types";

const TYPES: ResultType[] = ["PERIOD", "SEMESTER", "YEAR"];

export default function ReportBookPage() {
  const { id } = useParams<{ id: string }>();
  const params = useSearchParams();
  const raw = params.get("type") as ResultType | null;
  const type = raw && TYPES.includes(raw) ? raw : "PERIOD";
  return (
    <ReportBookView studentId={id} yearId={params.get("year") ?? ""} classId={params.get("class") ?? undefined}
      target={{
        type,
        periodId: params.get("period") ?? undefined,
        semesterId: params.get("semester") ?? undefined,
      }} />
  );
}
