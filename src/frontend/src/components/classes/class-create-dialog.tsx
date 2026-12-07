// req: FR-CLS-001 (create class), FR-CLS-002 (homeroom teacher), EXT-003 (track for grades 10–12), API-CLS-02
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Controller, useForm, useWatch } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { hasTracks, useGrades, useTracks } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import type { ClassDetail } from "@/lib/types";
import { CLASS_KEYS, NONE, ShiftSelect, StaffSelect, useSchoolStaff } from "./shared";

const FIELDS = ["gradeId", "trackId", "name", "shift", "homeroomId", "room"] as const;

/** "New class" button with its dialog. The class is created in {@code academicYearId}. */
export function ClassCreateDialog({ schoolId, academicYearId }: { schoolId: string; academicYearId: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const grades = useGrades();
  const tracks = useTracks();
  const staff = useSchoolStaff(schoolId, open);

  const required = t("common.required");
  const schema = z
    .object({
      gradeId: z.string().min(1, required),
      trackId: z.string(),
      name: z.string().trim().min(1, required).max(50),
      shift: z.string(),
      homeroomId: z.string(),
      room: z.string().max(30),
    })
    .superRefine((v, ctx) => {
      if (hasTracks(v.gradeId) && !v.trackId) ctx.addIssue({ code: "custom", path: ["trackId"], message: required });
    });
  type Values = z.infer<typeof schema>;
  const empty: Values = { gradeId: "", trackId: "", name: "", shift: "MORNING", homeroomId: NONE, room: "" };
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: empty });
  const gradeId = useWatch({ control: form.control, name: "gradeId" });
  const errors = form.formState.errors;

  const create = useMutation({
    mutationFn: (v: Values) =>
      api<ClassDetail>(`/api/v1/schools/${schoolId}/classes`, {
        method: "POST",
        idempotencyKey: newIdempotencyKey(),
        body: {
          academicYearId: Number(academicYearId),
          gradeId: Number(v.gradeId),
          trackId: hasTracks(v.gradeId) ? Number(v.trackId) : undefined,
          name: v.name.trim(),
          shift: v.shift,
          homeroomId: v.homeroomId === NONE ? undefined : Number(v.homeroomId),
          room: clean(v.room),
        },
      }),
    onSuccess: () => {
      toast.success(t("classes.created"));
      client.invalidateQueries({ queryKey: CLASS_KEYS.all });
      setOpen(false);
      form.reset(empty);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "CLASS_NAME_TAKEN") {
        form.setError("name", { type: "server", message: e.message });
      } else if (e instanceof ApiError && e.code === "TEACHER_NOT_IN_SCHOOL") {
        form.setError("homeroomId", { type: "server", message: e.message });
      } else {
        applyServerErrors(e, form.setError, FIELDS, t);
      }
    },
  });

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (!o) form.reset(empty); }}>
      <DialogTrigger asChild>
        <Button><Plus />{t("classes.new")}</Button>
      </DialogTrigger>
      <DialogContent className="max-h-[90dvh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{t("classes.newTitle")}</DialogTitle>
          <DialogDescription>{t("classes.newBody")}</DialogDescription>
        </DialogHeader>
        <form id="class-create" onSubmit={form.handleSubmit((v) => create.mutate(v))} noValidate>
          <FieldGroup>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field data-invalid={!!errors.gradeId}>
                <FieldLabel htmlFor="gradeId">{t("classes.grade")}</FieldLabel>
                <Controller control={form.control} name="gradeId" render={({ field }) => (
                  <Select value={field.value} onValueChange={(v) => { field.onChange(v); form.setValue("trackId", ""); }}>
                    <SelectTrigger id="gradeId" className="w-full" aria-invalid={!!errors.gradeId}>
                      <SelectValue placeholder={t("classes.choose")} />
                    </SelectTrigger>
                    <SelectContent>
                      {grades.data?.map((g) => <SelectItem key={g.id} value={g.id}>{nameOf(g, locale)}</SelectItem>)}
                    </SelectContent>
                  </Select>
                )} />
                <FieldError errors={[errors.gradeId]} />
              </Field>
              {hasTracks(gradeId) && (
                <Field data-invalid={!!errors.trackId}>
                  <FieldLabel htmlFor="trackId">{t("classes.track")}</FieldLabel>
                  <Controller control={form.control} name="trackId" render={({ field }) => (
                    <Select value={field.value} onValueChange={field.onChange}>
                      <SelectTrigger id="trackId" className="w-full" aria-invalid={!!errors.trackId}>
                        <SelectValue placeholder={t("classes.choose")} />
                      </SelectTrigger>
                      <SelectContent>
                        {tracks.data?.map((x) => <SelectItem key={x.id} value={x.id}>{nameOf(x, locale)}</SelectItem>)}
                      </SelectContent>
                    </Select>
                  )} />
                  <FieldError errors={[errors.trackId]} />
                </Field>
              )}
            </div>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field data-invalid={!!errors.name}>
                <FieldLabel htmlFor="name">{t("classes.name")}</FieldLabel>
                <Input id="name" aria-invalid={!!errors.name} placeholder={t("classes.namePlaceholder")}
                  {...form.register("name")} />
                <FieldError errors={[errors.name]} />
              </Field>
              <Field>
                <FieldLabel htmlFor="shift">{t("classes.shift")}</FieldLabel>
                <Controller control={form.control} name="shift" render={({ field }) => (
                  <ShiftSelect id="shift" value={field.value} onChange={field.onChange} />
                )} />
              </Field>
            </div>
            <Field data-invalid={!!errors.homeroomId}>
              <FieldLabel htmlFor="homeroomId">
                {t("classes.homeroom")} <span className="text-muted-foreground font-normal">({t("common.optional")})</span>
              </FieldLabel>
              <Controller control={form.control} name="homeroomId" render={({ field }) => (
                <StaffSelect id="homeroomId" staff={staff.data} value={field.value} onChange={field.onChange}
                  noneLabel={t("classes.noHomeroom")} invalid={!!errors.homeroomId} />
              )} />
              <FieldError errors={[errors.homeroomId]} />
            </Field>
            <Field>
              <FieldLabel htmlFor="room">
                {t("classes.room")} <span className="text-muted-foreground font-normal">({t("common.optional")})</span>
              </FieldLabel>
              <Input id="room" {...form.register("room")} />
            </Field>
          </FieldGroup>
        </form>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
          <Button type="submit" form="class-create" disabled={create.isPending}>
            {create.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.create")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
