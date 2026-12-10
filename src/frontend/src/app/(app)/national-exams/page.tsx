// req: FR-RES-006, API-NEX-01 (enter / import, by the school the exam was sat from), API-NEX-03 (pass list) — S7-T10
"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolHref, useSchoolId } from "@/components/app/school-choice";
import { ImportPanel } from "@/components/people/import-panel";
import { EXAM_TYPES } from "@/components/records/history-panel";
import { Badge } from "@/components/ui/badge";
import { Card, CardContent } from "@/components/ui/card";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useYears } from "@/hooks/use-academic";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { ExamResult, ExamType } from "@/lib/types";

type PassList = { sat: number; passed: number; female: number; results: ExamResult[] };

function Results({ schoolId, canEdit }: { schoolId: string; canEdit: boolean }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const href = useSchoolHref();
  const client = useQueryClient();
  const years = useYears();
  const [picked, setPicked] = useState<string>();
  const [examType, setExamType] = useState<ExamType>("GRADE_9");
  const yearId = picked ?? years.data?.find((y) => y.current)?.id ?? years.data?.[0]?.id;
  const key = ["national-exams", schoolId, yearId, examType];
  const list = useQuery({
    queryKey: key,
    queryFn: () => api<PassList>(`/api/v1/schools/${schoolId}/national-exams`, { query: { academicYearId: yearId, examType } }),
    enabled: !!yearId,
  });
  const num = (v: string | number) => formatNumber(v, locale);
  return (
    <div className="grid gap-4">
      <div className="grid grid-cols-2 gap-2 sm:flex">
        <Select value={yearId ?? ""} onValueChange={setPicked}>
          <SelectTrigger className="w-full sm:w-44" aria-label={t("records.exams.academicYear")}><SelectValue /></SelectTrigger>
          <SelectContent>
            {years.data?.map((y) => <SelectItem key={y.id} value={y.id}>{num(y.name)}</SelectItem>)}
          </SelectContent>
        </Select>
        <Select value={examType} onValueChange={(v) => setExamType(v as ExamType)}>
          <SelectTrigger className="w-full sm:w-56" aria-label={t("records.exams.examType")}><SelectValue /></SelectTrigger>
          <SelectContent>
            {EXAM_TYPES.map((e) => (
              <SelectItem key={e} value={e}>{t(`records.exams.examTypes.${e}` as "records.exams.examTypes.GRADE_9")}</SelectItem>
            ))}
          </SelectContent>
        </Select>
      </div>
      {list.isPending && <Skeleton className="h-32 w-full" />}
      {list.isError && <p className="text-destructive">{errorText(list.error, t)}</p>}
      {list.data && (
        <>
          <dl className="grid grid-cols-3 gap-2 sm:max-w-md">
            {([["sat", list.data.sat], ["passedCount", list.data.passed], ["female", list.data.female]] as const).map(([k, v]) => (
              <Card key={k} className="py-3"><CardContent>
                <dt className="text-muted-foreground text-sm">{t(`records.exams.${k}`)}</dt>
                <dd className="text-2xl font-semibold">{num(v)}</dd>
              </CardContent></Card>
            ))}
          </dl>
          <Card className="py-0">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("records.exams.student")}</TableHead>
                  <TableHead className="hidden sm:table-cell">{t("records.exams.candidateNumber")}</TableHead>
                  <TableHead>{t("records.exams.overallGrade")}</TableHead>
                  <TableHead className="hidden sm:table-cell">{t("records.exams.totalScore")}</TableHead>
                  <TableHead className="text-right">{t("records.exams.passed")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {list.data.results.length === 0 && (
                  <TableRow><TableCell colSpan={5} className="text-muted-foreground py-8 text-center">{t("records.exams.none")}</TableCell></TableRow>
                )}
                {list.data.results.map((r) => (
                  <TableRow key={r.examResultId}>
                    <TableCell className="whitespace-normal">
                      <Link href={href(`/students/${r.studentId}`)} className="font-medium hover:underline">{r.nameKh}</Link>
                      <div className="text-muted-foreground font-mono text-xs">{num(r.studentCode)}</div>
                    </TableCell>
                    <TableCell className="hidden sm:table-cell">{r.candidateNumber ? num(r.candidateNumber) : "—"}</TableCell>
                    <TableCell>{r.overallGrade}</TableCell>
                    <TableCell className="hidden sm:table-cell">{r.totalScore ? num(r.totalScore) : "—"}</TableCell>
                    <TableCell className="text-right">
                      <Badge variant={r.passed ? "default" : "destructive"}>
                        {r.passed ? t("records.exams.passed") : t("records.exams.failed")}
                      </Badge>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Card>
        </>
      )}
      {canEdit && yearId && (
        <ImportPanel key={`${yearId}-${examType}`} templatePath="/api/v1/national-exams/import-template"
          startPath={`/api/v1/schools/${schoolId}/national-exams/import`}
          extraBody={{ academicYearId: Number(yearId), examType }} resultKeys={["added", "replaced"]}
          listKey={["national-exams", schoolId]} hint={t("records.import.examsHint")}
          onSucceeded={() => client.invalidateQueries({ queryKey: ["history"] })} />
      )}
    </div>
  );
}

export default function NationalExamsPage() {
  const t = useTranslations();
  const schoolId = useSchoolId();
  const { data: me } = useMe();
  return (
    <>
      <PageHeader title={t("records.exams.title")} description={t("records.exams.description")} />
      <SchoolChoice />
      {schoolId && <Results key={schoolId} schoolId={schoolId} canEdit={can(me, "STUDENT_EDIT")} />}
    </>
  );
}
