// req: S3-T09, FR-ATT-006, API-ATT-05 — monthly attendance totals of one class (?month=YYYY-MM), printable.
"use client";

import { useParams, useSearchParams } from "next/navigation";
import { MonthSummaryView } from "@/components/attendance/month-summary";

export default function MonthSummaryPage() {
  const { id } = useParams<{ id: string }>();
  const month = useSearchParams().get("month") ?? undefined;
  return <MonthSummaryView classId={id} month={month} />;
}
