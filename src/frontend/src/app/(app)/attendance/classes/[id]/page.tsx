// req: S3-T08, FR-ATT-001..003, API-ATT-01/02 — the attendance sheet of one class on ?date= (default today).
"use client";

import { useParams, useSearchParams } from "next/navigation";
import { AttendanceSheetView } from "@/components/attendance/attendance-sheet";

export default function AttendanceSheetPage() {
  const { id } = useParams<{ id: string }>();
  const date = useSearchParams().get("date") ?? undefined;
  return <AttendanceSheetView classId={id} date={date} />;
}
