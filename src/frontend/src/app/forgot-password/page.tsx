// req: S6-T10, FR-AUTH-006 (reset by Telegram code), API-AUTH (password-reset request / confirm), NFR-USE-03
//      (phone-first) — public page: step 1 asks for a code, step 2 sets the new password with it.
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation } from "@tanstack/react-query";
import { ArrowLeft, LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { AuthFrame } from "@/components/app/auth-frame";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { useAppLocale } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { applyServerErrors, errorText } from "@/lib/errors";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import { PASSWORD_MIN } from "@/lib/rules";

/** Step 1: the username; the server always answers the same, so nobody learns which accounts exist. */
function RequestStep({ onSent }: { onSent: (username: string, message: string) => void }) {
  const t = useTranslations("communication.reset");
  const tc = useTranslations();
  const schema = z.object({ username: z.string().trim().min(1, tc("common.required")).max(100) });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { username: "" } });
  const send = useMutation({
    mutationFn: (v: Values) =>
      api<{ message: string }>("/api/v1/auth/password-reset/request", { method: "POST", body: { username: v.username.trim() } }),
    onSuccess: (r, v) => onSent(v.username.trim(), r.message),
  });
  const errors = form.formState.errors;
  return (
    <form onSubmit={form.handleSubmit((v) => send.mutate(v))} noValidate>
      <FieldGroup>
        {send.isError && (
          <Alert variant="destructive" role="alert"><AlertDescription>{errorText(send.error, tc)}</AlertDescription></Alert>
        )}
        <Field data-invalid={!!errors.username}>
          <FieldLabel htmlFor="username">{t("username")}</FieldLabel>
          <Input id="username" autoComplete="username" autoCapitalize="none" autoFocus
            aria-invalid={!!errors.username} {...form.register("username")} />
          <FieldError errors={[errors.username]} />
        </Field>
        <Button type="submit" className="w-full" disabled={send.isPending}>
          {send.isPending && <LoaderCircle className="animate-spin" />}
          {t("send")}
        </Button>
        <p className="text-muted-foreground text-center text-xs">{t("noTelegram")}</p>
      </FieldGroup>
    </form>
  );
}

const FIELDS = ["code", "newPassword"] as const;

/** Step 2: the code from Telegram (Khmer digits allowed) and the new password twice. */
function ConfirmStep({ username, message, onDone, onResend }: {
  username: string;
  message: string;
  onDone: () => void;
  onResend: () => void;
}) {
  const t = useTranslations("communication.reset");
  const tc = useTranslations();
  const locale = useAppLocale();
  const rule = t("tooShort", { min: formatNumber(PASSWORD_MIN, locale) });
  const schema = z.object({
    code: z.string().refine((v) => /^\d{6}$/.test(toWesternDigits(v.trim())), tc("common.invalid")),
    newPassword: z.string().min(PASSWORD_MIN, rule).max(200),
    repeat: z.string(),
  }).refine((v) => v.newPassword === v.repeat, { path: ["repeat"], message: t("mismatch") });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { code: "", newPassword: "", repeat: "" } });
  const [problem, setProblem] = useState<string>();
  const confirm = useMutation({
    mutationFn: (v: Values) => api<void>("/api/v1/auth/password-reset/confirm", {
      method: "POST",
      body: { username, code: toWesternDigits(v.code.trim()), newPassword: v.newPassword },
    }),
    onSuccess: () => { form.reset(); onDone(); },
    onError: (e) => {
      form.resetField("newPassword");
      form.resetField("repeat");
      // a wrong or used-up code has no field: show it above the form, not as a passing toast
      if (e instanceof ApiError && e.errors.length > 0) applyServerErrors(e, form.setError, FIELDS, tc);
      else setProblem(errorText(e, tc));
    },
  });
  const errors = form.formState.errors;
  return (
    <form onSubmit={form.handleSubmit((v) => { setProblem(undefined); confirm.mutate(v); })} noValidate>
      <FieldGroup>
        <Alert role="status"><AlertDescription>{message}</AlertDescription></Alert>
        {problem && (
          <Alert variant="destructive" role="alert"><AlertDescription>{problem}</AlertDescription></Alert>
        )}
        <Field data-invalid={!!errors.code}>
          <FieldLabel htmlFor="code">{t("code")}</FieldLabel>
          <Input id="code" inputMode="numeric" autoComplete="one-time-code" maxLength={6} autoFocus
            className="font-mono tracking-[0.3em]" aria-invalid={!!errors.code} {...form.register("code")} />
          <FieldError errors={[errors.code]} />
        </Field>
        <Field data-invalid={!!errors.newPassword}>
          <FieldLabel htmlFor="newPassword">{t("newPassword")}</FieldLabel>
          <Input id="newPassword" type="password" autoComplete="new-password"
            aria-invalid={!!errors.newPassword} {...form.register("newPassword")} />
          {errors.newPassword ? <FieldError errors={[errors.newPassword]} /> : <FieldDescription>{rule}</FieldDescription>}
        </Field>
        <Field data-invalid={!!errors.repeat}>
          <FieldLabel htmlFor="repeat">{t("repeat")}</FieldLabel>
          <Input id="repeat" type="password" autoComplete="new-password"
            aria-invalid={!!errors.repeat} {...form.register("repeat")} />
          <FieldError errors={[errors.repeat]} />
        </Field>
        <Button type="submit" className="w-full" disabled={confirm.isPending}>
          {confirm.isPending && <LoaderCircle className="animate-spin" />}
          {t("submit")}
        </Button>
        <Button type="button" variant="link" className="h-auto p-0" onClick={onResend}>{t("resend")}</Button>
      </FieldGroup>
    </form>
  );
}

export default function ForgotPasswordPage() {
  const t = useTranslations("communication.reset");
  const [sent, setSent] = useState<{ username: string; message: string } | null>(null);
  const [done, setDone] = useState(false);
  return (
    <AuthFrame title={t("title")} description={t("description")}>
      {done ? (
        <Alert role="status"><AlertDescription>{t("done")}</AlertDescription></Alert>
      ) : sent ? (
        <ConfirmStep username={sent.username} message={sent.message} onDone={() => setDone(true)} onResend={() => setSent(null)} />
      ) : (
        <RequestStep onSent={(username, message) => setSent({ username, message })} />
      )}
      <Button variant="ghost" className="mt-4 w-full" asChild>
        <Link href="/login"><ArrowLeft />{t("back")}</Link>
      </Button>
    </AuthFrame>
  );
}
