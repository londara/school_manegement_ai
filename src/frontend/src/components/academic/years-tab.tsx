// req: FR-ADM-005 (academic years), BR-030 (exactly one current year), API-CAL-01 (list/create), API-CAL-02 (set current)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { ConfirmButton } from "@/components/app/dialogs";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import {
  Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { ACADEMIC_KEYS, useYears } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors, toastError } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import { formatDate, formatNumber } from "@/lib/khmer";
import type { AcademicYear } from "@/lib/types";
import { StateRows, useAcademicAccess } from "./shared";

const YEAR_NAME = /^\d{4}-\d{4}$/;
const FIELDS = ["name", "startDate", "endDate"] as const;
/** Business codes that belong to one field of the form (shown under it instead of a toast). */
const CODE_FIELD: Record<string, (typeof FIELDS)[number]> = {
  ACADEMIC_YEAR_OVERLAP: "startDate",
  INVALID_DATE_RANGE: "endDate",
  DUPLICATE_CODE: "name",
};

/** 학년도 생성 대화상자 / Dialog that creates an academic year. */
function NewYearDialog() {
  const t = useTranslations();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const required = t("common.required");
  const schema = z.object({
    name: z.string().refine((v) => YEAR_NAME.test(clean(v) ?? ""), t("academic.yearNameHint")),
    startDate: z.string().min(1, required),
    endDate: z.string().min(1, required),
  }).refine((v) => !v.startDate || !v.endDate || v.endDate > v.startDate,
    { path: ["endDate"], message: t("academic.endAfterStart") });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { name: "", startDate: "", endDate: "" } });

  const create = useMutation({
    mutationFn: (v: Values) => api<AcademicYear>("/api/v1/academic-years", {
      method: "POST",
      idempotencyKey: newIdempotencyKey(),
      body: { name: clean(v.name), startDate: v.startDate, endDate: v.endDate },
    }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ACADEMIC_KEYS.years });
      toast.success(t("common.saved"));
      form.reset();
      setOpen(false);
    },
    onError: (e) => {
      const field = e instanceof ApiError && e.errors.length === 0 ? CODE_FIELD[e.code] : undefined;
      if (field) form.setError(field, { type: "server", message: e.message });
      else applyServerErrors(e, form.setError, FIELDS, t);
    },
  });
  const errors = form.formState.errors;

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (!o) form.reset(); }}>
      <DialogTrigger asChild>
        <Button><Plus />{t("academic.newYear")}</Button>
      </DialogTrigger>
      <DialogContent>
        <form onSubmit={form.handleSubmit((v) => create.mutate(v))} noValidate className="grid gap-4">
          <DialogHeader>
            <DialogTitle>{t("academic.newYear")}</DialogTitle>
            <DialogDescription>{t("academic.newYearHelp")}</DialogDescription>
          </DialogHeader>
          <FieldGroup>
            <Field data-invalid={!!errors.name}>
              <FieldLabel htmlFor="year-name">{t("academic.yearName")}</FieldLabel>
              <Input id="year-name" inputMode="numeric" placeholder="2025-2026" aria-invalid={!!errors.name}
                {...form.register("name")} />
              <FieldError errors={[errors.name]} />
            </Field>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field data-invalid={!!errors.startDate}>
                <FieldLabel htmlFor="year-start">{t("academic.startDate")}</FieldLabel>
                <Input id="year-start" type="date" aria-invalid={!!errors.startDate} {...form.register("startDate")} />
                <FieldError errors={[errors.startDate]} />
              </Field>
              <Field data-invalid={!!errors.endDate}>
                <FieldLabel htmlFor="year-end">{t("academic.endDate")}</FieldLabel>
                <Input id="year-end" type="date" aria-invalid={!!errors.endDate} {...form.register("endDate")} />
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

/** 학년도 탭 / Years tab: list, create, set the current year. */
export function YearsTab() {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const access = useAcademicAccess();
  const years = useYears();
  const rows = years.data ?? [];

  const setCurrent = useMutation({
    mutationFn: (id: string) => api<AcademicYear>(`/api/v1/academic-years/${id}/set-current`, { method: "POST" }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ACADEMIC_KEYS.years });
      toast.success(t("common.saved"));
    },
    onError: (e) => toastError(e, t),
  });

  return (
    <div className="grid gap-4">
      <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
        <p className="text-muted-foreground">{t("academic.yearsHelp")}</p>
        {access.calendar && <NewYearDialog />}
      </div>
      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("academic.yearName")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("academic.startDate")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("academic.endDate")}</TableHead>
              <TableHead className="text-right">{t("common.status")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            <StateRows query={years} colSpan={4} empty={rows.length === 0} />
            {rows.map((y) => (
              <TableRow key={y.id}>
                <TableCell>
                  <div className="font-medium">{formatNumber(y.name, locale)}</div>
                  <div className="text-muted-foreground text-xs sm:hidden">
                    {formatDate(y.startDate, locale)} – {formatDate(y.endDate, locale)}
                  </div>
                </TableCell>
                <TableCell className="hidden sm:table-cell">{formatDate(y.startDate, locale)}</TableCell>
                <TableCell className="hidden sm:table-cell">{formatDate(y.endDate, locale)}</TableCell>
                <TableCell className="text-right">
                  {y.current ? (
                    <Badge>{t("academic.current")}</Badge>
                  ) : access.calendar ? (
                    <ConfirmButton
                      title={t("academic.setCurrentConfirm", { name: formatNumber(y.name, locale) })}
                      onConfirm={() => setCurrent.mutate(y.id)}
                      trigger={
                        <Button variant="outline" size="sm" disabled={setCurrent.isPending}>
                          {t("academic.setCurrent")}
                        </Button>
                      }
                    />
                  ) : null}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>
    </div>
  );
}
