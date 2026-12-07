// req: S1-T15, FR-AUTH-007 (roles and permissions as data), API-ROLE-01..03 (SYSTEM_ADMIN)
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { PageHeader } from "@/components/app/page-header";
import { useRoles } from "@/components/app/role-fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import { cn } from "@/lib/utils";
import type { PermissionItem, RoleItem } from "@/lib/types";

const LOCKED_ROLE = "SUPER_ADMIN";

function RoleEditor({ role, permissions }: { role: RoleItem; permissions: PermissionItem[] }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [draft, setDraft] = useState(() => new Set(role.permissions));
  const locked = role.code === LOCKED_ROLE;
  const dirty = draft.size !== role.permissions.length || role.permissions.some((p) => !draft.has(p));
  const save = useMutation({
    mutationFn: () => api<RoleItem>(`/api/v1/roles/${role.id}/permissions`, {
      method: "PUT",
      body: { permissionCodes: [...draft] },
    }),
    onSuccess: (saved) => {
      client.setQueryData<RoleItem[]>(["roles"], (old) => old?.map((r) => (r.id === saved.id ? saved : r)));
      toast.success(t("common.saved"));
    },
    onError: (e) => toastError(e, t),
  });
  const toggle = (code: string, on: boolean) =>
    setDraft((prev) => {
      const next = new Set(prev);
      if (on) next.add(code);
      else next.delete(code);
      return next;
    });

  return (
    <Card>
      <CardHeader>
        <CardTitle>{nameOf(role, locale)}</CardTitle>
        <CardDescription className="flex flex-wrap gap-2">
          <Badge variant="outline" className="font-mono">{role.code}</Badge>
          <Badge variant="secondary">{t("roles.scope")}: {role.scopeType}</Badge>
          <Badge variant="secondary">{t("roles.rank")}: {formatNumber(role.rank, locale)}</Badge>
        </CardDescription>
      </CardHeader>
      <CardContent className="grid gap-3 sm:grid-cols-2">
        {permissions.map((p) => (
          <Field key={p.code} orientation="horizontal">
            <Checkbox id={`perm-${p.code}`} checked={draft.has(p.code)} disabled={locked}
              onCheckedChange={(on) => toggle(p.code, on === true)} />
            <FieldContent>
              <FieldLabel htmlFor={`perm-${p.code}`} className="font-mono text-xs">{p.code}</FieldLabel>
              <FieldDescription className="text-xs">{p.description}</FieldDescription>
            </FieldContent>
          </Field>
        ))}
      </CardContent>
      {!locked && (
        <CardFooter className="justify-end gap-2">
          <Button variant="outline" disabled={!dirty} onClick={() => setDraft(new Set(role.permissions))}>
            {t("common.cancel")}
          </Button>
          <Button disabled={!dirty || save.isPending} onClick={() => save.mutate()}>
            {save.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </CardFooter>
      )}
    </Card>
  );
}

export default function RolesPage() {
  const t = useTranslations();
  const locale = useAppLocale();
  const roles = useRoles();
  const permissions = useQuery({
    queryKey: ["permissions"],
    queryFn: () => api<PermissionItem[]>("/api/v1/permissions"),
    staleTime: 10 * 60_000,
  });
  const [selected, setSelected] = useState<string>();
  const sorted = [...(roles.data ?? [])].sort((a, b) => b.rank - a.rank);
  const role = sorted.find((r) => r.id === selected) ?? sorted[0];
  const error = roles.error ?? permissions.error;

  return (
    <>
      <PageHeader title={t("roles.title")} description={t("roles.subtitle")} />
      {error && <p className="text-destructive">{errorText(error, t)}</p>}
      {(roles.isPending || permissions.isPending) && !error && <Skeleton className="h-96 w-full" />}
      {role && permissions.data && (
        <div className="grid gap-6 md:grid-cols-[14rem_1fr]">
          <nav className="flex gap-1 overflow-x-auto md:flex-col" aria-label={t("roles.title")}>
            {sorted.map((r) => (
              <Button key={r.id} variant="ghost"
                className={cn("justify-start", r.id === role.id && "bg-accent text-accent-foreground")}
                aria-current={r.id === role.id ? "page" : undefined}
                onClick={() => setSelected(r.id)}>
                {nameOf(r, locale)}
              </Button>
            ))}
          </nav>
          {/* key: switching role or a saved change starts a fresh draft */}
          <RoleEditor key={`${role.id}-${role.permissions.join()}`} role={role} permissions={permissions.data} />
        </div>
      )}
    </>
  );
}
