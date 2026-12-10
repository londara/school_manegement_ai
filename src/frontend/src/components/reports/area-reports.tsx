// req: FR-RPT-002..005, API-RPT-02..05, API-RPT-07 — district / province / national dashboards (one row per area
//      below, open a row to go down), enrollment and dropout reports a page of schools at a time
"use client";

import { useQuery } from "@tanstack/react-query";
import { ChevronRight } from "lucide-react";
import { useTranslations } from "next-intl";
import { LoadMore } from "@/components/app/dialogs";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf, usePaged } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { AreaDashboard, AreaLevel, Me, SchoolReport } from "@/lib/types";
import { CountCell, DataAsOf, GradeTable, MEASURES, MeasureTiles } from "./report-parts";
import { ReportExport } from "./report-export";

/** One step of the drill-down: an area and its name. */
export type AreaStep = { level: AreaLevel; id: string | null; name?: string };

/** The level under an area (its rows). */
export const CHILD: Record<Exclude<AreaLevel, "SCHOOL">, AreaLevel> = {
  NATIONAL: "PROVINCE", PROVINCE: "DISTRICT", DISTRICT: "SCHOOL",
};

const dashboardPath = (step: AreaStep) =>
  step.level === "NATIONAL" ? "/api/v1/national/dashboard"
    : step.level === "PROVINCE" ? `/api/v1/provinces/${step.id}/dashboard`
      : `/api/v1/districts/${step.id}/dashboard`;

/**
 * 지역 대시보드. Totals of the area with "data as of", then one row per province, district or school with its
 * counts; choosing a row opens that area.
 */
export function AreaDashboardView({ step, onOpen }: {
  step: AreaStep & { level: Exclude<AreaLevel, "SCHOOL"> };
  onOpen: (next: AreaStep) => void;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const dashboard = useQuery({
    queryKey: ["dashboard", step.level, step.id],
    queryFn: () => api<AreaDashboard>(dashboardPath(step)),
  });
  if (dashboard.isPending) return <Skeleton className="h-64 w-full" />;
  if (dashboard.isError) return <p className="text-destructive">{errorText(dashboard.error, t)}</p>;
  const d = dashboard.data;
  const child = CHILD[step.level];
  return (
    <div className="grid gap-4">
      <DataAsOf value={d.dataAsOf} />
      <MeasureTiles totals={d.totals} />
      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t(`reports.rowHeader.${step.level}`)}</TableHead>
              {MEASURES.map(([key]) => <TableHead key={key} className="text-right">{t(`reports.measures.${key}`)}</TableHead>)}
            </TableRow>
          </TableHeader>
          <TableBody>
            {d.rows.length === 0 && (
              <TableRow><TableCell colSpan={6} className="text-muted-foreground py-8 text-center">{t("reports.none")}</TableCell></TableRow>
            )}
            {d.rows.map((r) => (
              <TableRow key={r.id}>
                <TableCell className="whitespace-normal">
                  <button type="button" className="inline-flex items-center gap-1 text-left font-medium hover:underline"
                    onClick={() => onOpen({ level: child, id: r.id, name: nameOf(r, locale) })}>
                    {nameOf(r, locale)}<ChevronRight className="size-4" aria-hidden />
                  </button>
                </TableCell>
                {MEASURES.map(([key, total, female]) => <CountCell key={key} total={r.totals[total]} female={r.totals[female]} />)}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>
    </div>
  );
}

/**
 * 학적 / 중도탈락 보고서. One page of schools of the area; each school opens to its counts by grade.
 */
export function SchoolReportList({ step, kind }: { step: AreaStep; kind: "enrollment" | "dropouts" }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const list = usePaged<SchoolReport>("reports", `/api/v1/reports/${kind}`, {
    scope: step.level, id: step.id ?? undefined,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <div className="grid gap-3">
      <ReportExport key={`${kind}-${step.level}-${step.id}`} kind={kind} level={step.level} id={step.id} />
      {list.isPending && <Skeleton className="h-32 w-full" />}
      {list.isError && <p className="text-destructive">{errorText(list.error, t)}</p>}
      {list.isSuccess && rows.length === 0 && <p className="text-muted-foreground py-8 text-center">{t("reports.none")}</p>}
      {rows[0] && <DataAsOf value={rows[0].dataAsOf} />}
      <ul className="grid gap-2">
        {rows.map((s) => (
          <li key={s.schoolId}>
            <Card className="py-0">
              <details className="group">
                <summary className="flex cursor-pointer list-none flex-wrap items-center justify-between gap-2 p-4">
                  <span className="flex items-center gap-1 font-medium">
                    <ChevronRight className="size-4 transition-transform group-open:rotate-90" aria-hidden />
                    {s.schoolNameKh}
                    {s.emisCode && <span className="text-muted-foreground text-xs font-normal">{formatNumber(s.emisCode, locale)}</span>}
                  </span>
                  <span className="text-muted-foreground text-sm tabular-nums">
                    {kind === "dropouts"
                      ? `${t("reports.measures.dropouts")} ${formatNumber(s.totals.dropoutsTotal, locale)}`
                      : `${t("reports.measures.students")} ${formatNumber(s.totals.studentsTotal, locale)}`}
                  </span>
                </summary>
                <GradeTable grades={s.grades} totals={s.totals} />
              </details>
            </Card>
          </li>
        ))}
      </ul>
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => list.fetchNextPage()} />
    </div>
  );
}

/** Where a user's reports start: the widest area their roles may see ({@code null}: none). */
export function startStep(me: Me): AreaStep | null {
  const has = (p: string) => me.permissions.includes(p);
  const role = (type: string) => me.roles.find((r) => r.scopeType === type && r.scopeId);
  if (has("REPORT_VIEW_NATIONAL") && me.roles.some((r) => r.scopeType === "SYSTEM" || r.scopeType === "NATIONAL")) {
    return { level: "NATIONAL", id: null };
  }
  const province = role("PROVINCE");
  if (province && has("REPORT_VIEW_PROVINCE")) return { level: "PROVINCE", id: province.scopeId };
  const district = role("DISTRICT");
  if (district && has("REPORT_VIEW_DISTRICT")) return { level: "DISTRICT", id: district.scopeId };
  const school = role("SCHOOL");
  if (school && has("REPORT_VIEW_SCHOOL")) return { level: "SCHOOL", id: school.scopeId };
  return null;
}
