// req: FR-ADM-004, API-STF-03 (create, optional login + one-time temporary password), API-STF-04 (update with
//      version), BR-053 (staff code unique)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { Controller, useForm, useWatch } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { TempPasswordDialog } from "@/components/app/dialogs";
import { useSchoolHref } from "@/components/app/school-choice";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter } from "@/components/ui/card";
import { Field, FieldContent, FieldDescription, FieldGroup, FieldLabel, FieldSeparator } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import { PHONE_PATTERN, USERNAME_PATTERN } from "@/lib/rules";
import type { Staff, StaffCreated } from "@/lib/types";
import { CodeSelect, dateInput, LOGIN_ROLES, POSITIONS, TextField, textPatch, today } from "./fields";

const FIELDS = ["staffCode", "nameKh", "nameLatin", "gender", "dateOfBirth", "phone", "qualification", "position",
  "startDate", "username", "roleCode"] as const;

/** Query key of one staff member's details. */
export const staffKey = (id: string) => ["staff-detail", id] as const;

/**
 * 교직원 생성/수정 폼. Create form ({@code staff} absent, needs {@code schoolId}) or edit form for one staff
 * member. A new staff member can get a login; the temporary password is shown once.
 */
export function StaffForm({ staff, schoolId, readOnly }: { staff?: Staff; schoolId?: string; readOnly?: boolean }) {
  const t = useTranslations();
  const router = useRouter();
  const href = useSchoolHref();
  const client = useQueryClient();
  const [created, setCreated] = useState<StaffCreated | null>(null);

  const required = t("common.required");
  const invalid = t("common.invalid");
  const schema = z.object({
    staffCode: z.string().max(30),
    nameKh: z.string().trim().min(1, required).max(200),
    nameLatin: z.string().max(200),
    gender: z.string(),
    dateOfBirth: z.string().refine((v) => !v || v < today(), invalid),
    phone: z.string().refine((v) => !clean(v) || PHONE_PATTERN.test(clean(v)!), invalid),
    qualification: z.string().max(200),
    position: z.string(),
    startDate: z.string(),
    createLogin: z.boolean(),
    username: z.string(),
    roleCode: z.string(),
  }).superRefine((v, ctx) => {
    if (staff) return;
    if (!v.position) ctx.addIssue({ code: "custom", path: ["position"], message: required });
    if (!v.startDate) ctx.addIssue({ code: "custom", path: ["startDate"], message: required });
    if (v.createLogin && !USERNAME_PATTERN.test(v.username.trim())) {
      ctx.addIssue({ code: "custom", path: ["username"], message: invalid });
    }
  });
  type Values = z.infer<typeof schema>;

  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      staffCode: staff?.staffCode ?? "",
      nameKh: staff?.nameKh ?? "",
      nameLatin: staff?.nameLatin ?? "",
      gender: staff?.gender ?? "",
      dateOfBirth: dateInput(staff?.dateOfBirth),
      phone: staff?.phone ?? "",
      qualification: staff?.qualification ?? "",
      position: "",
      startDate: today(),
      createLogin: false,
      username: "",
      roleCode: "TEACHER",
    },
  });
  const createLogin = useWatch({ control: form.control, name: "createLogin" });

  const save = useMutation({
    mutationFn: async (v: Values): Promise<{ staff: Staff; temporaryPassword: string | null }> => {
      if (!staff) {
        return api<StaffCreated>("/api/v1/staff", {
          method: "POST",
          idempotencyKey: newIdempotencyKey(), // one key per submit attempt
          body: {
            schoolId: Number(schoolId),
            position: v.position,
            startDate: v.startDate,
            staffCode: clean(v.staffCode),
            nameKh: v.nameKh.trim(),
            nameLatin: clean(v.nameLatin),
            gender: v.gender || undefined,
            dateOfBirth: v.dateOfBirth || undefined,
            phone: clean(v.phone),
            qualification: clean(v.qualification),
            login: v.createLogin ? { username: v.username.trim(), roleCode: v.roleCode } : undefined,
          },
        });
      }
      const patch = {
        staffCode: textPatch(v.staffCode, staff.staffCode),
        nameKh: v.nameKh.trim() !== staff.nameKh ? v.nameKh.trim() : undefined,
        nameLatin: textPatch(v.nameLatin, staff.nameLatin),
        gender: v.gender && v.gender !== staff.gender ? v.gender : undefined,
        dateOfBirth: v.dateOfBirth && v.dateOfBirth !== dateInput(staff.dateOfBirth) ? v.dateOfBirth : undefined,
        phone: textPatch(v.phone, staff.phone),
        qualification: textPatch(v.qualification, staff.qualification),
      };
      const updated = await api<Staff>(`/api/v1/staff/${staff.id}`, {
        method: "PATCH",
        body: { version: staff.version, ...patch },
      });
      return { staff: updated, temporaryPassword: null };
    },
    onSuccess: (result) => {
      client.setQueryData(staffKey(result.staff.id), result.staff);
      client.invalidateQueries({ queryKey: ["staff"] });
      if (staff) {
        toast.success(t("common.saved"));
        form.reset(form.getValues());
      } else if (result.temporaryPassword) {
        setCreated(result);
      } else {
        toast.success(t("people.staff.created"));
        router.replace(href(`/staff/${result.staff.id}`));
      }
    },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "USERNAME_TAKEN") {
        form.setError("username", { type: "server", message: e.message });
        return;
      }
      if (e instanceof ApiError && e.code === "DUPLICATE_CODE") {
        form.setError("staffCode", { type: "server", message: e.message });
        return;
      }
      applyServerErrors(e, form.setError, FIELDS, t);
      // Someone else saved first: load their version so the next save can succeed.
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT" && staff) {
        client.invalidateQueries({ queryKey: staffKey(staff.id) });
      }
    },
  });

  const errors = form.formState.errors;
  const disabled = readOnly || !!created;

  return (
    <>
      <form onSubmit={form.handleSubmit((v) => save.mutate(v))} noValidate>
        <Card>
          <CardContent>
            <FieldGroup>
              <div className="grid gap-6 md:grid-cols-2">
                <TextField id="nameKh" label={t("people.nameKh")} lang="km" disabled={disabled}
                  error={errors.nameKh} {...form.register("nameKh")} />
                <TextField id="nameLatin" label={t("people.nameLatin")} lang="en" optional disabled={disabled}
                  error={errors.nameLatin} {...form.register("nameLatin")} />
                <TextField id="staffCode" label={t("people.staff.staffCode")} optional disabled={disabled}
                  autoCapitalize="characters" error={errors.staffCode} {...form.register("staffCode")} />
                <Controller control={form.control} name="gender" render={({ field }) => (
                  <CodeSelect id="gender" label={t("people.gender")} optional value={field.value}
                    onChange={field.onChange} options={["M", "F"]} disabled={disabled}
                    optionLabel={(g) => t(`people.genders.${g}` as "people.genders.M")} error={errors.gender} />
                )} />
                <TextField id="dateOfBirth" type="date" label={t("people.dateOfBirth")} optional max={today()}
                  disabled={disabled} error={errors.dateOfBirth} {...form.register("dateOfBirth")} />
                <TextField id="phone" type="tel" inputMode="tel" label={t("people.phone")} optional
                  disabled={disabled} error={errors.phone} {...form.register("phone")} />
                <TextField id="qualification" label={t("people.staff.qualification")} optional disabled={disabled}
                  error={errors.qualification} {...form.register("qualification")} />
              </div>

              {!staff && (
                <>
                  <FieldSeparator />
                  <div className="grid gap-6 md:grid-cols-2">
                    <Controller control={form.control} name="position" render={({ field }) => (
                      <CodeSelect id="position" label={t("people.staff.position")} value={field.value}
                        onChange={field.onChange} options={POSITIONS} disabled={disabled}
                        optionLabel={(p) => t(`people.positions.${p}` as "people.positions.TEACHER")}
                        error={errors.position} />
                    )} />
                    <TextField id="startDate" type="date" label={t("people.staff.startDate")} disabled={disabled}
                      error={errors.startDate} {...form.register("startDate")} />
                  </div>
                  <FieldSeparator />
                  <Controller control={form.control} name="createLogin" render={({ field }) => (
                    <Field orientation="horizontal">
                      <Switch id="createLogin" checked={field.value} onCheckedChange={field.onChange}
                        disabled={disabled} />
                      <FieldContent>
                        <FieldLabel htmlFor="createLogin">{t("people.staff.createLogin")}</FieldLabel>
                        <FieldDescription>{t("people.staff.createLoginHint")}</FieldDescription>
                      </FieldContent>
                    </Field>
                  )} />
                  {createLogin && (
                    <div className="grid gap-6 md:grid-cols-2">
                      <TextField id="username" label={t("people.staff.username")} autoCapitalize="none"
                        autoComplete="off" disabled={disabled} error={errors.username}
                        {...form.register("username")} />
                      <Controller control={form.control} name="roleCode" render={({ field }) => (
                        <CodeSelect id="roleCode" label={t("people.staff.loginRole")} value={field.value}
                          onChange={field.onChange} options={LOGIN_ROLES} disabled={disabled}
                          optionLabel={(r) => t(`people.staff.loginRoles.${r}` as "people.staff.loginRoles.TEACHER")}
                          error={errors.roleCode} />
                      )} />
                    </div>
                  )}
                </>
              )}
            </FieldGroup>
          </CardContent>
          {!readOnly && (
            <CardFooter className="justify-end gap-2">
              <Button type="button" variant="outline" onClick={() => (staff ? form.reset() : router.back())}>
                {t("common.cancel")}
              </Button>
              <Button type="submit" disabled={save.isPending || !!created || (!!staff && !form.formState.isDirty)}>
                {save.isPending && <LoaderCircle className="animate-spin" />}
                {staff ? t("common.save") : t("common.create")}
              </Button>
            </CardFooter>
          )}
        </Card>
      </form>
      <TempPasswordDialog
        name={created?.staff.nameKh ?? ""}
        password={created?.temporaryPassword ?? null}
        onClose={() => created && router.replace(href(`/staff/${created.staff.id}`))}
      />
    </>
  );
}
