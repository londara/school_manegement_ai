// req: S4-T07, FR-SCO-004/005, FR-RES-001/003, API-SCO-03b — the director's scores page: one test of the current
// year, every class with how many subjects are complete, lock / unlock, "Calculate results", links to each class's
// subjects and ranking. Nationwide users pick a school first (?school=).
"use client";

import { useQuery } from "@tanstack/react-query";
import { CheckCircle2, CircleDashed } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect } from "react";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { useCurrentYear, useYearCalendar } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { AssessmentPeriod, ResultType, SchoolScoreOverview } from "@/lib/types";
import { useAcademicNames } from "../classes/shared";
import { CalculateControl, LockControl, PublishControl } from "./period-actions";
import { useSchoolPeriods } from "./score-class";

const TYPES: ResultType[] = ["PERIOD", "SEMESTER", "YEAR"];

/** The test shown when the URL names none: the first one not locked yet, else the last one. */
export function defaultPeriod(periods: AssessmentPeriod[]): AssessmentPeriod | undefined {
  const sorted = [...periods].sort((a, b) => a.sortOrder - b.sortOrder);
  return sorted.find((p) => !p.locked) ?? sorted[sorted.length - 1];
}

/** Query string of a class's ranking list for the chosen result type. */
export function rankingQuery(type: ResultType, period: AssessmentPeriod, yearId: string): string {
  const q = new URLSearchParams({ type });
  if (type === "PERIOD") q.set("period", period.id);
  if (type === "SEMESTER") q.set("semester", period.semesterId);
  if (type === "YEAR") q.set("year", yearId);
  return q.toString();
}

export function SchoolScoresView() {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const schoolHref = useSchoolHref();
  const names = useAcademicNames();
  const schoolId = useSchoolId();
  const year = useCurrentYear();
  const yearId = year.data?.id;
  const periods = useSchoolPeriods(yearId, schoolId);
  const calendar = useYearCalendar(yearId);
  const period = periods.data?.find((p) => p.id === params.get("period")) ?? defaultPeriod(periods.data ?? []);
  const typeParam = params.get("type") as ResultType | null;
  const type: ResultType = typeParam && TYPES.includes(typeParam) ? typeParam : "PERIOD";
  const overview = useQuery({
    queryKey: ["school-score-overview", schoolId, period?.id],
    queryFn: () => api<SchoolScoreOverview>(`/api/v1/schools/${schoolId}/scores/overview`,
      { query: { assessmentPeriodId: period?.id } }),
    enabled: !!schoolId && !!period,
    retry: false,
  });
  const setParam = (key: string, value: string) => {
    const next = new URLSearchParams(params.toString());
    next.set(key, value);
    router.replace(`${pathname}?${next.toString()}`);
  };
  // The default test is written into the URL once shown: after it is locked the default would move on to the next
  // test, and the screen must keep showing the one the director just locked (S4-T11 E2E 9).
  const pinned = params.get("period");
  const shownId = period?.id;
  useEffect(() => {
    if (!shownId || pinned === shownId) return;
    const next = new URLSearchParams(params.toString());
    next.set("period", shownId);
    router.replace(`${pathname}?${next.toString()}`);
  }, [shownId, pinned, params, pathname, router]);
  const n = (v: number) => formatNumber(v, locale);
  const semesterNumber = period ? calendar.data?.semesters.find((s) => s.id === period.semesterId)?.number : undefined;
  const o = overview.data;

  return (
    <>
      <PageHeader title={t("scores.school.title")} description={t("scores.school.body")} />
      <SchoolChoice />
      {year.isSuccess && !year.data && (
        <Card className="p-6 text-center"><p className="text-muted-foreground">{t("scores.school.noYear")}</p></Card>
      )}
      {periods.isError && <p className="text-destructive">{errorText(periods.error, t)}</p>}
      {periods.data && periods.data.length === 0 && (
        <Card className="p-6 text-center"><p className="text-muted-foreground">{t("scores.school.noPeriods")}</p></Card>
      )}
      {schoolId && yearId && period && (
        <>
          <Card className="gap-3 p-4">
            <div className="flex flex-wrap items-center gap-3">
              <Select value={period.id} onValueChange={(v) => setParam("period", v)}>
                <SelectTrigger className="w-full sm:w-72" aria-label={t("scores.school.period")}>
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {[...(periods.data ?? [])].sort((a, b) => a.sortOrder - b.sortOrder).map((p) => (
                    <SelectItem key={p.id} value={p.id}>{nameOf(p, locale)}</SelectItem>
                  ))}
                </SelectContent>
              </Select>
              <LockControl schoolId={schoolId} period={period} />
            </div>
          </Card>
          <CalculateControl schoolId={schoolId} yearId={yearId} period={period} semesterNumber={semesterNumber}
            type={type} onType={(v) => setParam("type", v)} />
          {o && <PublishControl classes={o.classes} type={type} period={period} yearId={yearId} />}
        </>
      )}

      {overview.isPending && schoolId && period && <Skeleton className="h-48 w-full" />}
      {overview.isError && <p className="text-destructive">{errorText(overview.error, t)}</p>}
      {o && period && yearId && (
        <section className="space-y-2">
          <h2 className="text-muted-foreground text-sm font-medium" data-testid="classes-done">
            {t("scores.school.classes")} · {t("scores.school.classesDone", {
              done: n(o.completeClasses), total: n(o.classes.length),
            })}
          </h2>
          {o.classes.length === 0 && (
            <Card className="p-6 text-center"><p className="text-muted-foreground">{t("scores.school.noClasses")}</p></Card>
          )}
          <ul className="grid gap-2 sm:grid-cols-2" aria-label={t("scores.school.classes")}>
            {o.classes.map((c) => (
              <li key={c.classId}>
                <Card className="gap-2 p-4">
                  <div className="flex items-start gap-2">
                    <div className="min-w-0 flex-1">
                      <div className="text-lg leading-tight font-semibold">{c.className}</div>
                      <div className="text-muted-foreground text-sm">
                        {names.grade(c.gradeId)} · {t("scores.school.students", { count: n(c.students) })}
                      </div>
                    </div>
                    {c.complete
                      ? <Badge className="bg-emerald-100 text-emerald-900 dark:bg-emerald-900/40 dark:text-emerald-100">
                        <CheckCircle2 aria-hidden />{t("scores.school.complete")}</Badge>
                      : <Badge variant="outline"><CircleDashed aria-hidden />{t("scores.school.incomplete")}</Badge>}
                  </div>
                  <p className="text-sm">
                    {t("scores.school.subjectsDone", { done: n(c.completeSubjects), total: n(c.subjects) })}
                  </p>
                  <div className="flex flex-wrap gap-2">
                    <Button asChild variant="outline" size="sm">
                      <Link href={schoolHref(`/scores/classes/${c.classId}?period=${period.id}`)}>
                        {t("scores.school.subjects")}
                      </Link>
                    </Button>
                    <Button asChild variant="outline" size="sm">
                      <Link href={schoolHref(`/scores/classes/${c.classId}/ranking?${rankingQuery(type, period, yearId)}`)}>
                        {t("scores.school.ranking")}
                      </Link>
                    </Button>
                  </div>
                </Card>
              </li>
            ))}
          </ul>
        </section>
      )}
    </>
  );
}
