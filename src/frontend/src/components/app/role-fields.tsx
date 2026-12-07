// req: FR-AUTH-007 (assign role with scope), BR-050 (scope must match role), API-USR-05
"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { PlaceSelect } from "@/components/app/place-select";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf, useDebounced, useDistricts, useProvinces } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { toWesternDigits } from "@/lib/khmer";
import type { Me, Page, RoleItem, SchoolRow } from "@/lib/types";

export type RoleValue = { roleCode: string; schoolId?: string; provinceId?: string; districtId?: string };

/** Roles the caller may see (USER_MANAGE). */
export function useRoles() {
  return useQuery({ queryKey: ["roles"], queryFn: () => api<RoleItem[]>("/api/v1/roles"), staleTime: 10 * 60_000 });
}

/** The school of the caller's first school-scoped role: the default for new users. */
export function callerSchool(me: Me | undefined): string | undefined {
  return me?.roles.find((r) => r.scopeType === "SCHOOL" && r.scopeId)?.scopeId ?? undefined;
}

/** Missing scope field for the chosen role, or null when the value is complete. */
export function roleProblem(value: RoleValue, roles: RoleItem[] | undefined): "roleCode" | "schoolId" | "districtId" | "provinceId" | null {
  const role = roles?.find((r) => r.code === value.roleCode);
  if (!role) return "roleCode";
  if (role.scopeType === "SCHOOL" && !value.schoolId) return "schoolId";
  if (role.scopeType === "DISTRICT" && !value.districtId) return "districtId";
  if (role.scopeType === "PROVINCE" && !value.provinceId) return "provinceId";
  return null;
}

/** Request body: only the scope ID the role needs (API-USR-05). */
export function roleBody(value: RoleValue, roles: RoleItem[] | undefined) {
  const scope = roles?.find((r) => r.code === value.roleCode)?.scopeType;
  return {
    roleCode: value.roleCode,
    schoolId: scope === "SCHOOL" ? value.schoolId : undefined,
    districtId: scope === "DISTRICT" ? value.districtId : undefined,
    provinceId: scope === "PROVINCE" ? value.provinceId : undefined,
  };
}

/** Searchable school select (schools in the caller's scope, 20 per search). */
export function SchoolPicker({ value, onChange, invalid }: { value?: string; onChange: (id?: string) => void; invalid?: boolean }) {
  const t = useTranslations();
  const [q, setQ] = useState("");
  const search = useDebounced(toWesternDigits(q.trim()));
  const schools = useQuery({
    queryKey: ["school-pick", search],
    queryFn: () => api<Page<SchoolRow>>("/api/v1/schools", { query: { q: search, limit: 20, isActive: true } }),
  });
  const items = schools.data?.items ?? [];
  return (
    <div className="grid gap-2 sm:grid-cols-2">
      <Input placeholder={t("schools.searchPlaceholder")} value={q} onChange={(e) => setQ(e.target.value)}
        aria-label={t("common.search")} />
      <Select value={value ?? ""} onValueChange={(v) => onChange(v || undefined)}>
        <SelectTrigger id="schoolId" className="w-full" aria-invalid={invalid}>
          <SelectValue placeholder={t("schools.choose")} />
        </SelectTrigger>
        <SelectContent>
          {value && !items.some((s) => s.id === value) && (
            <SelectItem value={value}>{t("users.schoolId")} {value}</SelectItem>
          )}
          {items.map((s) => (
            <SelectItem key={s.id} value={s.id}>{s.nameKh}{s.emisCode ? ` · ${s.emisCode}` : ""}</SelectItem>
          ))}
        </SelectContent>
      </Select>
    </div>
  );
}

/** Role select plus the scope field that role needs (school, district or province). */
export function RoleFields({ value, onChange, showErrors }: {
  value: RoleValue;
  onChange: (value: RoleValue) => void;
  showErrors: boolean;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const roles = useRoles();
  const provinces = useProvinces();
  const districts = useDistricts(value.provinceId);
  const role = roles.data?.find((r) => r.code === value.roleCode);
  const problem = showErrors ? roleProblem(value, roles.data) : null;
  const required = [{ message: t("common.required") }];

  return (
    <>
      <Field data-invalid={problem === "roleCode"}>
        <FieldLabel htmlFor="roleCode">{t("users.role")}</FieldLabel>
        <Select value={value.roleCode} onValueChange={(roleCode) => onChange({ ...value, roleCode })}>
          <SelectTrigger id="roleCode" className="w-full" aria-invalid={problem === "roleCode"}>
            <SelectValue placeholder={t("schools.choose")} />
          </SelectTrigger>
          <SelectContent>
            {roles.data?.filter((r) => r.code !== "SUPER_ADMIN").map((r) => (
              <SelectItem key={r.code} value={r.code}>{nameOf(r, locale)}</SelectItem>
            ))}
          </SelectContent>
        </Select>
        {problem === "roleCode" && <FieldError errors={required} />}
      </Field>

      {role?.scopeType === "SCHOOL" && (
        <Field data-invalid={problem === "schoolId"}>
          <FieldLabel htmlFor="schoolId">{t("users.school")}</FieldLabel>
          <SchoolPicker value={value.schoolId} invalid={problem === "schoolId"}
            onChange={(schoolId) => onChange({ ...value, schoolId })} />
          {problem === "schoolId" && <FieldError errors={required} />}
        </Field>
      )}

      {(role?.scopeType === "PROVINCE" || role?.scopeType === "DISTRICT") && (
        <div className="grid gap-4 sm:grid-cols-2">
          <Field data-invalid={problem === "provinceId"}>
            <FieldLabel htmlFor="role-province">{t("schools.province")}</FieldLabel>
            <PlaceSelect id="role-province" places={provinces.data} value={value.provinceId}
              invalid={problem === "provinceId"}
              onChange={(provinceId) => onChange({ ...value, provinceId, districtId: undefined })} />
            {problem === "provinceId" && <FieldError errors={required} />}
          </Field>
          {role.scopeType === "DISTRICT" && (
            <Field data-invalid={problem === "districtId"}>
              <FieldLabel htmlFor="role-district">{t("schools.district")}</FieldLabel>
              <PlaceSelect id="role-district" places={districts.data} value={value.districtId}
                disabled={!value.provinceId} invalid={problem === "districtId"}
                onChange={(districtId) => onChange({ ...value, districtId })} />
              {problem === "districtId" && <FieldError errors={required} />}
            </Field>
          )}
        </div>
      )}
    </>
  );
}
