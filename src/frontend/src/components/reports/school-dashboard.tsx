// req: FR-RPT-001, API-RPT-01 — school dashboard: nightly counts with "data as of", today's figures live
//      (PM 2026-12-10: attendance today and this month's score entry, refreshed about every minute)
"use client";

import { useQuery } from "@tanstack/react-query";
import { CircleCheck, Lock } from "lucide-react";
import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { SchoolDashboard as Dashboard } from "@/lib/types";
import { DataAsOf, formatTime, GradeTable, MeasureTiles } from "./report-parts";

/** Query key of a school's dashboard. */
export const schoolDashboardKey = (schoolId: string) => ["dashboard", "school", schoolId] as const;

function TodayCard({ d }: { d: Dashboard }) {
  const t = useTranslations("reports.today");
  const tr = useTranslations("reports");
  const locale = useAppLocale();
  const num = (v: string | number) => formatNumber(v, locale);
  const today = d.today;
  return (
    <Card>
      <CardHeader className="flex flex-row flex-wrap items-center justify-between gap-2">
        <CardTitle>{t("title")}</CardTitle>
        {d.todayAsOf && (
          <span className="text-muted-foreground text-xs">{tr("liveAsOf", { time: formatTime(d.todayAsOf, locale) })}</span>
        )}
      </CardHeader>
      <CardContent className="space-y-4">
        {!today || !today.schoolDay ? (
          <p className="text-muted-foreground text-sm">{t("noSchoolDay")}</p>
        ) : (
          <>
            <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
              {([
                ["attendanceRate", today.attendanceRate !== null ? `${num(today.attendanceRate)}%` : "—"],
                ["absent", num(today.absent)],
                ["late", num(today.late)],
                ["classesTaken", num(today.classesTaken)],
              ] as const).map(([k, v]) => (
                <div key={k}>
                  <dt className="text-muted-foreground text-sm">{t(k)}</dt>
                  <dd className="text-xl font-semibold tabular-nums">{v}</dd>
                </div>
              ))}
            </dl>
            <div>
              <h3 className="mb-1 text-sm font-medium">{t("missing")}</h3>
              {today.classesMissing.length === 0 ? (
                <p className="text-muted-foreground flex items-center gap-1 text-sm">
                  <CircleCheck className="size-4" aria-hidden />{t("noneMissing")}
                </p>
              ) : (
                <ul className="flex flex-wrap gap-1.5">
                  {today.classesMissing.map((c) => <li key={c.classId}><Badge variant="outline">{c.className}</Badge></li>)}
                </ul>
              )}
            </div>
          </>
        )}
        {d.scores && (
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <span className="font-medium">
              {t("scores", { period: locale === "km" ? d.scores.periodNameKh : d.scores.periodNameEn })}
            </span>
            <span>{t("complete", { done: num(d.scores.completeClasses), all: num(d.scores.classes) })}</span>
            {d.scores.locked && <Badge variant="secondary"><Lock />{t("locked")}</Badge>}
          </div>
        )}
      </CardContent>
    </Card>
  );
}

/**
 * 학교 대시보드. Today's figures (live) first, then the nightly counts: headline tiles and the table by grade.
 */
export function SchoolDashboard({ schoolId }: { schoolId: string }) {
  const t = useTranslations();
  const dashboard = useQuery({
    queryKey: schoolDashboardKey(schoolId),
    queryFn: () => api<Dashboard>(`/api/v1/schools/${schoolId}/dashboard`),
    refetchInterval: 60_000,
  });
  if (dashboard.isPending) return <Skeleton className="h-64 w-full" />;
  if (dashboard.isError) return <p className="text-destructive">{errorText(dashboard.error, t)}</p>;
  const d = dashboard.data;
  return (
    <div className="grid gap-4">
      <TodayCard d={d} />
      <DataAsOf value={d.dataAsOf} />
      <MeasureTiles totals={d.totals} />
      {d.grades.length > 0 && (
        <Card className="py-0">
          <CardHeader className="pt-4"><CardTitle>{t("reports.byGrade")}</CardTitle></CardHeader>
          <GradeTable grades={d.grades} totals={d.totals} />
        </Card>
      )}
    </div>
  );
}
