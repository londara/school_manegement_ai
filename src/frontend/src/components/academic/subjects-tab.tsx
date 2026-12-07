// req: FR-ADM-007 (subject master), API-CUR-01 (list/create), API-CUR-02 (PATCH with version; never deleted, only inactive)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, Pencil, Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { ActiveBadge } from "@/components/app/status";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import {
  Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { ACADEMIC_KEYS, useSubjects } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors, toastError } from "@/lib/errors";
import { changed, clean } from "@/lib/form-values";
import type { Subject } from "@/lib/types";
import { StateRows, useAcademicAccess } from "./shared";

const SUBJECT_CODE = /^[A-Za-z0-9_]{2,30}$/;
const FIELDS = ["code", "nameKh", "nameEn"] as const;

/** 과목 생성/수정 대화상자 / Create ({@code subject} absent) or rename a subject. */
function SubjectDialog({ subject, open, onOpenChange }: {
  subject?: Subject;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const t = useTranslations();
  const client = useQueryClient();
  const required = t("common.required");
  const schema = z.object({
    code: z.string().refine((v) => !!subject || SUBJECT_CODE.test(clean(v) ?? ""), t("academic.subjectCodeHint")),
    nameKh: z.string().trim().min(1, required).max(200),
    nameEn: z.string().trim().min(1, required).max(200),
  });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { code: subject?.code ?? "", nameKh: subject?.nameKh ?? "", nameEn: subject?.nameEn ?? "" },
  });

  const save = useMutation({
    mutationFn: (v: Values) => {
      const names = { nameKh: v.nameKh.trim(), nameEn: v.nameEn.trim() };
      if (!subject) {
        return api<Subject>("/api/v1/subjects", {
          method: "POST",
          idempotencyKey: newIdempotencyKey(),
          body: { code: clean(v.code)!.toUpperCase(), ...names },
        });
      }
      const patch = changed(names, { nameKh: subject.nameKh, nameEn: subject.nameEn });
      if (Object.keys(patch).length === 0) return Promise.resolve(subject);
      return api<Subject>(`/api/v1/subjects/${subject.id}`, { method: "PATCH", body: { version: subject.version, ...patch } });
    },
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ACADEMIC_KEYS.subjects });
      toast.success(t("common.saved"));
      onOpenChange(false);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "DUPLICATE_CODE" && e.errors.length === 0 && !subject) {
        form.setError("code", { type: "server", message: e.message });
        return;
      }
      applyServerErrors(e, form.setError, FIELDS, t);
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT") {
        client.invalidateQueries({ queryKey: ACADEMIC_KEYS.subjects });
      }
    },
  });
  const errors = form.formState.errors;
  const title = subject ? t("academic.editSubject") : t("academic.newSubject");

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent>
        <form onSubmit={form.handleSubmit((v) => save.mutate(v))} noValidate className="grid gap-4">
          <DialogHeader>
            <DialogTitle>{title}</DialogTitle>
            <DialogDescription>{t("academic.subjectHelp")}</DialogDescription>
          </DialogHeader>
          <FieldGroup>
            <Field data-invalid={!!errors.code}>
              <FieldLabel htmlFor="subject-code">{t("academic.code")}</FieldLabel>
              <Input id="subject-code" className="font-mono uppercase" disabled={!!subject} autoCapitalize="characters"
                aria-invalid={!!errors.code} {...form.register("code")} />
              <FieldError errors={[errors.code]} />
            </Field>
            <Field data-invalid={!!errors.nameKh}>
              <FieldLabel htmlFor="subject-nameKh">{t("academic.nameKh")}</FieldLabel>
              <Input id="subject-nameKh" lang="km" aria-invalid={!!errors.nameKh} {...form.register("nameKh")} />
              <FieldError errors={[errors.nameKh]} />
            </Field>
            <Field data-invalid={!!errors.nameEn}>
              <FieldLabel htmlFor="subject-nameEn">{t("academic.nameEn")}</FieldLabel>
              <Input id="subject-nameEn" lang="en" aria-invalid={!!errors.nameEn} {...form.register("nameEn")} />
              <FieldError errors={[errors.nameEn]} />
            </Field>
          </FieldGroup>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>{t("common.cancel")}</Button>
            <Button type="submit" disabled={save.isPending}>
              {save.isPending && <LoaderCircle className="animate-spin" />}
              {subject ? t("common.save") : t("common.create")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

/** 과목 탭 / Subjects tab: list, create, rename, activate / deactivate. */
export function SubjectsTab() {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const access = useAcademicAccess();
  const subjects = useSubjects();
  const rows = subjects.data ?? [];
  // "new" = create dialog, a subject = its edit dialog; the dialog is remounted per subject so its form starts fresh.
  const [editing, setEditing] = useState<Subject | "new" | null>(null);

  const toggle = useMutation({
    mutationFn: (s: Subject) => api<Subject>(`/api/v1/subjects/${s.id}`, {
      method: "PATCH",
      body: { version: s.version, isActive: !s.active },
    }),
    onSuccess: (saved) => {
      client.setQueryData<Subject[]>(ACADEMIC_KEYS.subjects, (old) => old?.map((s) => (s.id === saved.id ? saved : s)));
      client.invalidateQueries({ queryKey: ACADEMIC_KEYS.subjects });
      toast.success(t("common.saved"));
    },
    onError: (e) => {
      toastError(e, t);
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT") {
        client.invalidateQueries({ queryKey: ACADEMIC_KEYS.subjects });
      }
    },
  });

  return (
    <div className="grid gap-4">
      <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
        <p className="text-muted-foreground">{t("academic.subjectsHelp")}</p>
        {access.curriculum && (
          <Button onClick={() => setEditing("new")}><Plus />{t("academic.newSubject")}</Button>
        )}
      </div>
      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead className="w-28">{t("academic.code")}</TableHead>
              <TableHead>{t("academic.subjectName")}</TableHead>
              <TableHead className="hidden md:table-cell">
                {locale === "km" ? t("academic.nameEn") : t("academic.nameKh")}
              </TableHead>
              <TableHead className="text-right">{t("common.status")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            <StateRows query={subjects} colSpan={4} empty={rows.length === 0} />
            {rows.map((s) => (
              <TableRow key={s.id}>
                <TableCell className="font-mono">{s.code}</TableCell>
                <TableCell className="font-medium">{nameOf(s, locale)}</TableCell>
                <TableCell className="hidden md:table-cell">{locale === "km" ? s.nameEn : s.nameKh}</TableCell>
                <TableCell>
                  <div className="flex items-center justify-end gap-2">
                    {access.curriculum ? (
                      <>
                        <Switch checked={s.active} disabled={toggle.isPending}
                          aria-label={t("academic.activeOf", { name: s.code })}
                          onCheckedChange={() => toggle.mutate(s)} />
                        <Button variant="ghost" size="icon" aria-label={t("academic.editOf", { name: s.code })}
                          onClick={() => setEditing(s)}>
                          <Pencil />
                        </Button>
                      </>
                    ) : (
                      <ActiveBadge active={s.active} />
                    )}
                  </div>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Card>
      {editing && (
        <SubjectDialog key={editing === "new" ? "new" : editing.id} open
          subject={editing === "new" ? undefined : editing}
          onOpenChange={(o) => { if (!o) setEditing(null); }} />
      )}
    </div>
  );
}
