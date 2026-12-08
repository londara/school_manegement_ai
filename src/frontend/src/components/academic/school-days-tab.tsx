// req: S3-T05/T09, BR-024, API-CAL-08 (read), API-CAL-09 (school week: nationwide SYSTEM_ADMIN; holidays: nationwide
// CALENDAR_MANAGE) — the school week and the national holidays. School roles read only.
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient, type UseQueryResult } from "@tanstack/react-query";
import { LoaderCircle, Plus, Trash2 } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { ConfirmButton } from "@/components/app/dialogs";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import {
  Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors, toastError } from "@/lib/errors";
import { formatDate } from "@/lib/khmer";
import type { Holiday, SchoolCalendar } from "@/lib/types";
import { StateRows, useAcademicAccess } from "./shared";

const DAYS = [1, 2, 3, 4, 5, 6, 7] as const;
export const SCHOOL_DAYS_KEY = ["school-days"] as const;

/** 수업 요일·공휴일 탭 / School week and holidays. */
export function SchoolDaysTab() {
  const calendar = useQuery({
    queryKey: SCHOOL_DAYS_KEY,
    queryFn: () => api<SchoolCalendar>("/api/v1/school-days"),
    staleTime: 60 * 60 * 1000,
  });
  return (
    <div className="grid gap-4">
      {calendar.data && <WeekCard key={calendar.data.weekDays.join(",")} weekDays={calendar.data.weekDays} />}
      <HolidaysCard query={calendar} />
    </div>
  );
}

function WeekCard({ weekDays }: { weekDays: number[] }) {
  const t = useTranslations();
  const client = useQueryClient();
  const access = useAcademicAccess();
  const [days, setDays] = useState<number[]>(weekDays);
  const changed = [...days].sort().join(",") !== [...weekDays].sort().join(",");
  const save = useMutation({
    mutationFn: () => api<SchoolCalendar>("/api/v1/school-days/week", {
      method: "PUT",
      body: { weekDays: [...days].sort() },
    }),
    onSuccess: (cal) => {
      client.setQueryData(SCHOOL_DAYS_KEY, cal);
      toast.success(t("attendance.days.weekSaved"));
    },
    onError: (e) => toastError(e, t),
  });
  const toggle = (d: number, on: boolean) => setDays((list) => (on ? [...list, d] : list.filter((x) => x !== d)));

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("attendance.days.weekTitle")}</CardTitle>
        <CardDescription>{t("attendance.days.weekBody")}</CardDescription>
      </CardHeader>
      <CardContent className="space-y-4">
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          {DAYS.map((d) => (
            <div key={d} className="flex items-center gap-2">
              <Checkbox id={`weekday-${d}`} checked={days.includes(d)} disabled={!access.calendar}
                onCheckedChange={(v) => toggle(d, v === true)} />
              <Label htmlFor={`weekday-${d}`}>{t(`attendance.days.weekdays.${d}`)}</Label>
            </div>
          ))}
        </div>
        {days.length === 0 && <p className="text-destructive text-sm">{t("attendance.days.weekEmpty")}</p>}
        {access.calendar && (
          <Button onClick={() => save.mutate()} disabled={!changed || days.length === 0 || save.isPending}>
            {save.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        )}
      </CardContent>
    </Card>
  );
}

function HolidaysCard({ query }: { query: UseQueryResult<SchoolCalendar> }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const access = useAcademicAccess();
  const holidays = [...(query.data?.holidays ?? [])].sort((a, b) => a.date.localeCompare(b.date));
  const remove = useMutation({
    mutationFn: (h: Holiday) => api<void>(`/api/v1/holidays/${h.id}`, { method: "DELETE" }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: SCHOOL_DAYS_KEY });
      toast.success(t("attendance.days.deleted"));
    },
    onError: (e) => toastError(e, t),
  });

  return (
    <Card>
      <CardHeader className="flex flex-row items-start justify-between gap-2">
        <div className="space-y-1.5">
          <CardTitle>{t("attendance.days.holidays")}</CardTitle>
          <CardDescription>{t("attendance.days.holidaysBody")}</CardDescription>
        </div>
        {access.holidays && <NewHolidayDialog />}
      </CardHeader>
      <CardContent>
        <div className="overflow-x-auto rounded-md border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("attendance.days.date")}</TableHead>
                <TableHead>{t("attendance.month.name")}</TableHead>
                {access.holidays && <TableHead className="w-12"><span className="sr-only">{t("common.actions")}</span></TableHead>}
              </TableRow>
            </TableHeader>
            <TableBody>
              <StateRows query={query} colSpan={access.holidays ? 3 : 2} empty={!!query.data && holidays.length === 0} />
              {holidays.map((h) => (
                <TableRow key={h.id}>
                  <TableCell className="whitespace-nowrap">{formatDate(h.date, locale)}</TableCell>
                  <TableCell>{nameOf(h, locale)}</TableCell>
                  {access.holidays && (
                    <TableCell>
                      <ConfirmButton destructive title={t("attendance.days.confirmDelete", { name: nameOf(h, locale) })}
                        onConfirm={() => remove.mutate(h)}
                        trigger={(
                          <Button variant="ghost" size="icon" aria-label={`${t("common.delete")} ${nameOf(h, locale)}`}>
                            <Trash2 />
                          </Button>
                        )} />
                    </TableCell>
                  )}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      </CardContent>
    </Card>
  );
}

function NewHolidayDialog() {
  const t = useTranslations();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const required = t("common.required");
  const schema = z.object({
    date: z.string().min(1, required),
    nameKh: z.string().trim().min(1, required).max(150),
    nameEn: z.string().trim().min(1, required).max(150),
  });
  type Values = z.infer<typeof schema>;
  const empty: Values = { date: "", nameKh: "", nameEn: "" };
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: empty });
  const create = useMutation({
    mutationFn: (v: Values) => api<Holiday>("/api/v1/holidays", {
      method: "POST", idempotencyKey: newIdempotencyKey(), body: v,
    }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: SCHOOL_DAYS_KEY });
      toast.success(t("attendance.days.added"));
      setOpen(false);
    },
    onError: (e) => applyServerErrors(e, form.setError, ["date", "nameKh", "nameEn"], t),
  });
  const errors = form.formState.errors;

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (o) form.reset(empty); }}>
      <DialogTrigger asChild>
        <Button variant="outline" size="sm"><Plus />{t("attendance.days.addHoliday")}</Button>
      </DialogTrigger>
      <DialogContent>
        <form onSubmit={form.handleSubmit((v) => create.mutate(v))} noValidate className="grid gap-4">
          <DialogHeader>
            <DialogTitle>{t("attendance.days.addHoliday")}</DialogTitle>
            <DialogDescription>{t("attendance.days.addHolidayBody")}</DialogDescription>
          </DialogHeader>
          <FieldGroup>
            <Field data-invalid={!!errors.date}>
              <FieldLabel htmlFor="holiday-date">{t("attendance.days.date")}</FieldLabel>
              <Input id="holiday-date" type="date" aria-invalid={!!errors.date} {...form.register("date")} />
              <FieldError errors={[errors.date]} />
            </Field>
            <Field data-invalid={!!errors.nameKh}>
              <FieldLabel htmlFor="holiday-nameKh">{t("attendance.days.nameKh")}</FieldLabel>
              <Input id="holiday-nameKh" aria-invalid={!!errors.nameKh} {...form.register("nameKh")} />
              <FieldError errors={[errors.nameKh]} />
            </Field>
            <Field data-invalid={!!errors.nameEn}>
              <FieldLabel htmlFor="holiday-nameEn">{t("attendance.days.nameEn")}</FieldLabel>
              <Input id="holiday-nameEn" aria-invalid={!!errors.nameEn} {...form.register("nameEn")} />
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
