// req: S1-T15, FR-ORG-001, API-SCH-03 (super admin creates schools)
"use client";

import { useTranslations } from "next-intl";
import { PageHeader } from "@/components/app/page-header";
import { SchoolForm } from "@/components/app/school-form";

export default function NewSchoolPage() {
  const t = useTranslations("schools");
  return (
    <>
      <PageHeader title={t("new")} />
      <SchoolForm />
    </>
  );
}
