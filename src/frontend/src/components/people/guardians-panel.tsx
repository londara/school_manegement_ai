// req: FR-STU-004 (guardians, main contact, siblings share a guardian), BR-005 (one main contact),
//      API-STU-06 (list), API-STU-07 (link new / existing), API-STU-08 (unlink), API-STU-09 (edit with version),
//      API-STU-10 (parent login), API-STU-10b (new temporary password, S7-T10), S6-T09 (Telegram link code slip)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { KeyRound, LoaderCircle, Pencil, Phone, Plus, RotateCcw, Send, Star, Unlink } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Controller, useForm, useWatch, type UseFormReturn } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { ConfirmButton, ConfirmDialog, TempPasswordDialog } from "@/components/app/dialogs";
import { TelegramSlipDialog } from "@/components/communication/telegram-slip";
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
import { Field, FieldContent, FieldDescription, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useAppLocale } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { applyServerErrors, errorText, toastError } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import { PHONE_PATTERN } from "@/lib/rules";
import type { Guardian, LinkCode, NewLogin } from "@/lib/types";
import { CodeSelect, RELATIONSHIPS, TextField, textPatch } from "./fields";

const FIELDS = ["guardianId", "nameKh", "nameLatin", "gender", "phone", "occupation", "relationship"] as const;

/** Query key of a student's guardians. */
export const guardiansKey = (studentId: string) => ["guardians", studentId] as const;

function useGuardianSchema() {
  const t = useTranslations();
  const required = t("common.required");
  const invalid = t("common.invalid");
  return z.object({
    mode: z.enum(["new", "existing", "edit"]),
    guardianId: z.string(),
    nameKh: z.string().max(200),
    nameLatin: z.string().max(200),
    gender: z.string(),
    phone: z.string().refine((v) => !clean(v) || PHONE_PATTERN.test(clean(v)!), invalid),
    occupation: z.string().max(100),
    relationship: z.string(),
    isPrimary: z.boolean(),
  }).superRefine((v, ctx) => {
    const mode = v.mode;
    if (mode === "existing" && !/^\d+$/.test(toWesternDigits(v.guardianId.trim()))) {
      ctx.addIssue({ code: "custom", path: ["guardianId"], message: v.guardianId.trim() ? invalid : required });
    }
    if (mode !== "existing" && !v.nameKh.trim()) ctx.addIssue({ code: "custom", path: ["nameKh"], message: required });
    if (mode !== "edit" && !v.relationship) ctx.addIssue({ code: "custom", path: ["relationship"], message: required });
  });
}
type GuardianValues = z.infer<ReturnType<typeof useGuardianSchema>>;

const EMPTY: GuardianValues = {
  mode: "new", guardianId: "", nameKh: "", nameLatin: "", gender: "", phone: "", occupation: "", relationship: "", isPrimary: false,
};

/** Person fields shared by "add new" and "edit". */
function PersonFields({ form }: { form: UseFormReturn<GuardianValues> }) {
  const t = useTranslations();
  const errors = form.formState.errors;
  return (
    <>
      <TextField id="g-nameKh" label={t("people.nameKh")} lang="km" error={errors.nameKh} {...form.register("nameKh")} />
      <TextField id="g-nameLatin" label={t("people.nameLatin")} lang="en" optional error={errors.nameLatin}
        {...form.register("nameLatin")} />
      <div className="grid gap-6 sm:grid-cols-2">
        <Controller control={form.control} name="gender" render={({ field }) => (
          <CodeSelect id="g-gender" label={t("people.gender")} optional value={field.value} onChange={field.onChange}
            options={["M", "F"]} optionLabel={(g) => t(`people.genders.${g}` as "people.genders.M")} />
        )} />
        <TextField id="g-phone" type="tel" inputMode="tel" label={t("people.phone")} optional error={errors.phone}
          {...form.register("phone")} />
      </div>
      <TextField id="g-occupation" label={t("people.guardians.occupation")} optional error={errors.occupation}
        {...form.register("occupation")} />
    </>
  );
}

/** Adds a new guardian or links one already registered (e.g. the guardian of a brother or sister). */
function AddGuardianDialog({ studentId, open, onOpenChange }: {
  studentId: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const t = useTranslations();
  const client = useQueryClient();
  const [problem, setProblem] = useState<string>();
  const schema = useGuardianSchema();
  const form = useForm<GuardianValues>({ resolver: zodResolver(schema), defaultValues: EMPTY });
  const mode = useWatch({ control: form.control, name: "mode" });
  const close = () => { onOpenChange(false); form.reset(EMPTY); setProblem(undefined); };

  const add = useMutation({
    mutationFn: (v: GuardianValues) =>
      api<Guardian[]>(`/api/v1/students/${studentId}/guardians`, {
        method: "POST",
        body: v.mode === "existing"
          ? { guardianId: Number(toWesternDigits(v.guardianId.trim())), relationship: v.relationship, isPrimary: v.isPrimary }
          : {
              nameKh: v.nameKh.trim(),
              nameLatin: clean(v.nameLatin),
              gender: v.gender || undefined,
              phone: clean(v.phone),
              occupation: clean(v.occupation),
              relationship: v.relationship,
              isPrimary: v.isPrimary,
            },
      }),
    onSuccess: (list) => {
      client.setQueryData(guardiansKey(studentId), list);
      toast.success(t("people.guardians.added"));
      close();
    },
    onError: (e) => {
      if (e instanceof ApiError && e.errors.length > 0) applyServerErrors(e, form.setError, FIELDS, t);
      else setProblem(errorText(e, t));
    },
  });
  const errors = form.formState.errors;

  return (
    <Dialog open={open} onOpenChange={(o) => (o ? onOpenChange(true) : close())}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{t("people.guardians.addTitle")}</DialogTitle>
          <DialogDescription className="sr-only">{t("people.guardians.addTitle")}</DialogDescription>
        </DialogHeader>
        <Tabs value={mode} onValueChange={(m) => { form.setValue("mode", m as "new" | "existing"); form.clearErrors(); setProblem(undefined); }}>
          <TabsList className="w-full">
            <TabsTrigger value="new">{t("people.guardians.newGuardian")}</TabsTrigger>
            <TabsTrigger value="existing">{t("people.guardians.existing")}</TabsTrigger>
          </TabsList>
        </Tabs>
        <form id="add-guardian" noValidate onSubmit={form.handleSubmit((v) => { setProblem(undefined); add.mutate(v); })}>
          <FieldGroup>
            {mode === "existing" ? (
              <TextField id="g-guardianId" label={t("people.guardians.guardianId")} inputMode="numeric"
                hint={t("people.guardians.guardianIdHint")} error={errors.guardianId} {...form.register("guardianId")} />
            ) : (
              <PersonFields form={form} />
            )}
            <Controller control={form.control} name="relationship" render={({ field }) => (
              <CodeSelect id="g-relationship" label={t("people.guardians.relationship")} value={field.value}
                onChange={field.onChange} options={RELATIONSHIPS} error={errors.relationship}
                optionLabel={(r) => t(`people.relationships.${r}` as "people.relationships.FATHER")} />
            )} />
            <Controller control={form.control} name="isPrimary" render={({ field }) => (
              <Field orientation="horizontal">
                <Checkbox id="g-isPrimary" checked={field.value} onCheckedChange={(c) => field.onChange(c === true)} />
                <FieldContent>
                  <FieldLabel htmlFor="g-isPrimary">{t("people.guardians.primary")}</FieldLabel>
                  <FieldDescription>{t("people.guardians.primaryHint")}</FieldDescription>
                </FieldContent>
              </Field>
            )} />
          </FieldGroup>
        </form>
        {problem && <p role="alert" className="text-destructive text-sm">{problem}</p>}
        <DialogFooter>
          <Button variant="outline" onClick={close}>{t("common.cancel")}</Button>
          <Button type="submit" form="add-guardian" disabled={add.isPending}>
            {add.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/** Edits a guardian's own details (shared by all their children). */
function EditGuardianDialog({ studentId, guardian, onClose }: {
  studentId: string;
  guardian: Guardian;
  onClose: () => void;
}) {
  const t = useTranslations();
  const client = useQueryClient();
  const schema = useGuardianSchema();
  const form = useForm<GuardianValues>({
    resolver: zodResolver(schema),
    defaultValues: {
      ...EMPTY,
      mode: "edit",
      nameKh: guardian.nameKh,
      nameLatin: guardian.nameLatin ?? "",
      gender: guardian.gender ?? "",
      phone: guardian.phone ?? "",
      occupation: guardian.occupation ?? "",
    },
  });
  const save = useMutation({
    mutationFn: (v: GuardianValues) =>
      api<unknown>(`/api/v1/guardians/${guardian.id}`, {
        method: "PATCH",
        body: {
          version: guardian.version,
          nameKh: v.nameKh.trim() !== guardian.nameKh ? v.nameKh.trim() : undefined,
          nameLatin: textPatch(v.nameLatin, guardian.nameLatin),
          gender: v.gender && v.gender !== guardian.gender ? v.gender : undefined,
          phone: textPatch(v.phone, guardian.phone),
          occupation: textPatch(v.occupation, guardian.occupation),
        },
      }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: guardiansKey(studentId) });
      toast.success(t("common.saved"));
      onClose();
    },
    onError: (e) => {
      applyServerErrors(e, form.setError, FIELDS, t);
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT") {
        client.invalidateQueries({ queryKey: guardiansKey(studentId) });
      }
    },
  });
  return (
    <Dialog open onOpenChange={(o) => { if (!o) onClose(); }}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{t("people.guardians.edit", { name: guardian.nameKh })}</DialogTitle>
          <DialogDescription className="sr-only">{t("people.guardians.edit", { name: guardian.nameKh })}</DialogDescription>
        </DialogHeader>
        <form id="edit-guardian" noValidate onSubmit={form.handleSubmit((v) => save.mutate(v))}>
          <FieldGroup><PersonFields form={form} /></FieldGroup>
        </form>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button type="submit" form="edit-guardian" disabled={save.isPending || !form.formState.isDirty}>
            {save.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/**
 * 보호자 패널. Guardians of one student, main contact first. With {@code canEdit}: add / link, edit,
 * make main contact (when there is none yet) and unlink (the guardian record stays for siblings).
 */
export function GuardiansPanel({ studentId, canEdit }: { studentId: string; canEdit: boolean }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [adding, setAdding] = useState(false);
  const [editing, setEditing] = useState<Guardian | null>(null);
  const [login, setLogin] = useState<{ name: string; password: string } | null>(null);
  const [slip, setSlip] = useState<{ name: string; code: LinkCode } | null>(null);
  const [replacing, setReplacing] = useState<Guardian | null>(null);
  const list = useQuery({
    queryKey: guardiansKey(studentId),
    queryFn: () => api<Guardian[]>(`/api/v1/students/${studentId}/guardians`),
  });
  const guardians = list.data ?? [];
  const hasPrimary = guardians.some((g) => g.primary);

  const unlink = useMutation({
    mutationFn: (g: Guardian) => api<void>(`/api/v1/students/${studentId}/guardians/${g.id}`, { method: "DELETE" }),
    onSuccess: () => client.invalidateQueries({ queryKey: guardiansKey(studentId) }),
    onError: (e) => toastError(e, t),
  });
  // S6-T09: a parent login (temporary password shown once), then a Telegram link code slip for it
  const createLogin = useMutation({
    mutationFn: (g: Guardian) => api<NewLogin>(`/api/v1/guardians/${g.id}/account`, { method: "POST" }),
    onSuccess: (made, g) => {
      client.invalidateQueries({ queryKey: guardiansKey(studentId) });
      toast.success(t("communication.slip.loginCreated", { username: made.username }));
      setLogin({ name: g.nameKh, password: made.temporaryPassword });
    },
    onError: (e) => toastError(e, t),
  });
  // S7-T10 (API-STU-10b): a new temporary password for an existing login (works 72 h, shown once)
  const resetLogin = useMutation({
    mutationFn: (g: Guardian) => api<NewLogin>(`/api/v1/guardians/${g.id}/account/password-reset`, { method: "POST" }),
    onSuccess: (made, g) => {
      toast.success(t("records.login.issued", { username: made.username }));
      setLogin({ name: g.nameKh, password: made.temporaryPassword });
    },
    onError: (e) => toastError(e, t),
  });
  // a parent already on Telegram: a new code would move the link, so ask first and send replace=true (review M1/F4)
  const linkCode = useMutation({
    mutationFn: ({ g, replace }: { g: Guardian; replace: boolean }) =>
      api<LinkCode>(`/api/v1/guardians/${g.id}/telegram-link-code${replace ? "?replace=true" : ""}`, { method: "POST" }),
    onSuccess: (code, { g }) => setSlip({ name: g.nameKh, code }),
    onError: (e, { g, replace }) => {
      if (!replace && e instanceof ApiError && e.code === "TELEGRAM_ALREADY_LINKED") setReplacing(g);
      else toastError(e, t);
    },
  });
  // No "set main contact" endpoint yet: re-link the same guardian as main contact (restored on failure).
  const makePrimary = useMutation({
    mutationFn: async (g: Guardian) => {
      const path = `/api/v1/students/${studentId}/guardians`;
      await api<void>(`${path}/${g.id}`, { method: "DELETE" });
      try {
        return await api<Guardian[]>(path, {
          method: "POST",
          body: { guardianId: Number(g.id), relationship: g.relationship, isPrimary: true },
        });
      } catch (e) {
        await api<Guardian[]>(path, { method: "POST", body: { guardianId: Number(g.id), relationship: g.relationship } })
          .catch(() => undefined);
        throw e;
      }
    },
    onSuccess: (updated) => {
      client.setQueryData(guardiansKey(studentId), updated);
      toast.success(t("common.saved"));
    },
    onError: (e) => {
      toastError(e, t);
      client.invalidateQueries({ queryKey: guardiansKey(studentId) });
    },
  });

  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between gap-2">
        <CardTitle>{t("people.guardians.title")}</CardTitle>
        {canEdit && (
          <Button size="sm" onClick={() => setAdding(true)}><Plus />{t("people.guardians.add")}</Button>
        )}
      </CardHeader>
      <CardContent>
        {list.isPending && <Skeleton className="h-16 w-full" />}
        {list.isError && <p className="text-destructive text-sm">{errorText(list.error, t)}</p>}
        {list.isSuccess && guardians.length === 0 && (
          <p className="text-muted-foreground text-sm">{t("people.guardians.none")}</p>
        )}
        <ul className="divide-y">
          {guardians.map((g) => (
            <li key={g.id} className="flex flex-col gap-2 py-3 sm:flex-row sm:items-start sm:justify-between">
              <div className="min-w-0 space-y-1">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-medium">{g.nameKh}</span>
                  {g.primary && <Badge><Star />{t("people.guardians.primary")}</Badge>}
                  {g.hasLogin && <Badge variant="outline">{t("people.guardians.hasLogin")}</Badge>}
                </div>
                <div className="text-muted-foreground flex flex-wrap gap-x-3 gap-y-1 text-sm">
                  <span>{t(`people.relationships.${g.relationship}` as "people.relationships.FATHER")}</span>
                  {g.nameLatin && <span>{g.nameLatin}</span>}
                  {g.phone && (
                    <a href={`tel:${g.phone.replace(/\s/g, "")}`} className="inline-flex items-center gap-1 hover:underline">
                      <Phone className="size-3" />{formatNumber(g.phone, locale)}
                    </a>
                  )}
                  {g.occupation && <span>{g.occupation}</span>}
                  <span>{t("people.guardians.idLabel", { id: formatNumber(g.id, locale) })}</span>
                </div>
              </div>
              {canEdit && (
                <div className="flex flex-wrap gap-1">
                  {g.hasLogin ? (
                    <>
                      <Button variant="outline" size="sm" disabled={linkCode.isPending} onClick={() => linkCode.mutate({ g, replace: false })}>
                        <Send />{t("communication.slip.button")}
                      </Button>
                      <ConfirmButton
                        title={t("records.login.confirmNewPassword", { name: g.nameKh })}
                        onConfirm={() => resetLogin.mutate(g)}
                        trigger={
                          <Button variant="outline" size="sm" disabled={resetLogin.isPending}>
                            <RotateCcw />{t("records.login.newPassword")}
                          </Button>
                        }
                      />
                    </>
                  ) : (
                    <Button variant="outline" size="sm" disabled={createLogin.isPending} onClick={() => createLogin.mutate(g)}>
                      <KeyRound />{t("communication.slip.createLogin")}
                    </Button>
                  )}
                  {!hasPrimary && (
                    <Button variant="outline" size="sm" disabled={makePrimary.isPending}
                      onClick={() => makePrimary.mutate(g)}>
                      <Star />{t("people.guardians.makePrimary")}
                    </Button>
                  )}
                  <Button variant="ghost" size="icon-sm" aria-label={t("people.guardians.edit", { name: g.nameKh })}
                    onClick={() => setEditing(g)}>
                    <Pencil />
                  </Button>
                  <ConfirmButton
                    destructive
                    title={t("people.guardians.confirmUnlink", { name: g.nameKh })}
                    onConfirm={() => unlink.mutate(g)}
                    trigger={
                      <Button variant="ghost" size="icon-sm" aria-label={t("people.guardians.unlink")}
                        disabled={unlink.isPending}>
                        <Unlink />
                      </Button>
                    }
                  />
                </div>
              )}
            </li>
          ))}
        </ul>
      </CardContent>
      {canEdit && <AddGuardianDialog studentId={studentId} open={adding} onOpenChange={setAdding} />}
      {editing && <EditGuardianDialog studentId={studentId} guardian={editing} onClose={() => setEditing(null)} />}
      <TempPasswordDialog name={login?.name ?? ""} password={login?.password ?? null} onClose={() => setLogin(null)} />
      <ConfirmDialog
        title={replacing ? t("communication.slip.replaceTitle", { name: replacing.nameKh }) : null}
        description={replacing ? t("communication.slip.replaceBody", { name: replacing.nameKh }) : undefined}
        onConfirm={() => { if (replacing) linkCode.mutate({ g: replacing, replace: true }); setReplacing(null); }}
        onClose={() => setReplacing(null)}
      />
      <TelegramSlipDialog name={slip?.name ?? ""} code={slip?.code ?? null} onClose={() => setSlip(null)} />
    </Card>
  );
}
