// req: S3-T08, NFR-USE-03 (teacher phone-first), FR-ATT-001, API-CLS-12 — "Today": the teacher's classes, one tap to
// the attendance sheet of today.
"use client";

import { useQuery } from "@tanstack/react-query";
import { BookOpen, CalendarCheck, Star, Users } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { Badge } from "@/components/ui/badge";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { schoolToday } from "@/lib/attendance";
import { errorText } from "@/lib/errors";
import { formatDate, formatNumber } from "@/lib/khmer";
import type { TeacherHome } from "@/lib/types";
import { isNoCurrentYear, useAcademicNames } from "../classes/shared";

/** One large card per class the teacher teaches (homeroom first), each opening today's sheet. */
export function TodayClasses() {
  const t = useTranslations();
  const locale = useAppLocale();
  const names = useAcademicNames();
  const today = schoolToday();
  const home = useQuery({
    queryKey: ["me-teaching"],
    queryFn: () => api<TeacherHome>("/api/v1/me/teaching"),
    retry: false,
  });
  const classes = [...(home.data?.classes ?? [])].sort((a, b) => Number(b.homeroom) - Number(a.homeroom));

  return (
    <div className="mx-auto w-full max-w-2xl space-y-4">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight">{t("attendance.today.title")}</h1>
        <p className="text-muted-foreground text-sm">
          {formatDate(today, locale)} · {t("attendance.today.body")}
        </p>
      </div>
      {home.isPending && (
        <div className="space-y-3">
          {Array.from({ length: 3 }, (_, i) => <Skeleton key={i} className="h-24 w-full rounded-xl" />)}
        </div>
      )}
      {home.isError && (
        <Card className="p-6 text-center">
          <p className={isNoCurrentYear(home.error) ? "text-muted-foreground" : "text-destructive"}>
            {isNoCurrentYear(home.error) ? t("classes.noCurrentYear") : errorText(home.error, t)}
          </p>
        </Card>
      )}
      {home.isSuccess && classes.length === 0 && (
        <Card className="items-center gap-3 p-8 text-center">
          <BookOpen className="text-muted-foreground size-10" aria-hidden />
          <p className="text-muted-foreground">{t("classes.noTeachingClasses")}</p>
        </Card>
      )}
      {classes.length > 0 && (
        <ul className="space-y-3" aria-label={t("attendance.today.title")}>
          {classes.map((c) => (
            <li key={c.classId}>
              <Link href={`/attendance/classes/${c.classId}?date=${today}`}
                className="focus-visible:ring-ring/50 block rounded-xl outline-none focus-visible:ring-3 active:scale-[0.99]">
                <Card className="hover:bg-muted/50 flex-row items-center gap-3 p-4 transition-colors">
                  <div className="min-w-0 flex-1 space-y-1">
                    {c.homeroom && <Badge><Star aria-hidden />{t("classes.homeroomBadge")}</Badge>}
                    <div className="text-xl leading-tight font-semibold">{c.className}</div>
                    <div className="text-muted-foreground flex items-center gap-2 text-sm">
                      <span>{names.grade(c.gradeId)}</span>
                      <Users className="size-4" aria-hidden />
                      <span>{t("classes.studentCount", { count: formatNumber(c.students, locale) })}</span>
                    </div>
                  </div>
                  <span className="bg-primary text-primary-foreground flex h-11 shrink-0 items-center gap-1.5 rounded-lg px-3 text-sm font-medium">
                    <CalendarCheck className="size-4" aria-hidden />
                    {t("attendance.today.take")}
                  </span>
                </Card>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
