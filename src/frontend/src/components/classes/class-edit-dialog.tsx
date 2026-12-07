// req: FR-CLS-001 (edit class), FR-CLS-002 (homeroom teacher, also "none"), API-CLS-04 (PATCH with version)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, Pencil } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Controller, useForm } from "react-hook-form";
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
import { api, ApiError } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { toWesternDigits } from "@/lib/khmer";
import type { ClassDetail } from "@/lib/types";
import { CLASS_KEYS, NONE, ShiftSelect, StaffSelect, useSchoolStaff } from "./shared";

const FIELDS = ["name", "shift", "homeroomId", "room"] as const;

/** "Edit" button with the dialog that changes name, shift, homeroom teacher and room. */
export function ClassEditDialog({ cls }: { cls: ClassDetail }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const staff = useSchoolStaff(cls.schoolId, open);

  const schema = z.object({
    name: z.string().trim().min(1, t("common.required")).max(50),
    shift: z.string(),
    homeroomId: z.string(),
    room: z.string().max(30),
  });
  type Values = z.infer<typeof schema>;
  const initial = (): Values => ({
    name: cls.name,
    shift: cls.shift,
    homeroomId: cls.homeroomId ?? NONE,
    room: cls.room ?? "",
  });
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: initial() });
  const errors = form.formState.errors;

  const save = useMutation({
    mutationFn: (v: Values) => {
      const name = v.name.trim();
      const room = toWesternDigits(v.room).trim();
      const homeroom = v.homeroomId === NONE ? null : v.homeroomId;
      const body: Record<string, unknown> = { version: cls.version };
      if (name !== cls.name) body.name = name;
      if (v.shift !== cls.shift) body.shift = v.shift;
      // An empty room clears it (the backend stores blank as "no room").
      if (room !== (cls.room ?? "")) body.room = room;
      if (homeroom !== cls.homeroomId) {
        if (homeroom === null) body.clearHomeroom = true;
        else body.homeroomId = Number(homeroom);
      }
      if (Object.keys(body).length === 1) return Promise.resolve(cls);
      return api<ClassDetail>(`/api/v1/classes/${cls.id}`, { method: "PATCH", body });
    },
    onSuccess: (saved) => {
      client.setQueryData(CLASS_KEYS.detail(cls.id), saved);
      client.invalidateQueries({ queryKey: CLASS_KEYS.all });
      toast.success(t("common.saved"));
      setOpen(false);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "CLASS_NAME_TAKEN") {
        form.setError("name", { type: "server", message: e.message });
        return;
      }
      if (e instanceof ApiError && e.code === "TEACHER_NOT_IN_SCHOOL") {
        form.setError("homeroomId", { type: "server", message: e.message });
        return;
      }
      applyServerErrors(e, form.setError, FIELDS, t);
      // Someone else saved first: load their version so the next save can succeed.
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT") {
        client.invalidateQueries({ queryKey: CLASS_KEYS.detail(cls.id) });
      }
    },
  });

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (o) form.reset(initial()); }}>
      <DialogTrigger asChild>
        <Button variant="outline"><Pencil />{t("common.edit")}</Button>
      </DialogTrigger>
      <DialogContent className="max-h-[90dvh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{t("classes.editTitle")}</DialogTitle>
          <DialogDescription>{t("classes.editBody")}</DialogDescription>
        </DialogHeader>
        <form id="class-edit" onSubmit={form.handleSubmit((v) => save.mutate(v))} noValidate>
          <FieldGroup>
            <div className="grid gap-4 sm:grid-cols-2">
              <Field data-invalid={!!errors.name}>
                <FieldLabel htmlFor="edit-name">{t("classes.name")}</FieldLabel>
                <Input id="edit-name" aria-invalid={!!errors.name} {...form.register("name")} />
                <FieldError errors={[errors.name]} />
              </Field>
              <Field>
                <FieldLabel htmlFor="edit-shift">{t("classes.shift")}</FieldLabel>
                <Controller control={form.control} name="shift" render={({ field }) => (
                  <ShiftSelect id="edit-shift" value={field.value} onChange={field.onChange} />
                )} />
              </Field>
            </div>
            <Field data-invalid={!!errors.homeroomId}>
              <FieldLabel htmlFor="edit-homeroom">{t("classes.homeroom")}</FieldLabel>
              <Controller control={form.control} name="homeroomId" render={({ field }) => (
                <StaffSelect id="edit-homeroom" value={field.value} onChange={field.onChange}
                  // keep the current teacher visible while the staff list loads
                  staff={staff.data ?? (cls.homeroomId
                    ? [{ staffId: cls.homeroomId, nameKh: cls.homeroomName ?? "", nameLatin: null }]
                    : undefined)}
                  noneLabel={t("classes.noHomeroom")} invalid={!!errors.homeroomId} />
              )} />
              <FieldError errors={[errors.homeroomId]} />
            </Field>
            <Field>
              <FieldLabel htmlFor="edit-room">{t("classes.room")}</FieldLabel>
              <Input id="edit-room" {...form.register("room")} />
            </Field>
          </FieldGroup>
        </form>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
          <Button type="submit" form="class-edit" disabled={save.isPending}>
            {save.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
