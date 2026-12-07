// req: FR-ADM-004, API-STF-07 (staff Excel import as a background job, error report)
"use client";

import { ArrowLeft } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { ImportPanel } from "@/components/people/import-panel";
import { Button } from "@/components/ui/button";

export default function StaffImportPage() {
  const t = useTranslations();
  const schoolId = useSchoolId();
  const href = useSchoolHref();
  return (
    <>
      <PageHeader
        title={t("people.staff.importTitle")}
        actions={<Button variant="outline" asChild><Link href={href("/staff")}><ArrowLeft />{t("common.back")}</Link></Button>}
      />
      <SchoolChoice />
      {schoolId && (
        <ImportPanel key={schoolId} templatePath="/api/v1/staff/import-template"
          startPath={`/api/v1/schools/${schoolId}/staff/import`} resultKeys={["staff"]} listKey="staff" />
      )}
    </>
  );
}
