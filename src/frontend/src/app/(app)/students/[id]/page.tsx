// req: FR-STU-001/002/004/005, API-STU-04 (details), API-STU-05 (edit, ID change history), API-STU-06..09
//      (guardians), BR-009 (class S data only with permission)
"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeft } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useParams } from "next/navigation";
import { PageHeader } from "@/components/app/page-header";
import { useSchoolHref } from "@/components/app/school-choice";
import { GuardiansPanel } from "@/components/people/guardians-panel";
import { StudentForm, studentKey } from "@/components/people/student-form";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { Student } from "@/lib/types";

export default function StudentPage() {
  const t = useTranslations();
  const locale = useAppLocale();
  const href = useSchoolHref();
  const { id } = useParams<{ id: string }>();
  const { data: me } = useMe();
  const canEdit = can(me, "STUDENT_EDIT");
  const student = useQuery({ queryKey: studentKey(id), queryFn: () => api<Student>(`/api/v1/students/${id}`) });
  const s = student.data;
  return (
    <>
      <PageHeader
        title={s?.nameKh ?? t("people.students.title")}
        description={s && (
          <span className="flex flex-wrap items-center gap-2">
            <span className="font-mono">{formatNumber(s.studentCode, locale)}</span>
            {s.temporary && <Badge variant="outline">{t("people.students.temporary")}</Badge>}
            <span>{t("people.students.class")}: {s.className ?? t("people.students.noClass")}</span>
          </span>
        )}
        actions={<Button variant="outline" asChild><Link href={href("/students")}><ArrowLeft />{t("common.back")}</Link></Button>}
      />
      {student.isPending && <Skeleton className="h-96 w-full" />}
      {student.isError && <p className="text-destructive">{errorText(student.error, t)}</p>}
      {s && (
        <div className="grid gap-6 xl:grid-cols-[1fr_24rem]">
          <StudentForm key={s.version} student={s} readOnly={!canEdit} />
          <div><GuardiansPanel studentId={s.id} canEdit={canEdit} /></div>
        </div>
      )}
    </>
  );
}
