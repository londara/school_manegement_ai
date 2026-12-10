// req: FR-STU-003, API-STU-12 (student Excel import job), API-STU-13 (template), BR-001 (duplicates), API-TRF-08 (prior years, S7-T10)
"use client";

import { ArrowLeft } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { ImportPanel } from "@/components/people/import-panel";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";

export default function StudentImportPage() {
  const t = useTranslations();
  const schoolId = useSchoolId();
  const href = useSchoolHref();
  const [confirmDuplicates, setConfirmDuplicates] = useState(false);
  return (
    <>
      <PageHeader
        title={t("people.students.importTitle")}
        actions={<Button variant="outline" asChild><Link href={href("/students")}><ArrowLeft />{t("common.back")}</Link></Button>}
      />
      <SchoolChoice />
      {schoolId && (
        <ImportPanel key={schoolId} templatePath="/api/v1/students/import-template"
          startPath={`/api/v1/schools/${schoolId}/students/import`}
          extraBody={{ confirmDuplicates }} resultKeys={["students", "guardians", "enrollments"]} listKey="students">
          <Field orientation="horizontal">
            <Checkbox id="confirmDuplicates" checked={confirmDuplicates}
              onCheckedChange={(c) => setConfirmDuplicates(c === true)} />
            <FieldContent>
              <FieldLabel htmlFor="confirmDuplicates">{t("people.students.confirmDuplicates")}</FieldLabel>
              <FieldDescription>{t("people.students.confirmDuplicatesHint")}</FieldDescription>
            </FieldContent>
          </Field>
        </ImportPanel>
      )}
      {schoolId && (
        <section className="mt-6 grid gap-2">
          <h2 className="text-lg font-semibold">{t("records.import.priorTitle")}</h2>
          <ImportPanel key={`prior-${schoolId}`} inputId="prior-import-file" templatePath="/api/v1/prior-education/import-template"
            startPath={`/api/v1/schools/${schoolId}/prior-education/import`} resultKeys={["added", "replaced"]}
            listKey={["history"]} hint={t("records.import.priorHint")} />
        </section>
      )}
    </>
  );
}
