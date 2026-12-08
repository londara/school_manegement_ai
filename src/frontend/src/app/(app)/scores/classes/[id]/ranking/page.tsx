// req: S4-T07, FR-RES-003 — a class's ranking list: ?type=PERIOD&period= / ?type=SEMESTER&semester= / ?type=YEAR.
"use client";

import { useParams, useSearchParams } from "next/navigation";
import { RankingView } from "@/components/scores/ranking";
import type { ResultType } from "@/lib/types";

const TYPES: ResultType[] = ["PERIOD", "SEMESTER", "YEAR"];

export default function RankingPage() {
  const { id } = useParams<{ id: string }>();
  const params = useSearchParams();
  const raw = params.get("type") as ResultType | null;
  const type = raw && TYPES.includes(raw) ? raw : "PERIOD";
  return (
    <RankingView classId={id} target={{
      type,
      periodId: params.get("period") ?? undefined,
      semesterId: params.get("semester") ?? undefined,
    }} />
  );
}
