// req: S4-T06, FR-SCO-001, FR-SCO-005 (completion), BR-034 (lock per school), API-CAL-05 (periods with the school's
// lock), API-SCO-03 — one class: choose the test, then the subject (with how many scores are in).
"use client";

import { useQuery } from "@tanstack/react-query";
import { CheckCircle2, ChevronLeft, ChevronRight, ListOrdered, Lock } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { useYearCalendar } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { AssessmentPeriod, ScoreOverview, TeacherHome } from "@/lib/types";
import { useClassDetail } from "../classes/shared";

/** Query key of a school's test periods of a year (with that school's locks). */
export const periodsKey = (yearId: string, schoolId: string) => ["score-periods", yearId, schoolId] as const;
/** Query key of a class's completion overview for a period. */
export const overviewKey = (classId: string, periodId: string) => ["score-overview", classId, periodId] as const;

/** The periods of a year with the lock state of one school (locks change: kept fresh for 30 s only). */
export function useSchoolPeriods(yearId: string | undefined, schoolId: string | undefined) {
  return useQuery({
    queryKey: periodsKey(yearId ?? "", schoolId ?? ""),
    queryFn: () => api<AssessmentPeriod[]>(`/api/v1/academic-years/${yearId}/assessment-periods`, { query: { schoolId } }),
    enabled: !!yearId && !!schoolId,
    staleTime: 30_000,
  });
}

const rowLink = "focus-visible:ring-ring/50 block rounded-xl outline-none focus-visible:ring-3 active:scale-[0.99]";

/** The class page: the list of tests, or (with {@code periodId}) the subjects of that test. */
export function ScoreClassView({ classId, periodId }: { classId: string; periodId?: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const cls = useClassDetail(classId);
  const periods = useSchoolPeriods(cls.data?.academicYearId, cls.data?.schoolId);
  const calendar = useYearCalendar(cls.data?.academicYearId);
  const period = periods.data?.find((p) => p.id === periodId);
  const error = cls.error ?? periods.error;

  return (
    <div className="mx-auto w-full max-w-2xl space-y-4">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight">{cls.data?.name ?? t("scores.classes.title")}</h1>
        <p className="text-muted-foreground text-sm">
          {period ? nameOf(period, locale) : t("scores.class.choosePeriod")}
        </p>
      </div>
      {error && (
        <Card className="p-6 text-center"><p className="text-destructive">{errorText(error, t)}</p></Card>
      )}
      {!error && (cls.isPending || periods.isPending) && (
        <div className="space-y-2">
          {Array.from({ length: 4 }, (_, i) => <Skeleton key={i} className="h-16 w-full rounded-xl" />)}
        </div>
      )}
      {periods.data && !period && (
        <PeriodList classId={classId} periods={periods.data}
          semesterNumber={(id) => calendar.data?.semesters.find((s) => s.id === id)?.number} />
      )}
      {period && <SubjectList classId={classId} period={period} />}
    </div>
  );
}

/** The tests of the year, grouped by semester, each with its lock state. */
function PeriodList({ classId, periods, semesterNumber }: {
  classId: string;
  periods: AssessmentPeriod[];
  semesterNumber: (semesterId: string) => number | undefined;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  if (periods.length === 0) {
    return <Card className="p-6 text-center"><p className="text-muted-foreground">{t("scores.class.noPeriods")}</p></Card>;
  }
  const sorted = [...periods].sort((a, b) => a.sortOrder - b.sortOrder);
  const semesters = [...new Set(sorted.map((p) => p.semesterId))];
  return (
    <div className="space-y-4">
      {semesters.map((semesterId) => {
        const n = semesterNumber(semesterId);
        return (
          <section key={semesterId} className="space-y-2">
            {n !== undefined && (
              <h2 className="text-muted-foreground text-sm font-medium">
                {t("scores.class.semester", { n: formatNumber(n, locale) })}
              </h2>
            )}
            <ul className="space-y-2">
              {sorted.filter((p) => p.semesterId === semesterId).map((p) => (
                <li key={p.id}>
                  <Link href={`/scores/classes/${classId}?period=${p.id}`} className={rowLink}>
                    <Card className="hover:bg-muted/50 min-h-16 flex-row items-center gap-3 px-4 py-3 transition-colors">
                      <span className="flex-1 text-base font-medium">{nameOf(p, locale)}</span>
                      {p.locked && (
                        <Badge variant="secondary"><Lock aria-hidden />{t("scores.class.locked")}</Badge>
                      )}
                      <ChevronRight className="text-muted-foreground size-5 shrink-0" aria-hidden />
                    </Card>
                  </Link>
                </li>
              ))}
            </ul>
          </section>
        );
      })}
    </div>
  );
}

/** The subjects of the class's curriculum, each with how many of its students have a score (or are absent). */
function SubjectList({ classId, period }: { classId: string; period: AssessmentPeriod }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const overview = useQuery({
    queryKey: overviewKey(classId, period.id),
    queryFn: () => api<ScoreOverview>(`/api/v1/classes/${classId}/scores/overview`,
      { query: { assessmentPeriodId: period.id } }),
    retry: false,
  });
  const data = overview.data;
  // the teacher's classes (same query as the class list, cached): is this their homeroom class?
  const teaching = useQuery({
    queryKey: ["me-teaching"],
    queryFn: () => api<TeacherHome>("/api/v1/me/teaching"),
    retry: false,
  });
  const homeroom = teaching.data?.classes.some((c) => c.classId === classId && c.homeroom) ?? false;
  return (
    <div className="space-y-3">
      <div className="flex flex-wrap gap-2">
        <Button asChild variant="outline" className="h-11">
          <Link href={`/scores/classes/${classId}`}><ChevronLeft />{t("scores.class.otherPeriod")}</Link>
        </Button>
        {homeroom && (
          // S5-T09: the homeroom teacher reads the ranking and writes each student's comment there
          <Button asChild variant="outline" className="h-11">
            <Link href={`/scores/classes/${classId}/ranking?type=PERIOD&period=${period.id}`}>
              <ListOrdered />{t("scores.class.rankingComments")}
            </Link>
          </Button>
        )}
      </div>
      {period.locked && (
        <Alert><Lock /><AlertDescription>{t("scores.class.lockedBanner")}</AlertDescription></Alert>
      )}
      {overview.isPending && (
        <div className="space-y-2">
          {Array.from({ length: 5 }, (_, i) => <Skeleton key={i} className="h-16 w-full rounded-xl" />)}
        </div>
      )}
      {overview.isError && (
        <Card className="p-6 text-center"><p className="text-destructive">{errorText(overview.error, t)}</p></Card>
      )}
      {data && data.subjects.length === 0 && (
        <Card className="p-6 text-center"><p className="text-muted-foreground">{t("scores.class.noSubjects")}</p></Card>
      )}
      {data && data.subjects.length > 0 && (
        <>
          <h2 className="text-muted-foreground text-sm font-medium" data-testid="subjects-done">
            {t("scores.class.chooseSubject")} · {t("scores.class.subjectsDone", {
              done: formatNumber(data.completeSubjects, locale),
              total: formatNumber(data.subjects.length, locale),
            })}
          </h2>
          <ul className="space-y-2" aria-label={t("scores.class.chooseSubject")}>
            {data.subjects.map((s) => (
              <li key={s.subjectId}>
                <Link href={`/scores/classes/${classId}/sheet?period=${period.id}&subject=${s.subjectId}`}
                  className={rowLink}>
                  <Card className="hover:bg-muted/50 min-h-16 flex-row items-center gap-3 px-4 py-3 transition-colors">
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-base font-medium">
                        {nameOf({ nameKh: s.subjectNameKh, nameEn: s.subjectNameEn }, locale)}
                      </span>
                      <span className="text-muted-foreground block text-sm">
                        {t("scores.class.progress", {
                          done: formatNumber(s.entered + s.absent, locale),
                          students: formatNumber(data.students, locale),
                        })}
                      </span>
                    </span>
                    {s.complete && (
                      <Badge className="bg-emerald-100 text-emerald-900 dark:bg-emerald-900/40 dark:text-emerald-100">
                        <CheckCircle2 aria-hidden />{t("scores.class.complete")}
                      </Badge>
                    )}
                    <ChevronRight className="text-muted-foreground size-5 shrink-0" aria-hidden />
                  </Card>
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
    </div>
  );
}
