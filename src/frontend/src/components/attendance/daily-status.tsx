// req: S3-T09, FR-ATT-005, API-ATT-03 — the director's daily status: which classes took attendance, absent / late counts,
// a link to each sheet and to the monthly totals. Nationwide users pick a school first (?school=).
"use client";

import { useQuery } from "@tanstack/react-query";
import { CalendarDays, CircleCheck, CircleDashed } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useState } from "react";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolId } from "@/components/app/school-choice";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { schoolTime, schoolToday } from "@/lib/attendance";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { DailyClass, DailyStatus } from "@/lib/types";
import { useAcademicNames } from "../classes/shared";

/** Daily status of the user's school (or the chosen one) on {@code ?date=} (default today in Cambodia). */
export function DailyStatusView() {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const schoolId = useSchoolId();
  const today = schoolToday();
  const date = params.get("date") ?? today;
  const [onlyOpen, setOnlyOpen] = useState(false);
  const daily = useQuery({
    queryKey: ["attendance-daily", schoolId, date],
    queryFn: () => api<DailyStatus>(`/api/v1/schools/${schoolId}/attendance/daily`, { query: { date } }),
    enabled: !!schoolId,
    retry: false,
  });
  const setDate = (value: string) => {
    const next = new URLSearchParams(params.toString());
    next.set("date", value);
    router.replace(`${pathname}?${next.toString()}`);
  };
  const d = daily.data;
  const classes = (d?.classes ?? []).filter((c) => !onlyOpen || !c.taken);
  const n = (v: number) => formatNumber(v, locale);

  return (
    <>
      <PageHeader title={t("attendance.daily.title")} description={t("attendance.daily.body")} />
      <SchoolChoice />
      <div className="flex flex-wrap items-center gap-3">
        <label className="relative w-full sm:w-56">
          <span className="sr-only">{t("attendance.sheet.date")}</span>
          <CalendarDays className="text-muted-foreground pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2"
            aria-hidden />
          <Input type="date" className="h-10 pl-9" value={date} max={today}
            onChange={(e) => e.target.value && setDate(e.target.value)} />
        </label>
        <div className="flex items-center gap-2">
          <Switch id="only-open" checked={onlyOpen} onCheckedChange={setOnlyOpen} />
          <Label htmlFor="only-open">{t("attendance.daily.onlyNotTaken")}</Label>
        </div>
      </div>

      {schoolId && daily.isPending && <Skeleton className="h-64 w-full" />}
      {daily.isError && <p className="text-destructive">{errorText(daily.error, t)}</p>}
      {d && (
        <>
          {!d.schoolDay && (
            <Alert><CalendarDays /><AlertDescription>{t("attendance.daily.notSchoolDay")}</AlertDescription></Alert>
          )}
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
            <Stat label={t("attendance.daily.taken")} value={`${n(d.taken)} / ${n(d.classes.length)}`} testId="stat-taken" />
            <Stat label={t("attendance.daily.notTaken")} value={n(d.notTaken)} testId="stat-not-taken"
              warn={d.schoolDay && d.notTaken > 0} />
            <Stat label={t("attendance.daily.absent")} value={n(d.absent)} testId="stat-absent" />
            <Stat label={t("attendance.daily.late")} value={n(d.late)} testId="stat-late" />
          </div>
          {d.classes.length === 0 && (
            <Card className="p-6 text-center"><p className="text-muted-foreground">{t("attendance.daily.noClasses")}</p></Card>
          )}
          <ul className="grid gap-3 sm:grid-cols-2" aria-label={t("attendance.daily.title")}>
            {classes.map((c) => <ClassRow key={c.classId} c={c} date={d.date} />)}
          </ul>
        </>
      )}
    </>
  );
}

function Stat({ label, value, warn, testId }: { label: string; value: string; warn?: boolean; testId: string }) {
  return (
    <Card className="gap-1 p-4">
      <div className="text-muted-foreground text-sm">{label}</div>
      <div className={warn ? "text-destructive text-2xl font-semibold" : "text-2xl font-semibold"} data-testid={testId}>
        {value}
      </div>
    </Card>
  );
}

function ClassRow({ c, date }: { c: DailyClass; date: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const names = useAcademicNames();
  const n = (v: number) => formatNumber(v, locale);
  return (
    <li>
      <Card className="gap-3 p-4">
        <div className="flex items-start justify-between gap-2">
          <div className="min-w-0">
            <div className="text-lg leading-tight font-semibold">{c.className}</div>
            <div className="text-muted-foreground text-sm">{names.grade(c.gradeId)}</div>
          </div>
          {c.taken ? (
            <Badge variant="secondary" className="h-7 px-2.5">
              <CircleCheck aria-hidden />
              {c.takenAt ? t("attendance.daily.takenAt", { time: formatNumber(schoolTime(c.takenAt), locale) })
                : t("attendance.daily.taken")}
            </Badge>
          ) : (
            <Badge variant="outline" className="text-destructive h-7 px-2.5">
              <CircleDashed aria-hidden />{t("attendance.daily.notTakenYet")}
            </Badge>
          )}
        </div>
        <p className="text-sm">
          {t("attendance.daily.counts", {
            students: n(c.students),
            late: n(c.late),
            absent: n(c.absentPermission + c.absentNoPermission),
          })}
        </p>
        <div className="flex gap-2">
          <Button asChild size="sm" variant={c.taken ? "outline" : "default"}>
            <Link href={`/attendance/classes/${c.classId}?date=${date}`}>{t("attendance.daily.open")}</Link>
          </Button>
          <Button asChild size="sm" variant="ghost">
            <Link href={`/attendance/classes/${c.classId}/summary?month=${date.slice(0, 7)}`}>
              {t("attendance.daily.month")}
            </Link>
          </Button>
        </div>
      </Card>
    </li>
  );
}
