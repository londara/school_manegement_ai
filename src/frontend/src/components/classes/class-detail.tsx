// req: FR-CLS-001..004, FR-CLS-006, API-CLS-03 (class details), S3-T08 (link to today's attendance); teachers (STUDENT_VIEW) see it read-only.
"use client";

import { ArrowLeft, CalendarCheck, Info } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { PageHeader } from "@/components/app/page-header";
import { useSchoolHref } from "@/components/app/school-choice";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { schoolToday } from "@/lib/attendance";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import { can } from "@/lib/menu";
import { ClassEditDialog } from "./class-edit-dialog";
import { ClassStudents } from "./class-students";
import { useAcademicNames, useClassDetail } from "./shared";
import { TeachingAssignments } from "./teaching-assignments";

/** The /classes/[id] screen: header with counts, Students and Teachers tabs. */
export function ClassDetailView({ id }: { id: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const href = useSchoolHref();
  const { data: me } = useMe();
  const names = useAcademicNames();
  const cls = useClassDetail(id);
  const editable = can(me, "CLASS_MANAGE");
  const back = editable ? href("/classes") : "/teaching";
  const c = cls.data;

  const facts = c
    ? [names.grade(c.gradeId), names.track(c.trackId), t(`classes.shifts.${c.shift}`),
      c.room ? `${t("classes.room")} ${formatNumber(c.room, locale)}` : ""].filter(Boolean).join(" · ")
    : undefined;

  return (
    <>
      <PageHeader
        title={c?.name ?? t("classes.details")}
        description={facts}
        actions={(
          <>
            <Button variant="outline" asChild><Link href={back}><ArrowLeft />{t("common.back")}</Link></Button>
            {c && can(me, "ATTENDANCE_TAKE") && (
              <Button asChild>
                <Link href={`/attendance/classes/${c.id}?date=${schoolToday()}`}>
                  <CalendarCheck />{t("attendance.today.take")}
                </Link>
              </Button>
            )}
            {c && editable && <ClassEditDialog key={c.version} cls={c} />}
          </>
        )}
      />
      {cls.isPending && <Skeleton className="h-96 w-full" />}
      {cls.isError && <p className="text-destructive">{errorText(cls.error, t)}</p>}
      {c && (
        <>
          <div className="flex flex-wrap gap-2 text-sm">
            <Badge variant="secondary" className="h-7 px-3 text-sm">
              {t("classes.studentCount", { count: formatNumber(c.students, locale) })}
            </Badge>
            <Badge variant="outline" className="h-7 px-3 text-sm">
              {t("classes.girlCount", { count: formatNumber(c.girls, locale) })}
            </Badge>
            <Badge variant="outline" className="h-7 px-3 text-sm">
              {t("classes.homeroom")}: {c.homeroomName ?? t("classes.noHomeroom")}
            </Badge>
          </div>
          {!editable && (
            <Alert><Info /><AlertDescription>{t("classes.viewOnly")}</AlertDescription></Alert>
          )}
          <Tabs defaultValue="students">
            <TabsList className="h-10! w-full sm:w-fit">
              <TabsTrigger value="students" className="px-4">{t("classes.tabs.students")}</TabsTrigger>
              <TabsTrigger value="teachers" className="px-4">{t("classes.tabs.teachers")}</TabsTrigger>
            </TabsList>
            <TabsContent value="students"><ClassStudents cls={c} editable={editable} /></TabsContent>
            <TabsContent value="teachers"><TeachingAssignments cls={c} editable={editable} /></TabsContent>
          </Tabs>
        </>
      )}
    </>
  );
}
