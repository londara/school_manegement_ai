// req: S1-T15, FR-AUTH-006 (create user + one-time temporary password), API-USR-03
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { Controller, useForm } from "react-hook-form";
import { z } from "zod";
import { TempPasswordDialog } from "@/components/app/dialogs";
import { PageHeader } from "@/components/app/page-header";
import { callerSchool, RoleFields, roleBody, roleProblem, useRoles, type RoleValue } from "@/components/app/role-fields";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter } from "@/components/ui/card";
import { Field, FieldError, FieldGroup, FieldLabel, FieldSeparator } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { useMe } from "@/hooks/use-me";
import { api, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import { PHONE_PATTERN, USERNAME_PATTERN } from "@/lib/rules";
import type { WithPassword } from "@/lib/types";

const FIELDS = ["username", "displayName", "phone", "email", "preferredLanguage"] as const;

export default function NewUserPage() {
  const t = useTranslations();
  const router = useRouter();
  const client = useQueryClient();
  const { data: me } = useMe();
  const roles = useRoles();
  // null until the user touches the role: the default school then follows /me even if it loads after the first
  // render (a useState initial value is computed only once)
  const [chosenRole, setRole] = useState<RoleValue | null>(null);
  const role: RoleValue = chosenRole ?? { roleCode: "", schoolId: callerSchool(me) };
  const [roleTouched, setRoleTouched] = useState(false);
  const [created, setCreated] = useState<WithPassword | null>(null);

  const invalid = t("common.invalid");
  const schema = z.object({
    username: z.string().trim().regex(USERNAME_PATTERN, invalid),
    displayName: z.string().trim().min(1, t("common.required")).max(200),
    phone: z.string().refine((v) => !clean(v) || PHONE_PATTERN.test(clean(v)!), invalid),
    email: z.union([z.literal(""), z.email(invalid)]),
    preferredLanguage: z.enum(["km", "en"]),
  });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { username: "", displayName: "", phone: "", email: "", preferredLanguage: "km" },
  });

  const create = useMutation({
    mutationFn: (v: Values) =>
      api<WithPassword>("/api/v1/users", {
        method: "POST",
        idempotencyKey: newIdempotencyKey(), // one key per submit attempt
        body: {
          username: v.username.trim(),
          displayName: v.displayName.trim(),
          phone: clean(v.phone),
          email: clean(v.email),
          preferredLanguage: v.preferredLanguage,
          role: roleBody(role, roles.data),
        },
      }),
    onSuccess: (result) => {
      client.invalidateQueries({ queryKey: ["users"] });
      setCreated(result);
    },
    onError: (e) => applyServerErrors(e, form.setError, FIELDS, t),
  });

  const submit = form.handleSubmit((v) => {
    setRoleTouched(true);
    if (roleProblem(role, roles.data)) return;
    create.mutate(v);
  }, () => setRoleTouched(true));

  const errors = form.formState.errors;
  const text = (name: "username" | "displayName" | "phone" | "email", label: string, extra = {}) => (
    <Field data-invalid={!!errors[name]}>
      <FieldLabel htmlFor={name}>{label}</FieldLabel>
      <Input id={name} aria-invalid={!!errors[name]} {...extra} {...form.register(name)} />
      <FieldError errors={[errors[name]]} />
    </Field>
  );

  return (
    <>
      <PageHeader title={t("users.new")} />
      <form onSubmit={submit} noValidate>
        <Card>
          <CardContent>
            <FieldGroup>
              <div className="grid gap-6 md:grid-cols-2">
                {text("username", t("users.username"), { autoCapitalize: "none", autoComplete: "off" })}
                {text("displayName", t("users.displayName"))}
                {text("phone", t("users.phone"), { type: "tel", inputMode: "tel" })}
                {text("email", t("users.email"), { type: "email" })}
                <Field>
                  <FieldLabel htmlFor="preferredLanguage">{t("common.language")}</FieldLabel>
                  <Controller control={form.control} name="preferredLanguage" render={({ field }) => (
                    <Select value={field.value} onValueChange={field.onChange}>
                      <SelectTrigger id="preferredLanguage" className="w-full"><SelectValue /></SelectTrigger>
                      <SelectContent>
                        <SelectItem value="km">ភាសាខ្មែរ</SelectItem>
                        <SelectItem value="en">English</SelectItem>
                      </SelectContent>
                    </Select>
                  )} />
                </Field>
              </div>
              <FieldSeparator />
              <RoleFields value={role} onChange={setRole} showErrors={roleTouched} />
            </FieldGroup>
          </CardContent>
          <CardFooter className="justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => router.back()}>{t("common.cancel")}</Button>
            <Button type="submit" disabled={create.isPending || !!created}>
              {create.isPending && <LoaderCircle className="animate-spin" />}
              {t("common.create")}
            </Button>
          </CardFooter>
        </Card>
      </form>
      <TempPasswordDialog
        name={created?.user.displayName ?? ""}
        password={created?.temporaryPassword ?? null}
        onClose={() => created && router.replace(`/users/${created.user.id}`)}
      />
    </>
  );
}
