// req: S5-T10, FR-PAR-002/003, API-PAR-02..04, NFR-USE-03 (phone-first, large touch targets), NFR-USE-05 (Khmer
// digits) — one child (or the student themself): class, this month's absences and late days, the latest published
// result, attendance by month, and the list of published report books. Simple words; families only ever see
// published results.
// S6-T10: the school's latest news (announcements) and a school-year switch for the report books (RA-5-05).
"use client";

import { useQuery } from "@tanstack/react-query";
import { BookOpen, CalendarDays, ChevronLeft, ChevronRight, Megaphone, School } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { schoolToday } from "@/lib/attendance";
import { errorText } from "@/lib/errors";
import { formatDate, formatNumber, type Locale } from "@/lib/khmer";
import type {
  AbsenceCounts, AcademicYear, AnnouncementBrief, AttendanceMonth, FamilySummary, LatestResult, ResultSummary,
} from "@/lib/types";
import { cn } from "@/lib/utils";

type Translate = ReturnType<typeof useTranslations>;

/** The name of a result as families read it: the test's name, "Semester 1", or "Whole year". */
export function resultName(r: Pick<ResultSummary, "resultType" | "nameKh" | "nameEn" | "semester">, locale: Locale,
  t: Translate): string {
  if (r.resultType === "PERIOD") return (locale === "en" ? r.nameEn : r.nameKh) ?? r.nameKh ?? "";
  if (r.resultType === "SEMESTER") return t("family.semester", { n: formatNumber(r.semester ?? "", locale) });
  return t("family.year");
}

/** Link to a published report book on the family screens. */
export function familyBookHref(studentId: string, yearId: string,
  r: Pick<ResultSummary, "resultType" | "periodId" | "semesterId">): string {
  const q = new URLSearchParams({ year: yearId, type: r.resultType });
  if (r.periodId) q.set("period", r.periodId);
  if (r.semesterId) q.set("semester", r.semesterId);
  return `/family/${studentId}/report-book?${q.toString()}`;
}

/** {@code yyyy-MM} of the month before / after. */
export function shiftMonth(month: string, by: number): string {
  const [y, m] = month.split("-").map(Number);
  const d = new Date(Date.UTC(y, m - 1 + by, 1));
  return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, "0")}`;
}

export function ChildHome({ studentId }: { studentId: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const summary = useQuery({
    queryKey: ["family-summary", studentId],
    queryFn: () => api<FamilySummary>(`/api/v1/me/children/${studentId}/summary`),
    retry: false,
  });
  const s = summary.data;
  const placement = s?.child.placement;

  if (summary.isPending) {
    return (
      <div className="space-y-3">
        {Array.from({ length: 3 }, (_, i) => <Skeleton key={i} className="h-28 w-full rounded-xl" />)}
      </div>
    );
  }
  if (summary.isError || !s) {
    return <Card className="p-6 text-center"><p className="text-destructive">{errorText(summary.error, t)}</p></Card>;
  }
  return (
    <div className="space-y-4">
      <Card className="flex-row items-center gap-3 p-4" data-testid="child-class">
        <School className="text-muted-foreground size-6 shrink-0" aria-hidden />
        <div className="min-w-0">
          <div className="text-lg font-semibold">
            {placement ? t("family.class", { name: placement.className }) : t("family.noClass")}
          </div>
          {placement && (
            <div className="text-muted-foreground text-sm">
              {locale === "en" && placement.schoolNameEn ? placement.schoolNameEn : placement.schoolNameKh}
            </div>
          )}
        </div>
      </Card>

      <section className="space-y-2" aria-labelledby="this-month">
        <h2 id="this-month" className="text-muted-foreground text-sm font-medium">{t("family.thisMonth")}</h2>
        <CountTiles counts={s.absences} />
      </section>

      <LatestCard latest={s.latestResult} studentId={studentId} yearId={placement?.academicYearId} />
      <NewsCard items={s.announcements ?? []} />
      <MonthCard studentId={studentId} />
      {placement && <ReportBookList studentId={studentId} currentYearId={placement.academicYearId} />}
    </div>
  );
}

/** Three large tiles: absent with permission, without permission, late. */
function CountTiles({ counts }: { counts: AbsenceCounts }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const tiles: [string, number, string][] = [
    ["noPermission", counts.noPermission, counts.noPermission > 0 ? "text-destructive" : ""],
    ["permission", counts.permission, ""],
    ["late", counts.late, counts.late > 0 ? "text-amber-700 dark:text-amber-400" : ""],
  ];
  return (
    <div className="grid grid-cols-3 gap-2">
      {tiles.map(([key, value, tone]) => (
        <Card key={key} className="items-center gap-1 px-2 py-3 text-center" data-testid={`count-${key}`}>
          <span className={cn("text-3xl font-semibold tabular-nums", tone)}>{formatNumber(value, locale)}</span>
          <span className="text-muted-foreground text-xs leading-tight">{t(`family.counts.${key}`)}</span>
        </Card>
      ))}
    </div>
  );
}

function LatestCard({ latest, studentId, yearId }: { latest: LatestResult | null; studentId: string; yearId?: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const n = (v: number | string) => formatNumber(v, locale);
  if (!latest) {
    return (
      <Card className="gap-1 p-4">
        <h2 className="font-medium">{t("family.latest")}</h2>
        <p className="text-muted-foreground text-sm">{t("family.noResults")}</p>
      </Card>
    );
  }
  const mention = (locale === "en" ? latest.mentionEn : latest.mentionKh) ?? latest.mentionKh;
  return (
    <Card className="gap-3 p-4" data-testid="latest-result">
      <div>
        <h2 className="font-medium">{t("family.latest")}</h2>
        <p className="text-muted-foreground text-sm">{resultName(latest, locale, t)}</p>
      </div>
      <div className="grid grid-cols-2 gap-2">
        <div>
          <div className="text-muted-foreground text-xs">{t("family.average")}</div>
          <div className="text-2xl font-semibold tabular-nums">{n(Number(latest.average).toFixed(2))}</div>
        </div>
        <div>
          <div className="text-muted-foreground text-xs">{t("family.rank")}</div>
          <div className="text-2xl font-semibold tabular-nums">
            {t("family.rankOf", { rank: n(latest.rank), size: n(latest.classSize) })}
          </div>
        </div>
      </div>
      {mention && (
        <Badge variant={latest.passing === false ? "destructive" : "secondary"} className="w-fit text-sm">{mention}</Badge>
      )}
      {yearId && (
        <Button asChild size="lg" className="h-12 w-full text-base">
          <Link href={familyBookHref(studentId, yearId, latest)}><BookOpen />{t("family.openBook")}</Link>
        </Button>
      )}
    </Card>
  );
}

/** Attendance of one month: the days with a record (no record = present) and the totals; month by month. */
function MonthCard({ studentId }: { studentId: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  // undefined = this month (the server knows the school's day)
  const [month, setMonth] = useState<string>();
  const data = useQuery({
    queryKey: ["family-attendance", studentId, month ?? "now"],
    queryFn: () => api<AttendanceMonth>(`/api/v1/me/children/${studentId}/attendance`, { query: { month } }),
    retry: false,
  });
  const m = data.data;
  const shown = m?.month ?? month;
  const [y, mm] = (shown ?? "").split("-").map(Number);
  const monthName = shown
    ? new Intl.DateTimeFormat(locale === "km" ? "km-KH" : "en-GB", { month: "long", year: "numeric", timeZone: "UTC" })
      .format(new Date(Date.UTC(y, mm - 1, 1)))
    : "";

  return (
    <Card className="gap-3 p-4">
      <div className="flex items-center gap-2">
        <CalendarDays className="text-muted-foreground size-5" aria-hidden />
        <h2 className="flex-1 font-medium">{t("family.attendance")}</h2>
      </div>
      <div className="flex items-center gap-2">
        <Button variant="outline" size="icon" className="size-12" aria-label={t("family.prevMonth")}
          disabled={!shown} onClick={() => shown && setMonth(shiftMonth(shown, -1))}>
          <ChevronLeft />
        </Button>
        <span className="flex-1 text-center text-base font-medium" data-testid="month-name">
          {locale === "km" ? formatNumber(monthName, locale) : monthName}
        </span>
        <Button variant="outline" size="icon" className="size-12" aria-label={t("family.nextMonth")}
          disabled={!shown} onClick={() => shown && setMonth(shiftMonth(shown, 1))}>
          <ChevronRight />
        </Button>
      </div>
      {data.isPending && <Skeleton className="h-20 w-full" />}
      {data.isError && <p className="text-destructive text-sm">{errorText(data.error, t)}</p>}
      {m && (
        <>
          <CountTiles counts={m.totals} />
          {m.days.length === 0
            ? <p className="text-muted-foreground py-2 text-center text-sm">{t("family.allPresent")}</p>
            : (
              <ul className="divide-y" aria-label={t("family.days")}>
                {m.days.map((d) => (
                  <li key={d.date} className="flex min-h-12 items-center gap-3 py-2">
                    <span className="w-28 shrink-0 tabular-nums">{formatDate(d.date, locale)}</span>
                    <span className={cn("flex-1", d.status === "ABSENT_NO_PERMISSION" && "text-destructive font-medium")}>
                      {t(`attendance.status.${d.status}`)}
                      {d.note && <span className="text-muted-foreground block text-xs">{d.note}</span>}
                    </span>
                  </li>
                ))}
              </ul>
            )}
        </>
      )}
    </Card>
  );
}

/** The school's three latest announcements for this child (class, school, offices), with a link to all. */
function NewsCard({ items }: { items: AnnouncementBrief[] }) {
  const t = useTranslations();
  const locale = useAppLocale();
  return (
    <Card className="gap-3 p-4" data-testid="school-news">
      <div className="flex items-center gap-2">
        <Megaphone className="text-muted-foreground size-5" aria-hidden />
        <h2 className="flex-1 font-medium">{t("communication.family.news")}</h2>
        {items.length > 0 && (
          <Link href="/announcements" className="text-primary text-sm underline-offset-4 hover:underline">
            {t("communication.bell.allAnnouncements")}
          </Link>
        )}
      </div>
      {items.length === 0
        ? <p className="text-muted-foreground text-sm">{t("communication.family.noNews")}</p>
        : (
          <ul className="divide-y">
            {items.map((a) => (
              <li key={a.id} className="space-y-0.5 py-2">
                <div className="font-medium break-words">{a.title}</div>
                <p className="text-muted-foreground line-clamp-3 text-sm whitespace-pre-line break-words">{a.body}</p>
                <div className="text-muted-foreground text-xs">{formatDate(a.createdAt, locale)}</div>
              </li>
            ))}
          </ul>
        )}
    </Card>
  );
}

/**
 * Published report books of one school year, newest kinds last (tests, semesters, the year). The year starts at the
 * child's current year; earlier years can be chosen (years that have not started yet are not offered).
 */
function ReportBookList({ studentId, currentYearId }: { studentId: string; currentYearId: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const [yearId, setYearId] = useState(currentYearId);
  const years = useQuery({
    queryKey: ["academic-years"],
    queryFn: () => api<{ items: AcademicYear[] }>("/api/v1/academic-years"),
    staleTime: 10 * 60_000,
  });
  const today = schoolToday();   // Cambodia date, not UTC (review minor 10)
  const choices = (years.data?.items ?? [])
    .filter((y) => y.startDate <= today || y.id === currentYearId)
    .sort((a, b) => b.startDate.localeCompare(a.startDate));
  const results = useQuery({
    queryKey: ["family-results", studentId, yearId],
    queryFn: () => api<ResultSummary[]>(`/api/v1/me/children/${studentId}/results`, { query: { academicYearId: yearId } }),
    retry: false,
  });
  return (
    <section className="space-y-2" aria-labelledby="report-books">
      <div className="flex items-center justify-between gap-2">
        <h2 id="report-books" className="text-muted-foreground text-sm font-medium">{t("family.reportBooks")}</h2>
        {choices.length > 1 && (
          <Select value={yearId} onValueChange={setYearId}>
            <SelectTrigger className="h-10 w-auto min-w-36" aria-label={t("communication.family.year")}>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {choices.map((y) => <SelectItem key={y.id} value={y.id}>{formatNumber(y.name, locale)}</SelectItem>)}
            </SelectContent>
          </Select>
        )}
      </div>
      {results.isPending && <Skeleton className="h-16 w-full rounded-xl" />}
      {results.isError && <p className="text-destructive text-sm">{errorText(results.error, t)}</p>}
      {results.data && results.data.length === 0 && (
        <Card className="p-4 text-center"><p className="text-muted-foreground text-sm">{t("family.noResults")}</p></Card>
      )}
      {results.data && results.data.length > 0 && (
        <ul className="space-y-2" aria-label={t("family.reportBooks")}>
          {results.data.map((r) => (
            <li key={r.resultId}>
              <Link href={familyBookHref(studentId, yearId, r)}
                className="focus-visible:ring-ring/50 block rounded-xl outline-none focus-visible:ring-3 active:scale-[0.99]">
                <Card className="hover:bg-muted/50 min-h-16 flex-row items-center gap-3 px-4 py-3 transition-colors">
                  <BookOpen className="text-muted-foreground size-5 shrink-0" aria-hidden />
                  <span className="min-w-0 flex-1">
                    <span className="block font-medium">{resultName(r, locale, t)}</span>
                    <span className="text-muted-foreground block text-sm">
                      {t("family.bookLine", {
                        average: formatNumber(Number(r.average).toFixed(2), locale),
                        rank: formatNumber(r.rank, locale), size: formatNumber(r.classSize, locale),
                      })}
                    </span>
                  </span>
                  <ChevronRight className="text-muted-foreground size-5 shrink-0" aria-hidden />
                </Card>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
