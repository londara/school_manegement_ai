// req: S4-T06, FR-SCO-001, FR-SCO-005 — one class: choose the test (?period=), then the subject.
"use client";

import { useParams, useSearchParams } from "next/navigation";
import { ScoreClassView } from "@/components/scores/score-class";

export default function ScoreClassPage() {
  const { id } = useParams<{ id: string }>();
  const period = useSearchParams().get("period") ?? undefined;
  return <ScoreClassView classId={id} periodId={period} />;
}
