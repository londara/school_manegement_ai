// req: NFR-USE-03 (teacher home, phone-first: 360 px, large touch targets), FR-CLS-006, API-CLS-12 (/me/teaching), S3-T08 (take attendance from here)
"use client";

import { useQuery } from "@tanstack/react-query";
import { BookOpen, CalendarCheck, ChevronRight, Star, Users } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { useYears } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { schoolToday } from "@/lib/attendance";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { TeacherHome as Home, TeachingClass } from "@/lib/types";
import { isNoCurrentYear, useAcademicNames } from "./shared";

/** "My classes": one large card per class the teacher teaches, homeroom class first. */
export function TeacherHome() {
  const t = useTranslations();
  const locale = useAppLocale();
  const years = useYears();
  const home = useQuery({
    queryKey: ["me-teaching"],
    queryFn: () => api<Home>("/api/v1/me/teaching"),
    retry: false,
  });
  const year = years.data?.find((y) => y.id === home.data?.academicYearId);
  // Homeroom first (the server already sorts so; keep it stable here too).
  const classes = [...(home.data?.classes ?? [])].sort((a, b) => Number(b.homeroom) - Number(a.homeroom));

  return (
    <div className="mx-auto w-full max-w-2xl space-y-4">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight">{t("classes.myClasses")}</h1>
        <p className="text-muted-foreground text-sm">
          {year ? formatNumber(t("classes.yearLabel", { name: year.name }), locale) : t("classes.myClassesBody")}
        </p>
      </div>

      {home.isPending && (
        <div className="space-y-3">
          {Array.from({ length: 3 }, (_, i) => <Skeleton key={i} className="h-28 w-full rounded-xl" />)}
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
        <ul className="space-y-3" aria-label={t("classes.myClasses")}>
          {classes.map((c) => <ClassCard key={c.classId} c={c} />)}
        </ul>
      )}
    </div>
  );
}

function ClassCard({ c }: { c: TeachingClass }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const names = useAcademicNames();
  return (
    <li>
      <Link href={`/classes/${c.classId}`}
        className="focus-visible:ring-ring/50 block rounded-xl outline-none focus-visible:ring-3 active:scale-[0.99]">
        <Card className="hover:bg-muted/50 gap-3 p-4 transition-colors">
          <div className="flex items-start gap-3">
            <div className="min-w-0 flex-1 space-y-1">
              {c.homeroom && (
                <Badge><Star aria-hidden />{t("classes.homeroomBadge")}</Badge>
              )}
              <div className="text-xl leading-tight font-semibold">
                {c.className}
              </div>
              <div className="text-muted-foreground text-sm">{names.grade(c.gradeId)}</div>
            </div>
            <ChevronRight className="text-muted-foreground mt-1 size-6 shrink-0" aria-hidden />
          </div>
          <div className="flex items-center gap-2 text-sm">
            <Users className="text-muted-foreground size-4" aria-hidden />
            {t("classes.studentCount", { count: formatNumber(c.students, locale) })}
          </div>
          {c.subjects.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {c.subjects.map((s) => (
                <Badge key={s.subjectId} variant="secondary" className="h-7 px-2.5 text-sm">{nameOf(s, locale)}</Badge>
              ))}
            </div>
          )}
        </Card>
      </Link>
      {/* S3-T08: one tap from "My classes" to today's attendance sheet */}
      <Button asChild variant="secondary" className="mt-2 h-11 w-full text-base">
        <Link href={`/attendance/classes/${c.classId}?date=${schoolToday()}`}>
          <CalendarCheck />{t("attendance.today.take")}
        </Link>
      </Button>
    </li>
  );
}
