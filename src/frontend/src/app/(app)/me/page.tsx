// req: S1-T15, S6-T10 (link Telegram), FR-AUTH-005 (see and end own sessions), API-AUTH-08/09 (/me, /me/sessions)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, LogOut, Smartphone } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { Controller, useForm } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { ConfirmButton } from "@/components/app/dialogs";
import { PageHeader } from "@/components/app/page-header";
import { TelegramLinkCard } from "@/components/communication/telegram-link-card";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { ME_KEY, useAppLocale, useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { applyServerErrors, errorText, toastError } from "@/lib/errors";
import { changed, clean, textPatch } from "@/lib/form-values";
import { formatDate } from "@/lib/khmer";
import { setLocale } from "@/lib/locale-store";
import { PHONE_PATTERN } from "@/lib/rules";
import type { Me, SessionItem } from "@/lib/types";

const FIELDS = ["displayName", "phone", "email", "preferredLanguage"] as const;

function ProfileForm({ me }: { me: Me }) {
  const t = useTranslations();
  const client = useQueryClient();
  const invalid = t("common.invalid");
  const schema = z.object({
    displayName: z.string().trim().min(1, t("common.required")).max(200),
    phone: z.string().refine((v) => !clean(v) || PHONE_PATTERN.test(clean(v)!), invalid),
    email: z.union([z.literal(""), z.email(invalid)]),
    preferredLanguage: z.enum(["km", "en"]),
  });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      displayName: me.displayName,
      phone: me.phone ?? "",
      email: me.email ?? "",
      preferredLanguage: me.preferredLanguage,
    },
  });
  const save = useMutation({
    mutationFn: (v: Values) =>
      api<Me>("/api/v1/me", {
        method: "PATCH",
        body: changed(
          // textPatch: an emptied phone / email is sent as "" so the server clears it
          { displayName: v.displayName.trim(), phone: textPatch(v.phone, me.phone), email: textPatch(v.email, me.email),
            preferredLanguage: v.preferredLanguage },
          { displayName: me.displayName, phone: me.phone ?? undefined, email: me.email ?? undefined, preferredLanguage: me.preferredLanguage },
        ),
      }),
    onSuccess: (updated) => {
      client.setQueryData(ME_KEY, updated);
      setLocale(updated.preferredLanguage);
      toast.success(t("common.saved"));
    },
    onError: (e) => applyServerErrors(e, form.setError, FIELDS, t),
  });
  const errors = form.formState.errors;
  const text = (name: "displayName" | "phone" | "email", label: string, extra = {}) => (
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
                <Input id="username" value={me.username} disabled readOnly className="font-mono" />
              </Field>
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
          </FieldGroup>
        </CardContent>
        <CardFooter className="justify-end">
          <Button type="submit" disabled={save.isPending || !form.formState.isDirty}>
            {save.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </CardFooter>
      </Card>
    </form>
  );
}

function Devices() {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const client = useQueryClient();
  const sessions = useQuery({ queryKey: ["sessions"], queryFn: () => api<SessionItem[]>("/api/v1/me/sessions") });
  const end = useMutation({
    mutationFn: (s: SessionItem) =>
      s.current
        ? api<void>("/api/v1/auth/logout", { method: "POST" })
        : api<void>(`/api/v1/me/sessions/${s.id}`, { method: "DELETE" }),
    onSuccess: (_, s) => {
      if (s.current) {
        client.clear();
        router.replace("/login");
      } else {
        client.invalidateQueries({ queryKey: ["sessions"] });
      }
    },
    onError: (e) => toastError(e, t),
  });
  return (
    <Card>
      <CardHeader><CardTitle>{t("me.devices")}</CardTitle></CardHeader>
      <CardContent>
        {sessions.isPending && <Skeleton className="h-16 w-full" />}
        {sessions.isError && <p className="text-destructive text-sm">{errorText(sessions.error, t)}</p>}
        <ul className="divide-y">
          {sessions.data?.map((s) => (
            <li key={s.id} className="flex items-center gap-3 py-3">
              <Smartphone className="text-muted-foreground size-5 shrink-0" />
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="truncate font-medium">{s.deviceName}</span>
                  {s.current && <Badge variant="secondary">{t("me.thisDevice")}</Badge>}
                </div>
                <div className="text-muted-foreground text-xs">
                  {t("me.since", { date: formatDate(s.createdAt, locale) })}
                  {s.lastUsedAt && ` · ${formatDate(s.lastUsedAt, locale)}`}
                </div>
              </div>
              <ConfirmButton
                destructive
                title={`${t("me.endSession")}: ${s.deviceName}?`}
                onConfirm={() => end.mutate(s)}
                trigger={<Button variant="ghost" size="icon-sm" aria-label={t("me.endSession")}><LogOut /></Button>}
              />
            </li>
          ))}
        </ul>
      </CardContent>
    </Card>
  );
}

export default function MePage() {
  const t = useTranslations("me");
  const { data: me } = useMe();
  if (!me) return null;
  return (
    <>
      <PageHeader title={t("title")} />
      <div className="grid gap-6 lg:grid-cols-[1fr_22rem]">
        <ProfileForm key={JSON.stringify(me)} me={me} />
        <div className="space-y-6">
          <TelegramLinkCard />
          <Devices />
        </div>
      </div>
    </>
  );
}
