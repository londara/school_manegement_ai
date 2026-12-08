// req: S4-T06, FR-SCO-001/002, API-SCO-01/02 — the score sheet of one class, test (?period=) and subject (?subject=).
"use client";

import { useParams, useSearchParams } from "next/navigation";
import { ScoreSheetView } from "@/components/scores/score-sheet";

export default function ScoreSheetPage() {
  const { id } = useParams<{ id: string }>();
  const params = useSearchParams();
  return <ScoreSheetView classId={id} periodId={params.get("period") ?? ""} subjectId={params.get("subject") ?? ""} />;
}
