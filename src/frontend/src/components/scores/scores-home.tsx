// req: S4-T06/T07, FR-AUTH-008 — "Scores" shows the school view to those who approve scores (director) and the
// teacher's classes to everyone else.
"use client";

import { Skeleton } from "@/components/ui/skeleton";
import { useMe } from "@/hooks/use-me";
import { can } from "@/lib/menu";
import { SchoolScoresView } from "./school-scores";
import { ScoreClasses } from "./score-classes";

export function ScoresHome() {
  const { data: me } = useMe();
  if (!me) return <Skeleton className="h-48 w-full" />;
  return can(me, "SCORE_APPROVE") ? <SchoolScoresView /> : <ScoreClasses />;
}
