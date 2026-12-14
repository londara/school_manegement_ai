// req: FR-AUTH-001, S6-T10 (link to reset by Telegram), FR-AUTH-002 (lockout message from server), FR-AUTH-003 (first-login change), API-AUTH-01
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { ME_KEY } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { setLocale } from "@/lib/locale-store";
import type { Me } from "@/lib/types";

/**
 * Only same-site paths are allowed as the page after login (no open redirect). The path is resolved the way the
 * browser will resolve it, so tricks such as "/\t/evil.example" (the browser drops the tab) are refused too
 * (release audit SEC-02).
 */
export function safeNext(raw: string | null): string {
  // control characters and backslashes never belong in our paths
  if (!raw || !raw.startsWith("/") || /[\u0000-\u001f\u007f\\]/.test(raw)) return "/";
  const base = "https://same-origin.invalid";
  let url: URL;
  try {
    url = new URL(raw, base);
  } catch {
    return "/";
  }
  if (url.origin !== base) return "/";
  if (url.pathname === "/login" || url.pathname === "/change-password") return "/";
  return url.pathname + url.search + url.hash;
}

export function LoginForm() {
  const t = useTranslations("auth");
  const tc = useTranslations();
  const router = useRouter();
  const client = useQueryClient();

  const schema = z.object({
    username: z.string().trim().min(1, t("username")),
    password: z.string().min(1, t("password")),
  });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { username: "", password: "" } });

  const login = useMutation({
    mutationFn: (values: Values) => api<Me>("/api/v1/auth/login", { method: "POST", body: values }),
    onSuccess: (me) => {
      // Next.js keeps this page alive (hidden) after leaving it: do not keep the typed password around
      form.reset();
      client.setQueryData(ME_KEY, me);
      setLocale(me.preferredLanguage);
      if (me.mustChangePassword) {
        router.replace("/change-password");
      } else {
        router.replace(safeNext(new URLSearchParams(window.location.search).get("next")));
      }
    },
    onError: () => form.resetField("password"),
  });

  const errors = form.formState.errors;
  return (
    <form onSubmit={form.handleSubmit((v) => login.mutate(v))} noValidate>
      <FieldGroup>
        {login.isError && (
          <Alert variant="destructive" role="alert">
            <AlertDescription>{errorText(login.error, tc)}</AlertDescription>
          </Alert>
        )}
        <Field data-invalid={!!errors.username}>
          <FieldLabel htmlFor="username">{t("username")}</FieldLabel>
          <Input id="username" autoComplete="username" autoCapitalize="none" autoFocus
            aria-invalid={!!errors.username} {...form.register("username")} />
          <FieldError errors={[errors.username]} />
        </Field>
        <Field data-invalid={!!errors.password}>
          <FieldLabel htmlFor="password">{t("password")}</FieldLabel>
          <Input id="password" type="password" autoComplete="current-password"
            aria-invalid={!!errors.password} {...form.register("password")} />
          <FieldError errors={[errors.password]} />
        </Field>
        <Button type="submit" className="w-full" disabled={login.isPending}>
          {login.isPending && <LoaderCircle className="animate-spin" />}
          {login.isPending ? t("loggingIn") : t("login")}
        </Button>
        <Link href="/forgot-password" className="text-primary text-center text-sm underline-offset-4 hover:underline">
          {tc("communication.reset.forgot")}
        </Link>
      </FieldGroup>
    </form>
  );
}
