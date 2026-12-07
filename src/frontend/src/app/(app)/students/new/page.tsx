// req: FR-STU-001, API-STU-03 (new student, temporary ID when empty, duplicate check BR-001)
"use client";

import { ArrowLeft } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { StudentForm } from "@/components/people/student-form";
import { Button } from "@/components/ui/button";

export default function NewStudentPage() {
  const t = useTranslations();
  const schoolId = useSchoolId();
  const href = useSchoolHref();
  return (
    <>
      <PageHeader
        title={t("people.students.new")}
        actions={<Button variant="outline" asChild><Link href={href("/students")}><ArrowLeft />{t("common.back")}</Link></Button>}
      />
      <SchoolChoice />
      {schoolId && <StudentForm key={schoolId} schoolId={schoolId} />}
    </>
  );
}
