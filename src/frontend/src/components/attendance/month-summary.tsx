// req: S3-T09, FR-ATT-006, API-ATT-05, NFR-USE-05 (Khmer digits) — monthly totals per student of one class, printable.
"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeft, Printer } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { PageHeader } from "@/components/app/page-header";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { schoolToday } from "@/lib/attendance";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { MonthSummary } from "@/lib/types";
import { useAcademicNames, useClassDetail } from "../classes/shared";
import { StateRows } from "../academic/shared";

/** Monthly totals of a class for {@code month} (YYYY-MM, default this month in Cambodia). */
export function MonthSummaryView({ classId, month }: { classId: string; month?: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const pathname = usePathname();
  const names = useAcademicNames();
  const cls = useClassDetail(classId);
  const thisMonth = schoolToday().slice(0, 7);
  const m = month && /^\d{4}-\d{2}$/.test(month) ? month : thisMonth;
  const summary = useQuery({
    queryKey: ["attendance-month", classId, m],
    queryFn: () => api<MonthSummary>(`/api/v1/classes/${classId}/attendance/summary`, { query: { month: m } }),
    retry: false,
  });
  const s = summary.data;
  const n = (v: number) => formatNumber(v, locale);
  const missing = s ? Math.max(0, s.schoolDays - s.daysTaken) : 0;
  const title = cls.data ? `${t("attendance.month.title")} · ${cls.data.name}` : t("attendance.month.title");

  return (
    <>
      <PageHeader
        title={title}
        description={cls.data ? names.grade(cls.data.gradeId) : undefined}
        actions={(
          <div className="flex gap-2 print:hidden">
            <Button variant="outline" asChild>
              <Link href={`/attendance/classes/${classId}`}><ArrowLeft />{t("attendance.sheet.title")}</Link>
            </Button>
            <Button variant="outline" onClick={() => window.print()} disabled={!s}>
              <Printer />{t("attendance.month.print")}
            </Button>
          </div>
        )}
      />
      <div className="flex flex-wrap items-end gap-4">
        <label className="flex flex-col gap-1 print:hidden">
          <span className="text-sm font-medium">{t("attendance.month.month")}</span>
          <Input type="month" className="h-10 w-48" value={m} max={thisMonth}
            onChange={(e) => e.target.value && router.replace(`${pathname}?month=${e.target.value}`)} />
        </label>
        <span className="hidden text-lg font-medium print:inline">{formatNumber(m, locale)}</span>
        {s && (
          <div className="flex gap-3">
            <Card className="gap-0 px-4 py-2">
              <span className="text-muted-foreground text-xs">{t("attendance.month.schoolDays")}</span>
              <span className="text-xl font-semibold" data-testid="school-days">{n(s.schoolDays)}</span>
            </Card>
            <Card className="gap-0 px-4 py-2">
              <span className="text-muted-foreground text-xs">{t("attendance.month.daysTaken")}</span>
              <span className="text-xl font-semibold" data-testid="days-taken">{n(s.daysTaken)}</span>
            </Card>
          </div>
        )}
      </div>
      {missing > 0 && (
        <Alert className="print:hidden">
          <AlertDescription>{t("attendance.month.notAllTaken", { missing: n(missing) })}</AlertDescription>
        </Alert>
      )}
      {summary.isError && <p className="text-destructive">{errorText(summary.error, t)}</p>}
      <div className="overflow-x-auto rounded-md border print:overflow-visible print:border-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead className="w-8">#</TableHead>
              <TableHead className="hidden sm:table-cell print:table-cell">{t("attendance.month.code")}</TableHead>
              <TableHead>{t("attendance.month.name")}</TableHead>
              <TableHead className="text-right">{t("attendance.month.late")}</TableHead>
              <TableHead className="text-right">{t("attendance.month.absentPermission")}</TableHead>
              <TableHead className="text-right">{t("attendance.month.absentNoPermission")}</TableHead>
              <TableHead className="text-right">{t("attendance.month.totalAbsent")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            <StateRows query={summary} colSpan={7} empty={!!s && s.students.length === 0} />
            {s?.students.map((r, i) => (
              <TableRow key={r.enrollmentId}>
                <TableCell className="text-muted-foreground">{n(i + 1)}</TableCell>
                <TableCell className="hidden font-mono text-xs sm:table-cell print:table-cell">{r.studentCode}</TableCell>
                <TableCell className="font-medium">{r.nameKh}</TableCell>
                <TableCell className="text-right tabular-nums">{n(r.late)}</TableCell>
                <TableCell className="text-right tabular-nums">{n(r.absentPermission)}</TableCell>
                <TableCell className="text-right tabular-nums">{n(r.absentNoPermission)}</TableCell>
                <TableCell className="text-right font-semibold tabular-nums">
                  {n(r.absentPermission + r.absentNoPermission)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </>
  );
}
