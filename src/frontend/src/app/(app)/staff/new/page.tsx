// req: FR-ADM-004, API-STF-03 (new staff member, optional login with one-time temporary password)
"use client";

import { ArrowLeft } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { StaffForm } from "@/components/people/staff-form";
import { Button } from "@/components/ui/button";

export default function NewStaffPage() {
  const t = useTranslations();
  const schoolId = useSchoolId();
  const href = useSchoolHref();
  return (
    <>
      <PageHeader
        title={t("people.staff.new")}
        actions={<Button variant="outline" asChild><Link href={href("/staff")}><ArrowLeft />{t("common.back")}</Link></Button>}
      />
      <SchoolChoice />
      {schoolId && <StaffForm key={schoolId} schoolId={schoolId} />}
    </>
  );
}
