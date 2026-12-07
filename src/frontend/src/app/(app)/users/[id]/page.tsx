// req: S1-T15, FR-AUTH-006/007, API-USR-02 (details), -04 (edit with version), -05/-06 (roles),
//      -07 (reset password), -08 (unlock), -09 (log out everywhere)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeft, KeyRound, LoaderCircle, Lock, LockOpen, MonitorSmartphone, Plus, Trash2 } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useState } from "react";
import { Controller, useForm } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { ConfirmButton, TempPasswordDialog } from "@/components/app/dialogs";
import { PageHeader } from "@/components/app/page-header";
import { RoleFields, roleBody, roleProblem, useRoles, type RoleValue } from "@/components/app/role-fields";
import { ActiveBadge } from "@/components/app/status";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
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
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api, ApiError } from "@/lib/api";
import { applyServerErrors, errorText, toastError } from "@/lib/errors";
import { changed, clean, textPatch } from "@/lib/form-values";
import { formatDate, formatNumber } from "@/lib/khmer";
import { PHONE_PATTERN } from "@/lib/rules";
import type { UserDetail, WithPassword } from "@/lib/types";

const FIELDS = ["displayName", "phone", "email"] as const;

function ProfileCard({ user }: { user: UserDetail }) {
  const t = useTranslations();
  const client = useQueryClient();
  const invalid = t("common.invalid");
  const schema = z.object({
    displayName: z.string().trim().min(1, t("common.required")).max(200),
    phone: z.string().refine((v) => !clean(v) || PHONE_PATTERN.test(clean(v)!), invalid),
    email: z.union([z.literal(""), z.email(invalid)]),
    isActive: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { displayName: user.displayName, phone: user.phone ?? "", email: user.email ?? "", isActive: user.active },
  });
  const save = useMutation({
    mutationFn: (v: Values) => {
      const patch = changed(
        // textPatch: an emptied phone / email is sent as "" so the server clears it
        { displayName: v.displayName.trim(), phone: textPatch(v.phone, user.phone), email: textPatch(v.email, user.email) },
        { displayName: user.displayName, phone: user.phone ?? undefined, email: user.email ?? undefined },
      );
      return api<UserDetail>(`/api/v1/users/${user.id}`, {
        method: "PATCH",
        body: { version: user.version, ...patch, isActive: v.isActive !== user.active ? v.isActive : undefined },
      });
    },
    onSuccess: (saved) => {
      client.setQueryData(["user", user.id], saved);
      client.invalidateQueries({ queryKey: ["users"] });
      toast.success(t("common.saved"));
    },
    onError: (e) => {
      applyServerErrors(e, form.setError, FIELDS, t);
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT") client.invalidateQueries({ queryKey: ["user", user.id] });
    },
  });
  const errors = form.formState.errors;
  const text = (name: (typeof FIELDS)[number], label: string, extra = {}) => (
    <Field data-invalid={!!errors[name]}>
      <FieldLabel htmlFor={name}>{label}</FieldLabel>
      <Input id={name} aria-invalid={!!errors[name]} {...extra} {...form.register(name)} />
      <FieldError errors={[errors[name]]} />
    </Field>
  );
  return (
    <form onSubmit={form.handleSubmit((v) => save.mutate(v))} noValidate>
      <Card>
        <CardContent>
          <FieldGroup>
            <div className="grid gap-6 md:grid-cols-2">
              <Field>
                <FieldLabel htmlFor="username">{t("users.username")}</FieldLabel>
                <Input id="username" value={user.username} disabled readOnly className="font-mono" />
              </Field>
              {text("displayName", t("users.displayName"))}
              {text("phone", t("users.phone"), { type: "tel", inputMode: "tel" })}
              {text("email", t("users.email"), { type: "email" })}
            </div>
            <Controller control={form.control} name="isActive" render={({ field }) => (
              <Field orientation="horizontal" className="w-auto">
                <Switch id="isActive" checked={field.value} onCheckedChange={field.onChange} />
                <FieldLabel htmlFor="isActive">{t("common.active")}</FieldLabel>
              </Field>
            )} />
          </FieldGroup>
        </CardContent>
        <CardFooter className="justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => form.reset()} disabled={!form.formState.isDirty}>
            {t("common.cancel")}
          </Button>
          <Button type="submit" disabled={save.isPending || !form.formState.isDirty}>
            {save.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </CardFooter>
      </Card>
    </form>
  );
}

function AccountCard({ user }: { user: UserDetail }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [temp, setTemp] = useState<string | null>(null);
  const refresh = (u?: UserDetail) => {
    if (u) client.setQueryData(["user", user.id], u);
    else client.invalidateQueries({ queryKey: ["user", user.id] });
    client.invalidateQueries({ queryKey: ["users"] });
  };
  const reset = useMutation({
    mutationFn: () => api<WithPassword>(`/api/v1/users/${user.id}/reset-password`, { method: "POST" }),
    onSuccess: (r) => { refresh(r.user); setTemp(r.temporaryPassword); },
    onError: (e) => toastError(e, t),
  });
  const unlock = useMutation({
    mutationFn: () => api<UserDetail>(`/api/v1/users/${user.id}/unlock`, { method: "POST" }),
    onSuccess: (u) => { refresh(u); toast.success(t("users.done")); },
    onError: (e) => toastError(e, t),
  });
  const logoutAll = useMutation({
    mutationFn: () => api<void>(`/api/v1/users/${user.id}/logout-all`, { method: "POST" }),
    onSuccess: () => toast.success(t("users.done")),
    onError: (e) => toastError(e, t),
  });

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("users.status")}</CardTitle>
        <CardDescription className="flex flex-wrap items-center gap-2">
          <ActiveBadge active={user.active} />
          {user.locked && <Badge variant="destructive"><Lock />{t("users.locked")}</Badge>}
          {user.mustChangePassword && <Badge variant="outline">{t("users.firstLogin")}</Badge>}
          {user.lastLoginAt && (
            <span className="text-xs">{t("users.lastLogin")}: {formatDate(user.lastLoginAt, locale)}</span>
          )}
        </CardDescription>
      </CardHeader>
      <CardContent className="flex flex-wrap gap-2">
        <ConfirmButton
          title={t("users.confirmReset", { name: user.displayName })}
          onConfirm={() => reset.mutate()}
          trigger={<Button variant="outline" disabled={reset.isPending}><KeyRound />{t("users.resetPassword")}</Button>}
        />
        {user.locked && (
          <Button variant="outline" onClick={() => unlock.mutate()} disabled={unlock.isPending}>
            <LockOpen />{t("users.unlock")}
          </Button>
        )}
        <ConfirmButton
          destructive
          title={t("users.confirmLogout", { name: user.displayName })}
          onConfirm={() => logoutAll.mutate()}
          trigger={<Button variant="outline" disabled={logoutAll.isPending}><MonitorSmartphone />{t("users.forceLogout")}</Button>}
        />
      </CardContent>
      <TempPasswordDialog name={user.displayName} password={temp} onClose={() => setTemp(null)} />
    </Card>
  );
}

function AddRoleDialog({ user }: { user: UserDetail }) {
  const t = useTranslations();
  const client = useQueryClient();
  const roles = useRoles();
  const [open, setOpen] = useState(false);
  const [value, setValue] = useState<RoleValue>({ roleCode: "" });
  const [touched, setTouched] = useState(false);
  const add = useMutation({
    mutationFn: () => api<UserDetail>(`/api/v1/users/${user.id}/roles`, { method: "POST", body: roleBody(value, roles.data) }),
    onSuccess: (u) => {
      client.setQueryData(["user", user.id], u);
      setOpen(false);
      setValue({ roleCode: "" });
      setTouched(false);
      toast.success(t("common.saved"));
    },
    onError: (e) => toastError(e, t),
  });
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild><Button size="sm"><Plus />{t("users.addRole")}</Button></DialogTrigger>
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{t("users.addRole")}</DialogTitle>
          <DialogDescription>{user.displayName}</DialogDescription>
        </DialogHeader>
        <FieldGroup>
          <RoleFields value={value} onChange={setValue} showErrors={touched} />
        </FieldGroup>
        <DialogFooter>
          <Button variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
          <Button disabled={add.isPending} onClick={() => {
            setTouched(true);
            if (!roleProblem(value, roles.data)) add.mutate();
          }}>
            {add.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function RolesCard({ user }: { user: UserDetail }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const roles = useRoles();
  const remove = useMutation({
    mutationFn: (userRoleId: string) => api<void>(`/api/v1/users/${user.id}/roles/${userRoleId}`, { method: "DELETE" }),
    onSuccess: () => client.invalidateQueries({ queryKey: ["user", user.id] }),
    onError: (e) => toastError(e, t),
  });
  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between">
        <CardTitle>{t("users.roles")}</CardTitle>
        <AddRoleDialog user={user} />
      </CardHeader>
      <CardContent>
        {user.roles.length === 0 && <p className="text-muted-foreground text-sm">{t("common.nothingFound")}</p>}
        <ul className="divide-y">
          {user.roles.map((r) => {
            const role = roles.data?.find((x) => x.code === r.roleCode);
            const label = role ? nameOf(role, locale) : r.roleCode;
            return (
              <li key={r.userRoleId} className="flex items-center justify-between gap-2 py-2">
                <div>
                  <div className="font-medium">{label}</div>
                  <div className="text-muted-foreground text-xs">
                    {t(`home.scope.${r.scopeType}` as "home.scope.SYSTEM", { id: r.scopeId ? formatNumber(r.scopeId, locale) : "" })}
                  </div>
                </div>
                <ConfirmButton
                  destructive
                  title={`${t("common.remove")}: ${label}?`}
                  onConfirm={() => remove.mutate(r.userRoleId)}
                  trigger={<Button variant="ghost" size="icon-sm" aria-label={t("common.remove")}><Trash2 /></Button>}
                />
              </li>
            );
          })}
        </ul>
      </CardContent>
    </Card>
  );
}

export default function UserPage() {
  const t = useTranslations();
  const { id } = useParams<{ id: string }>();
  const user = useQuery({ queryKey: ["user", id], queryFn: () => api<UserDetail>(`/api/v1/users/${id}`) });
  return (
    <>
      <PageHeader
        title={user.data?.displayName ?? t("users.title")}
        description={user.data?.username}
        actions={<Button variant="outline" asChild><Link href="/users"><ArrowLeft />{t("common.back")}</Link></Button>}
      />
      {user.isPending && <Skeleton className="h-96 w-full" />}
      {user.isError && <p className="text-destructive">{errorText(user.error, t)}</p>}
      {user.data && (
        <div className="grid gap-6 lg:grid-cols-[1fr_22rem]">
          <div className="space-y-6">
            <ProfileCard key={user.data.version} user={user.data} />
            <RolesCard user={user.data} />
          </div>
          <AccountCard user={user.data} />
        </div>
      )}
    </>
  );
}
