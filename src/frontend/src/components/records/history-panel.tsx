// req: FR-STU-006/007 (history Grade 1 → 12 with sources, prior years), FR-RES-006 (national exams),
//      API-STU-11 (timeline), API-TRF-05 (certificates), API-TRF-07 (prior years), API-NEX-01/02 (exam results)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Award, LoaderCircle, Pencil, Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState, type ReactNode } from "react";
import { Controller, useForm } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { CodeSelect, TextField, formatDay } from "@/components/people/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { useYears } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { applyServerErrors, errorText } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import type {
  Certificate,
  CertificateType,
  ExamResult,
  ExamType,
  PriorResult,
  PriorYear,
  Student,
  Timeline,
} from "@/lib/types";

const RESULTS: PriorResult[] = ["PROMOTED", "REPEAT", "GRADUATED", "DROPPED_OUT"];
const CERTIFICATE_TYPES: CertificateType[] = [
  "PRIMARY_COMPLETION", "LOWER_SECONDARY_DIPLOMA", "UPPER_SECONDARY_DIPLOMA", "OTHER",
];
export const EXAM_TYPES: ExamType[] = ["GRADE_9", "GRADE_12"];
export const EXAM_GRADES = ["A", "B", "C", "D", "E", "F"];
const GRADES = Array.from({ length: 12 }, (_, i) => String(i + 1));
const YEAR_PATTERN = /^\d{4}-\d{4}$/;

/** Query keys of the history tab. */
export const HISTORY_KEYS = {
  timeline: (studentId: string) => ["history", studentId] as const,
  prior: (studentId: string) => ["history", studentId, "prior"] as const,
  exams: (studentId: string) => ["history", studentId, "exams"] as const,
};

/** A school year typed with Khmer or Western digits ("២០១៩-២០២០") as the API wants it. */
const yearValue = (v: string) => toWesternDigits(v.trim()).replace(/\s/g, "");

function FormDialog({ title, open, onClose, formId, pending, children }: {
  title: string;
  open: boolean;
  onClose: () => void;
  formId: string;
  pending: boolean;
  children: ReactNode;
}) {
  const t = useTranslations();
  return (
    <Dialog open={open} onOpenChange={(o) => { if (!o) onClose(); }}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription className="sr-only">{title}</DialogDescription>
        </DialogHeader>
        {children}
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button type="submit" form={formId} disabled={pending}>
            {pending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

// ---------------------------------------------------------------------------------------------- prior years

const PRIOR_FIELDS = ["academicYear", "gradeId", "schoolName", "result", "average", "note"] as const;

function usePriorSchema() {
  const t = useTranslations();
  const required = t("common.required");
  const invalid = t("common.invalid");
  return z.object({
    academicYear: z.string().refine((v) => !!v.trim(), required).refine((v) => !v.trim() || YEAR_PATTERN.test(yearValue(v)), invalid),
    gradeId: z.string().min(1, required),
    schoolName: z.string().max(200),
    result: z.string(),
    average: z.string().refine((v) => {
      const s = toWesternDigits(v.trim());
      return !s || (/^\d{1,3}(\.\d{1,2})?$/.test(s) && Number(s) <= 100);
    }, invalid),
    note: z.string().max(300),
  });
}
type PriorValues = z.infer<ReturnType<typeof usePriorSchema>>;

function PriorYearDialog({ studentId, record, open, onClose }: {
  studentId: string;
  record: PriorYear | null;
  open: boolean;
  onClose: () => void;
}) {
  const t = useTranslations();
  const client = useQueryClient();
  const schema = usePriorSchema();
  const form = useForm<PriorValues>({
    resolver: zodResolver(schema),
    values: {
      academicYear: record?.academicYear ?? "",
      gradeId: record ? String(record.gradeId) : "",
      schoolName: record?.schoolName ?? "",
      result: record?.result ?? "",
      average: record?.average ?? "",
      note: record?.note ?? "",
    },
  });
  const save = useMutation({
    mutationFn: (v: PriorValues) => {
      const body = {
        academicYear: yearValue(v.academicYear),
        gradeId: Number(v.gradeId),
        schoolName: clean(v.schoolName),
        result: v.result || undefined,
        average: clean(toWesternDigits(v.average)),
        note: clean(v.note),
        version: record?.version,
      };
      const base = `/api/v1/students/${studentId}/prior-education`;
      return record
        ? api<PriorYear>(`${base}/${record.priorEducationId}`, { method: "PUT", body })
        : api<PriorYear>(base, { method: "POST", body });
    },
    onSuccess: () => {
      client.invalidateQueries({ queryKey: HISTORY_KEYS.timeline(studentId) });
      toast.success(t("records.history.saved"));
      onClose();
    },
    onError: (e) => {
      applyServerErrors(e, form.setError, PRIOR_FIELDS, t);
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT") {
        client.invalidateQueries({ queryKey: HISTORY_KEYS.timeline(studentId) });
      }
    },
  });
  const errors = form.formState.errors;
  return (
    <FormDialog open={open} onClose={onClose} formId="prior-year" pending={save.isPending}
      title={record ? t("records.history.editPrior", { year: record.academicYear }) : t("records.history.addPrior")}>
      <form id="prior-year" noValidate onSubmit={form.handleSubmit((v) => save.mutate(v))}>
        <FieldGroup>
          <div className="grid gap-6 sm:grid-cols-2">
            <TextField id="py-year" label={t("records.history.academicYear")} hint={t("records.history.academicYearHint")}
              error={errors.academicYear} {...form.register("academicYear")} />
            <Controller control={form.control} name="gradeId" render={({ field }) => (
              <CodeSelect id="py-grade" label={t("people.students.grade")} value={field.value} onChange={field.onChange}
                options={GRADES} error={errors.gradeId} optionLabel={(g) => t("records.grade", { grade: g })} />
            )} />
          </div>
          <TextField id="py-school" label={t("records.history.school")} optional hint={t("records.history.schoolHint")}
            error={errors.schoolName} {...form.register("schoolName")} />
          <div className="grid gap-6 sm:grid-cols-2">
            <Controller control={form.control} name="result" render={({ field }) => (
              <CodeSelect id="py-result" label={t("records.history.result")} optional value={field.value}
                onChange={field.onChange} options={RESULTS} error={errors.result}
                optionLabel={(r) => t(`records.history.results.${r}` as "records.history.results.PROMOTED")} />
            )} />
            <TextField id="py-average" label={t("records.history.averageLabel")} optional inputMode="decimal"
              error={errors.average} {...form.register("average")} />
          </div>
          <TextField id="py-note" label={t("records.history.note")} optional error={errors.note} {...form.register("note")} />
        </FieldGroup>
      </form>
    </FormDialog>
  );
}

// --------------------------------------------------------------------------------------------- certificates

const CERT_FIELDS = ["certificateType", "academicYear", "certificateNumber", "issuedOn", "note"] as const;

function useCertificateSchema() {
  const t = useTranslations();
  const required = t("common.required");
  const invalid = t("common.invalid");
  return z.object({
    certificateType: z.string().min(1, required),
    academicYear: z.string().refine((v) => !!v.trim(), required).refine((v) => !v.trim() || YEAR_PATTERN.test(yearValue(v)), invalid),
    certificateNumber: z.string().max(50),
    issuedOn: z.string(),
    note: z.string().max(300),
  });
}
type CertificateValues = z.infer<ReturnType<typeof useCertificateSchema>>;

function CertificateDialog({ studentId, record, open, onClose }: {
  studentId: string;
  record: Certificate | null;
  open: boolean;
  onClose: () => void;
}) {
  const t = useTranslations();
  const client = useQueryClient();
  const schema = useCertificateSchema();
  const form = useForm<CertificateValues>({
    resolver: zodResolver(schema),
    values: {
      certificateType: record?.certificateType ?? "",
      academicYear: record?.academicYear ?? "",
      certificateNumber: record?.certificateNumber ?? "",
      issuedOn: record?.issuedOn?.slice(0, 10) ?? "",
      note: record?.note ?? "",
    },
  });
  const save = useMutation({
    mutationFn: (v: CertificateValues) => {
      const body = {
        certificateType: v.certificateType,
        academicYear: yearValue(v.academicYear),
        certificateNumber: clean(v.certificateNumber),
        issuedOn: v.issuedOn || undefined,
        note: clean(v.note),
        version: record?.version,
      };
      const base = `/api/v1/students/${studentId}/certificates`;
      return record
        ? api<Certificate>(`${base}/${record.certificateId}`, { method: "PUT", body })
        : api<Certificate>(base, { method: "POST", body });
    },
    onSuccess: () => {
      client.invalidateQueries({ queryKey: HISTORY_KEYS.timeline(studentId) });
      toast.success(t("records.history.saved"));
      onClose();
    },
    onError: (e) => applyServerErrors(e, form.setError, CERT_FIELDS, t),
  });
  const errors = form.formState.errors;
  return (
    <FormDialog open={open} onClose={onClose} formId="certificate" pending={save.isPending}
      title={record ? t("records.history.editCertificate") : t("records.history.addCertificate")}>
      <form id="certificate" noValidate onSubmit={form.handleSubmit((v) => save.mutate(v))}>
        <FieldGroup>
          <Controller control={form.control} name="certificateType" render={({ field }) => (
            <CodeSelect id="ce-type" label={t("records.history.certificateType")} value={field.value}
              onChange={field.onChange} options={CERTIFICATE_TYPES} error={errors.certificateType}
              optionLabel={(c) => t(`records.history.certificateTypes.${c}` as "records.history.certificateTypes.OTHER")} />
          )} />
          <div className="grid gap-6 sm:grid-cols-2">
            <TextField id="ce-year" label={t("records.history.academicYear")} hint={t("records.history.academicYearHint")}
              error={errors.academicYear} {...form.register("academicYear")} />
            <TextField id="ce-issued" type="date" label={t("records.history.issuedOn")} optional error={errors.issuedOn}
              {...form.register("issuedOn")} />
          </div>
          <TextField id="ce-number" label={t("records.history.certificateNumber")} optional
            error={errors.certificateNumber} {...form.register("certificateNumber")} />
          <TextField id="ce-note" label={t("records.history.note")} optional error={errors.note} {...form.register("note")} />
        </FieldGroup>
      </form>
    </FormDialog>
  );
}

// ------------------------------------------------------------------------------------------ national exams

const EXAM_FIELDS = ["academicYearId", "examType", "candidateNumber", "totalScore", "overallGrade"] as const;

function useExamSchema() {
  const t = useTranslations();
  const required = t("common.required");
  const invalid = t("common.invalid");
  return z.object({
    academicYearId: z.string().min(1, required),
    examType: z.string().min(1, required),
    candidateNumber: z.string().max(30),
    totalScore: z.string().refine((v) => !v.trim() || /^\d{1,3}(\.\d{1,2})?$/.test(toWesternDigits(v.trim())), invalid),
    overallGrade: z.string().min(1, required),
    passed: z.boolean(),
  });
}
type ExamValues = z.infer<ReturnType<typeof useExamSchema>>;

/** Adds or edits one national exam result of a student, entered by the school the exam was sat from. */
export function ExamDialog({ schoolId, studentCode, record, open, onClose, onSaved }: {
  schoolId: string;
  studentCode: string;
  record: ExamResult | null;
  open: boolean;
  onClose: () => void;
  onSaved: () => void;
}) {
  const t = useTranslations();
  const years = useYears();
  const schema = useExamSchema();
  const form = useForm<ExamValues>({
    resolver: zodResolver(schema),
    values: {
      academicYearId: record?.academicYearId ?? years.data?.find((y) => y.current)?.id ?? "",
      examType: record?.examType ?? "",
      candidateNumber: record?.candidateNumber ?? "",
      totalScore: record?.totalScore ?? "",
      overallGrade: record?.overallGrade ?? "",
      passed: record?.passed ?? true,
    },
  });
  const save = useMutation({
    mutationFn: (v: ExamValues) => {
      const body = {
        studentCode,
        academicYearId: Number(v.academicYearId),
        examType: v.examType,
        candidateNumber: clean(v.candidateNumber),
        totalScore: clean(toWesternDigits(v.totalScore)),
        overallGrade: v.overallGrade,
        passed: v.passed,
        version: record?.version,
      };
      return record
        ? api<ExamResult>(`/api/v1/national-exams/${record.examResultId}`, { method: "PUT", body })
        : api<ExamResult>(`/api/v1/schools/${schoolId}/national-exams`, { method: "POST", body });
    },
    onSuccess: () => {
      toast.success(t("records.history.saved"));
      onSaved();
      onClose();
    },
    onError: (e) => applyServerErrors(e, form.setError, EXAM_FIELDS, t),
  });
  const errors = form.formState.errors;
  return (
    <FormDialog open={open} onClose={onClose} formId="exam-result" pending={save.isPending}
      title={record ? t("records.exams.editResult") : t("records.exams.addResult")}>
      <form id="exam-result" noValidate onSubmit={form.handleSubmit((v) => save.mutate(v))}>
        <FieldGroup>
          <div className="grid gap-6 sm:grid-cols-2">
            <Controller control={form.control} name="examType" render={({ field }) => (
              <CodeSelect id="ex-type" label={t("records.exams.examType")} value={field.value} onChange={field.onChange}
                options={EXAM_TYPES} error={errors.examType} disabled={!!record}
                optionLabel={(c) => t(`records.exams.examTypes.${c}` as "records.exams.examTypes.GRADE_9")} />
            )} />
            <Controller control={form.control} name="academicYearId" render={({ field }) => (
              <CodeSelect id="ex-year" label={t("records.exams.academicYear")} value={field.value}
                onChange={field.onChange} options={(years.data ?? []).map((y) => y.id)} error={errors.academicYearId}
                disabled={!!record} optionLabel={(id) => years.data?.find((y) => y.id === id)?.name ?? id} />
            )} />
          </div>
          <div className="grid gap-6 sm:grid-cols-2">
            <Controller control={form.control} name="overallGrade" render={({ field }) => (
              <CodeSelect id="ex-grade" label={t("records.exams.overallGrade")} value={field.value}
                onChange={(g) => { field.onChange(g); form.setValue("passed", g !== "F"); }}
                options={EXAM_GRADES} error={errors.overallGrade} optionLabel={(g) => g} />
            )} />
            <TextField id="ex-total" label={t("records.exams.totalScore")} optional inputMode="decimal"
              error={errors.totalScore} {...form.register("totalScore")} />
          </div>
          <TextField id="ex-candidate" label={t("records.exams.candidateNumber")} optional
            error={errors.candidateNumber} {...form.register("candidateNumber")} />
          <Controller control={form.control} name="passed" render={({ field }) => (
            <Field orientation="horizontal">
              <Checkbox id="ex-passed" checked={field.value} onCheckedChange={(c) => field.onChange(c === true)} />
              <FieldLabel htmlFor="ex-passed">{t("records.exams.passed")}</FieldLabel>
            </Field>
          )} />
        </FieldGroup>
      </form>
    </FormDialog>
  );
}

// ---------------------------------------------------------------------------------------------------- panel

function Section({ title, action, children }: { title: string; action?: ReactNode; children: ReactNode }) {
  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between gap-2">
        <CardTitle>{title}</CardTitle>
        {action}
      </CardHeader>
      <CardContent>{children}</CardContent>
    </Card>
  );
}

/**
 * 이력 탭. The student's history: every school year from Grade 1 (entered by hand or in the system, with the
 * source shown), transfers, national exams and certificates. With {@code canEdit}: add and edit prior years,
 * certificates and this school's exam results.
 */
export function HistoryPanel({ student, canEdit }: { student: Student; canEdit: boolean }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const id = student.id;
  const timeline = useQuery({ queryKey: HISTORY_KEYS.timeline(id), queryFn: () => api<Timeline>(`/api/v1/students/${id}/history`) });
  // the records with their versions, only needed to edit
  const prior = useQuery({
    queryKey: HISTORY_KEYS.prior(id),
    queryFn: () => api<PriorYear[]>(`/api/v1/students/${id}/prior-education`),
    enabled: canEdit,
  });
  const exams = useQuery({
    queryKey: HISTORY_KEYS.exams(id),
    queryFn: () => api<ExamResult[]>(`/api/v1/students/${id}/national-exams`),
    enabled: canEdit,
  });
  const [priorEdit, setPriorEdit] = useState<PriorYear | "new" | null>(null);
  const [certEdit, setCertEdit] = useState<Certificate | "new" | null>(null);
  const [examEdit, setExamEdit] = useState<ExamResult | "new" | null>(null);
  const num = (v: string | number) => formatNumber(v, locale);

  if (timeline.isPending) return <Skeleton className="h-64 w-full" />;
  if (timeline.isError) return <p className="text-destructive">{errorText(timeline.error, t)}</p>;
  const h = timeline.data;
  const addButton = (label: string, onClick: () => void) => canEdit && (
    <Button size="sm" variant="outline" onClick={onClick}><Plus />{label}</Button>
  );

  return (
    <div className="grid gap-6">
      <Section title={t("records.history.years")} action={addButton(t("records.history.addPrior"), () => setPriorEdit("new"))}>
        {h.years.length === 0 && <p className="text-muted-foreground text-sm">{t("records.history.noYears")}</p>}
        <ol className="relative space-y-4 border-s ps-6">
          {h.years.map((y) => {
            const record = y.source === "PRIOR" ? prior.data?.find((p) => p.priorEducationId === y.sourceId) : undefined;
            return (
              <li key={`${y.source}-${y.sourceId}`} className="relative">
                <span className="bg-primary absolute -start-[1.85rem] top-1.5 size-3 rounded-full" aria-hidden />
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-medium">{num(y.academicYear)}</span>
                  {y.gradeId !== null && <span>{t("records.grade", { grade: num(y.gradeId) })}</span>}
                  {y.className && <span className="text-muted-foreground">({y.className})</span>}
                  <Badge variant={y.source === "PRIOR" ? "outline" : "secondary"}>
                    {t(`records.history.sources.${y.source}` as "records.history.sources.PRIOR")}
                  </Badge>
                  {y.repeater && <Badge variant="outline">{t("records.history.repeater")}</Badge>}
                  {record && (
                    <Button variant="ghost" size="icon-sm" aria-label={t("records.history.editPrior", { year: y.academicYear })}
                      onClick={() => setPriorEdit(record)}><Pencil /></Button>
                  )}
                </div>
                <div className="text-muted-foreground flex flex-wrap gap-x-3 text-sm">
                  {y.schoolName && <span>{y.schoolName}</span>}
                  {y.result
                    ? <span>{t(`records.history.results.${y.result}` as "records.history.results.PROMOTED")}</span>
                    : y.status && <span>{t(`records.history.statuses.${y.status}` as "records.history.statuses.ACTIVE")}</span>}
                  {y.average && <span>{t("records.history.average", { value: num(y.average) })}</span>}
                </div>
              </li>
            );
          })}
        </ol>
      </Section>

      {h.transfers.length > 0 && (
        <Section title={t("records.history.transfers")}>
          <ul className="divide-y">
            {h.transfers.map((tr) => (
              <li key={tr.transferId} className="flex flex-wrap items-center gap-2 py-2 text-sm">
                <span className="font-medium">{formatDay(tr.requestedOn, locale)}</span>
                <span>{tr.fromSchoolName ?? t("records.transfers.outside")} → {tr.toSchoolName ?? t("records.transfers.outside")}</span>
                <Badge variant="outline">{t(`records.transfers.statuses.${tr.status}` as "records.transfers.statuses.ACCEPTED")}</Badge>
                {tr.transferLetterNo && <span className="text-muted-foreground">{num(tr.transferLetterNo)}</span>}
              </li>
            ))}
          </ul>
        </Section>
      )}

      <Section title={t("records.history.exams")} action={addButton(t("records.exams.addResult"), () => setExamEdit("new"))}>
        {h.nationalExams.length === 0 && <p className="text-muted-foreground text-sm">{t("records.history.noExams")}</p>}
        <ul className="divide-y">
          {h.nationalExams.map((e) => {
            const record = exams.data?.find((x) => x.examResultId === e.examResultId && x.schoolId === student.schoolId);
            return (
              <li key={e.examResultId} className="flex flex-wrap items-center gap-2 py-2 text-sm">
                <span className="font-medium">{t(`records.exams.examTypes.${e.examType}` as "records.exams.examTypes.GRADE_9")}</span>
                <span>{num(e.academicYear)}</span>
                {e.overallGrade && <Badge variant="secondary">{e.overallGrade}</Badge>}
                <Badge variant={e.passed ? "default" : "destructive"}>
                  {e.passed ? t("records.exams.passed") : t("records.exams.failed")}
                </Badge>
                {e.totalScore && <span>{t("records.exams.totalScore")}: {num(e.totalScore)}</span>}
                {e.schoolName && <span className="text-muted-foreground">{e.schoolName}</span>}
                {canEdit && record && (
                  <Button variant="ghost" size="icon-sm" aria-label={t("records.exams.editResult")}
                    onClick={() => setExamEdit(record)}><Pencil /></Button>
                )}
              </li>
            );
          })}
        </ul>
      </Section>

      <Section title={t("records.history.certificates")}
        action={addButton(t("records.history.addCertificate"), () => setCertEdit("new"))}>
        {h.certificates.length === 0 && <p className="text-muted-foreground text-sm">{t("records.history.noCertificates")}</p>}
        <ul className="divide-y">
          {h.certificates.map((c) => (
            <li key={c.certificateId} className="flex flex-wrap items-center gap-2 py-2 text-sm">
              <Award className="size-4" aria-hidden />
              <span className="font-medium">
                {t(`records.history.certificateTypes.${c.certificateType}` as "records.history.certificateTypes.OTHER")}
              </span>
              {c.academicYear && <span>{num(c.academicYear)}</span>}
              {c.certificateNumber && <span className="text-muted-foreground">{num(c.certificateNumber)}</span>}
              {c.issuedOn && <span className="text-muted-foreground">{formatDay(c.issuedOn, locale)}</span>}
              {canEdit && (
                <Button variant="ghost" size="icon-sm" aria-label={t("records.history.editCertificate")}
                  onClick={() => setCertEdit(c)}><Pencil /></Button>
              )}
            </li>
          ))}
        </ul>
      </Section>

      {canEdit && (
        <>
          <PriorYearDialog studentId={id} open={priorEdit !== null} record={priorEdit === "new" ? null : priorEdit}
            onClose={() => setPriorEdit(null)} />
          <CertificateDialog studentId={id} open={certEdit !== null} record={certEdit === "new" ? null : certEdit}
            onClose={() => setCertEdit(null)} />
          <ExamDialog schoolId={student.schoolId} studentCode={student.studentCode} open={examEdit !== null}
            record={examEdit === "new" ? null : examEdit} onClose={() => setExamEdit(null)}
            onSaved={() => client.invalidateQueries({ queryKey: HISTORY_KEYS.timeline(id) })} />
        </>
      )}
    </div>
  );
}
