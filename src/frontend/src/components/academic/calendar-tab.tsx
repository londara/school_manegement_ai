// req: FR-ADM-006 (semesters + assessment periods), API-CAL-03 (semesters), API-CAL-04/05 (assessment periods)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, Lock, Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { Controller, useForm, useWatch } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import {
  Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { ACADEMIC_KEYS, useYearCalendar, useYears } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { formatDate, formatNumber } from "@/lib/khmer";
import type { AcademicYear, Semester, YearCalendar } from "@/lib/types";
import { monthName, suggestPeriodNames } from "./months";
import { OptionSelect, pickYear, StateRows, useAcademicAccess } from "./shared";

/** Saves the {semesters, periods} answer of a create call into the calendar cache. */
function useStoreCalendar(yearId: string) {
  const client = useQueryClient();
  return (calendar: YearCalendar) => {
    client.setQueryData(ACADEMIC_KEYS.calendar(yearId), calendar);
    client.invalidateQueries({ queryKey: ACADEMIC_KEYS.calendar(yearId) });
  };
}

/** 학기 추가 / Dialog that adds semester 1 or 2 to a year. */
function NewSemesterDialog({ year, semesters }: { year: AcademicYear; semesters: Semester[] }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const store = useStoreCalendar(year.id);
  const [open, setOpen] = useState(false);
  const required = t("common.required");
  const schema = z.object({
    number: z.enum(["1", "2"], required),
    startDate: z.string().min(1, required),
    endDate: z.string().min(1, required),
  }).refine((v) => !v.startDate || !v.endDate || v.endDate > v.startDate,
    { path: ["endDate"], message: t("academic.endAfterStart") });
  type Values = z.infer<typeof schema>;
  const free = semesters.some((s) => s.number === 1) ? "2" : "1";
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { number: free, startDate: "", endDate: "" } });

  const create = useMutation({
    mutationFn: (v: Values) => api<YearCalendar>(`/api/v1/academic-years/${year.id}/semesters`, {
      method: "POST",
      idempotencyKey: newIdempotencyKey(),
      body: { number: Number(v.number), startDate: v.startDate, endDate: v.endDate },
    }),
    onSuccess: (calendar) => {
      store(calendar);
      toast.success(t("common.saved"));
      setOpen(false);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "DUPLICATE_CODE" && e.errors.length === 0) {
        form.setError("number", { type: "server", message: e.message });
      } else {
        applyServerErrors(e, form.setError, ["number", "startDate", "endDate"], t);
      }
    },
  });
  const errors = form.formState.errors;
  const reset = () => form.reset({ number: free, startDate: "", endDate: "" });

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (o) reset(); }}>
      <DialogTrigger asChild>
        <Button variant="outline" size="sm" disabled={semesters.length >= 2}><Plus />{t("academic.newSemester")}</Button>
      </DialogTrigger>
      <DialogContent>
        <form onSubmit={form.handleSubmit((v) => create.mutate(v))} noValidate className="grid gap-4">
          <DialogHeader>
            <DialogTitle>{t("academic.newSemester")}</DialogTitle>
            <DialogDescription>
              {t("academic.semesterHelp", {
                start: formatDate(year.startDate, locale), end: formatDate(year.endDate, locale),
              })}
            </DialogDescription>
          </DialogHeader>
          <FieldGroup>
            <Field data-invalid={!!errors.number}>
              <FieldLabel htmlFor="sem-number">{t("academic.semester")}</FieldLabel>
              <Controller control={form.control} name="number" render={({ field }) => (
                <OptionSelect id="sem-number" value={field.value} onChange={field.onChange} invalid={!!errors.number}
                  options={["1", "2"].map((n) => ({ value: n, label: t("academic.semesterN", { number: formatNumber(n, locale) }) }))} />
              )} />
              <FieldError errors={[errors.number]} />
            </Field>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field data-invalid={!!errors.startDate}>
                <FieldLabel htmlFor="sem-start">{t("academic.startDate")}</FieldLabel>
                <Input id="sem-start" type="date" min={year.startDate} max={year.endDate}
                  aria-invalid={!!errors.startDate} {...form.register("startDate")} />
                <FieldError errors={[errors.startDate]} />
              </Field>
              <Field data-invalid={!!errors.endDate}>
                <FieldLabel htmlFor="sem-end">{t("academic.endDate")}</FieldLabel>
                <Input id="sem-end" type="date" min={year.startDate} max={year.endDate}
                  aria-invalid={!!errors.endDate} {...form.register("endDate")} />
                <FieldError errors={[errors.endDate]} />
              </Field>
            </div>
          </FieldGroup>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
            <Button type="submit" disabled={create.isPending}>
              {create.isPending && <LoaderCircle className="animate-spin" />}
              {t("common.create")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

const PERIOD_FIELDS = ["semesterId", "periodType", "month", "nameKh", "nameEn"] as const;

/** 평가 기간 추가 / Dialog that adds a monthly test or a semester exam. */
function NewPeriodDialog({ yearId, semesters }: { yearId: string; semesters: Semester[] }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const store = useStoreCalendar(yearId);
  const [open, setOpen] = useState(false);
  const required = t("common.required");
  const schema = z.object({
    semesterId: z.string().min(1, required),
    periodType: z.enum(["MONTHLY_TEST", "SEMESTER_EXAM"]),
    month: z.string(),
    nameKh: z.string().trim().min(1, required).max(100),
    nameEn: z.string().trim().min(1, required).max(100),
  }).refine((v) => v.periodType !== "MONTHLY_TEST" || !!v.month, { path: ["month"], message: required });
  type Values = z.infer<typeof schema>;
  const blank: Values = { semesterId: semesters[0]?.id ?? "", periodType: "MONTHLY_TEST", month: "", nameKh: "", nameEn: "" };
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: blank });
  const periodType = useWatch({ control: form.control, name: "periodType" });
  const suggested = useRef<{ nameKh: string; nameEn: string }>(undefined);

  /** Fills both names from type / month / semester unless the user already typed them. */
  const suggest = () => {
    const v = form.getValues();
    const number = semesters.find((s) => s.id === v.semesterId)?.number;
    const names = suggestPeriodNames(v.periodType, v.month ? Number(v.month) : undefined, number);
    if (!names) return;
    // Replace a name only while it is empty or still the previous suggestion (never what the user typed).
    for (const key of ["nameKh", "nameEn"] as const) {
      if (!v[key] || v[key] === suggested.current?.[key]) form.setValue(key, names[key]);
    }
    suggested.current = names;
  };

  const create = useMutation({
    mutationFn: (v: Values) => api<YearCalendar>(`/api/v1/academic-years/${yearId}/assessment-periods`, {
      method: "POST",
      idempotencyKey: newIdempotencyKey(),
      body: {
        semesterId: Number(v.semesterId),
        periodType: v.periodType,
        month: v.periodType === "MONTHLY_TEST" ? Number(v.month) : undefined,
        nameKh: v.nameKh.trim(),
        nameEn: v.nameEn.trim(),
      },
    }),
    onSuccess: (calendar) => {
      store(calendar);
      toast.success(t("common.saved"));
      setOpen(false);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "DUPLICATE_CODE" && e.errors.length === 0) {
        form.setError(form.getValues("periodType") === "MONTHLY_TEST" ? "month" : "periodType",
          { type: "server", message: e.message });
      } else {
        applyServerErrors(e, form.setError, PERIOD_FIELDS, t);
      }
    },
  });
  const errors = form.formState.errors;

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (o) { form.reset(blank); suggested.current = undefined; } }}>
      <DialogTrigger asChild>
        <Button variant="outline" size="sm" disabled={semesters.length === 0}><Plus />{t("academic.newPeriod")}</Button>
      </DialogTrigger>
      <DialogContent>
        <form onSubmit={form.handleSubmit((v) => create.mutate(v))} noValidate className="grid gap-4">
          <DialogHeader>
            <DialogTitle>{t("academic.newPeriod")}</DialogTitle>
            <DialogDescription>{t("academic.periodHelp")}</DialogDescription>
          </DialogHeader>
          <FieldGroup>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field data-invalid={!!errors.semesterId}>
                <FieldLabel htmlFor="period-semester">{t("academic.semester")}</FieldLabel>
                <Controller control={form.control} name="semesterId" render={({ field }) => (
                  <OptionSelect id="period-semester" value={field.value} invalid={!!errors.semesterId}
                    onChange={(v) => { field.onChange(v); suggest(); }}
                    options={semesters.map((s) => ({
                      value: s.id, label: t("academic.semesterN", { number: formatNumber(s.number, locale) }),
                    }))} />
                )} />
                <FieldError errors={[errors.semesterId]} />
              </Field>
              <Field data-invalid={!!errors.periodType}>
                <FieldLabel htmlFor="period-type">{t("academic.periodType")}</FieldLabel>
                <Controller control={form.control} name="periodType" render={({ field }) => (
                  <OptionSelect id="period-type" value={field.value} invalid={!!errors.periodType}
                    onChange={(v) => { field.onChange(v); suggest(); }}
                    options={[
                      { value: "MONTHLY_TEST", label: t("academic.type.MONTHLY_TEST") },
                      { value: "SEMESTER_EXAM", label: t("academic.type.SEMESTER_EXAM") },
                    ]} />
                )} />
                <FieldError errors={[errors.periodType]} />
              </Field>
            </div>
            {periodType === "MONTHLY_TEST" && (
              <Field data-invalid={!!errors.month}>
                <FieldLabel htmlFor="period-month">{t("academic.month")}</FieldLabel>
                <Controller control={form.control} name="month" render={({ field }) => (
                  <OptionSelect id="period-month" value={field.value} invalid={!!errors.month}
                    onChange={(v) => { field.onChange(v); suggest(); }}
                    options={Array.from({ length: 12 }, (_, i) => ({ value: String(i + 1), label: monthName(i + 1, locale) }))} />
                )} />
                <FieldError errors={[errors.month]} />
              </Field>
            )}
            <Field data-invalid={!!errors.nameKh}>
              <FieldLabel htmlFor="period-nameKh">{t("academic.nameKh")}</FieldLabel>
              <Input id="period-nameKh" lang="km" aria-invalid={!!errors.nameKh} {...form.register("nameKh")} />
              <FieldError errors={[errors.nameKh]} />
            </Field>
            <Field data-invalid={!!errors.nameEn}>
              <FieldLabel htmlFor="period-nameEn">{t("academic.nameEn")}</FieldLabel>
              <Input id="period-nameEn" lang="en" aria-invalid={!!errors.nameEn} {...form.register("nameEn")} />
              <FieldError errors={[errors.nameEn]} />
            </Field>
          </FieldGroup>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
            <Button type="submit" disabled={create.isPending}>
              {create.isPending && <LoaderCircle className="animate-spin" />}
              {t("common.create")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

/** 학사 일정 탭 / Calendar tab: semesters and assessment periods of one year. */
export function CalendarTab() {
  const t = useTranslations();
  const locale = useAppLocale();
  const access = useAcademicAccess();
  const years = useYears();
  const [chosen, setChosen] = useState<string>();
  const yearId = pickYear(years.data, chosen);
  const year = years.data?.find((y) => y.id === yearId);
  const calendar = useYearCalendar(yearId);
  const semesters = calendar.data?.semesters ?? [];
  const periods = calendar.data?.periods ?? [];
  const semesterLabel = (id: string) => {
    const s = semesters.find((x) => x.id === id);
    return s ? t("academic.semesterN", { number: formatNumber(s.number, locale) }) : "";
  };
  // While no year is chosen yet, tables show the years query state (loading / empty).
  const state = yearId ? calendar : years;

  return (
    <div className="grid gap-4">
      <div className="grid gap-2 sm:flex sm:items-center">
        <label htmlFor="cal-year" className="text-sm font-medium">{t("academic.year")}</label>
        <OptionSelect id="cal-year" value={yearId} onChange={setChosen} className="w-full sm:w-48"
          options={(years.data ?? []).map((y) => ({
            value: y.id,
            label: formatNumber(y.name, locale) + (y.current ? ` · ${t("academic.current")}` : ""),
          }))} />
      </div>

      <Card className="py-0">
        <CardHeader className="flex flex-row items-center justify-between gap-2 pt-6">
          <CardTitle>{t("academic.semesters")}</CardTitle>
          {access.calendar && year && <NewSemesterDialog year={year} semesters={semesters} />}
        </CardHeader>
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("academic.semester")}</TableHead>
              <TableHead>{t("academic.startDate")}</TableHead>
              <TableHead>{t("academic.endDate")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            <StateRows query={state} colSpan={3} empty={semesters.length === 0} />
            {semesters.map((s) => (
              <TableRow key={s.id}>
                <TableCell className="font-medium">{semesterLabel(s.id)}</TableCell>
                <TableCell>{formatDate(s.startDate, locale)}</TableCell>
                <TableCell>{formatDate(s.endDate, locale)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>

      <Card className="py-0">
        <CardHeader className="flex flex-row items-center justify-between gap-2 pt-6">
          <CardTitle>{t("academic.periods")}</CardTitle>
          {access.calendar && yearId && <NewPeriodDialog yearId={yearId} semesters={semesters} />}
        </CardHeader>
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("academic.periodName")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("academic.periodType")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("academic.month")}</TableHead>
              <TableHead className="text-right">{t("academic.semester")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            <StateRows query={state} colSpan={4} empty={periods.length === 0} />
            {periods.map((p) => (
              <TableRow key={p.id}>
                <TableCell>
                  <div className="flex items-center gap-1.5 font-medium">
                    {nameOf(p, locale)}
                    {p.locked && (
                      <Badge variant="outline" title={t("academic.locked")}>
                        <Lock aria-hidden />
                        <span className="sr-only">{t("academic.locked")}</span>
                      </Badge>
                    )}
                  </div>
                  <div className="text-muted-foreground text-xs sm:hidden">{t(`academic.type.${p.periodType}`)}</div>
                </TableCell>
                <TableCell className="hidden sm:table-cell">{t(`academic.type.${p.periodType}`)}</TableCell>
                <TableCell className="hidden sm:table-cell">{monthName(p.month, locale) || "—"}</TableCell>
                <TableCell className="text-right">{semesterLabel(p.semesterId)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>
    </div>
  );
}
