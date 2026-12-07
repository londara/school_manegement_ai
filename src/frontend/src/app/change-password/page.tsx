// req: S1-T14, FR-AUTH-003, BR-054 (forced first-login change), API-AUTH-05
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useForm } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { AuthFrame } from "@/components/app/auth-frame";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { ME_KEY, useAppLocale, useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import { PASSWORD_MIN } from "@/lib/rules";
import type { Me } from "@/lib/types";


const FIELDS = ["currentPassword", "newPassword", "confirmPassword"] as const;

export default function ChangePasswordPage() {
  const t = useTranslations("auth");
  const tc = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const client = useQueryClient();
  const me = useMe(); // sends the user to the login page when there is no session
  const rule = t("passwordRule", { min: formatNumber(PASSWORD_MIN, locale) });

  const schema = z
    .object({
      currentPassword: z.string().min(1, tc("common.required")),
      newPassword: z.string().min(PASSWORD_MIN, rule),
      confirmPassword: z.string(),
    })
    .refine((v) => v.newPassword === v.confirmPassword, { path: ["confirmPassword"], message: t("passwordsDiffer") });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { currentPassword: "", newPassword: "", confirmPassword: "" },
  });

  const change = useMutation({
    mutationFn: (v: Values) =>
      api<Me>("/api/v1/auth/change-password", {
        method: "POST",
        body: { currentPassword: v.currentPassword, newPassword: v.newPassword },
      }),
    onSuccess: (updated) => {
      client.setQueryData(ME_KEY, updated);
      toast.success(t("changed"));
      router.replace("/");
    },
    onError: (e) => applyServerErrors(e, form.setError, FIELDS, tc),
  });

  const errors = form.formState.errors;
  return (
    <AuthFrame title={t("changeTitle")} description={t("changeSubtitle")}>
      <form onSubmit={form.handleSubmit((v) => change.mutate(v))} noValidate>
        <FieldGroup>
          <Field data-invalid={!!errors.currentPassword}>
            <FieldLabel htmlFor="currentPassword">{t("currentPassword")}</FieldLabel>
            <Input id="currentPassword" type="password" autoComplete="current-password" autoFocus
              aria-invalid={!!errors.currentPassword} {...form.register("currentPassword")} />
            <FieldError errors={[errors.currentPassword]} />
          </Field>
          <Field data-invalid={!!errors.newPassword}>
            <FieldLabel htmlFor="newPassword">{t("newPassword")}</FieldLabel>
            <Input id="newPassword" type="password" autoComplete="new-password"
              aria-invalid={!!errors.newPassword} {...form.register("newPassword")} />
            {errors.newPassword ? <FieldError errors={[errors.newPassword]} /> : <FieldDescription>{rule}</FieldDescription>}
          </Field>
          <Field data-invalid={!!errors.confirmPassword}>
            <FieldLabel htmlFor="confirmPassword">{t("confirmPassword")}</FieldLabel>
            <Input id="confirmPassword" type="password" autoComplete="new-password"
              aria-invalid={!!errors.confirmPassword} {...form.register("confirmPassword")} />
            <FieldError errors={[errors.confirmPassword]} />
          </Field>
          <Button type="submit" className="w-full" disabled={change.isPending || me.isPending}>
            {change.isPending && <LoaderCircle className="animate-spin" />}
            {t("change")}
          </Button>
        </FieldGroup>
      </form>
    </AuthFrame>
  );
}
