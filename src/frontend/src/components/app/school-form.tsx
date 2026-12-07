// req: S1-T15, FR-ORG-001, API-SCH-03 (create), API-SCH-04 (update with version), API-SCH-05 (levels)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { Controller, useForm, useWatch } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { PlaceSelect } from "@/components/app/place-select";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldError, FieldGroup, FieldLabel, FieldLegend, FieldSet } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf, useCommunes, useDistricts, useLevels, useProvinces } from "@/hooks/use-reference";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { changed, clean } from "@/lib/form-values";
import { PHONE_PATTERN } from "@/lib/rules";
import type { School } from "@/lib/types";

const FIELDS = ["nameKh", "nameEn", "emisCode", "districtId", "communeId", "village", "phone", "email", "levelIds"] as const;

const num = (v: string | undefined) => (v ? Number(v) : undefined);

/** Create form ({@code school} absent) or edit form for one school. */
export function SchoolForm({ school, readOnly }: { school?: School; readOnly?: boolean }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const client = useQueryClient();

  const required = t("common.required");
  const invalid = t("common.invalid");
  const optionalPhone = z.string().refine((v) => !clean(v) || PHONE_PATTERN.test(clean(v)!), invalid);
  const schema = z.object({
    nameKh: z.string().trim().min(1, required).max(200),
    nameEn: z.string().max(200),
    emisCode: z.string().max(20),
    provinceId: z.string().min(1, required),
    districtId: z.string().min(1, required),
    communeId: z.string(),
    village: z.string().max(100),
    phone: optionalPhone,
    email: z.union([z.literal(""), z.email(invalid)]),
    levelIds: z.array(z.string()).min(1, required),
    isActive: z.boolean(),
  });
  type Values = z.infer<typeof schema>;

  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      nameKh: school?.nameKh ?? "",
      nameEn: school?.nameEn ?? "",
      emisCode: school?.emisCode ?? "",
      provinceId: school?.provinceId ?? "",
      districtId: school?.districtId ?? "",
      communeId: school?.communeId ?? "",
      village: school?.village ?? "",
      phone: school?.phone ?? "",
      email: school?.email ?? "",
      levelIds: school?.levelIds ?? [],
      isActive: school?.active ?? true,
    },
  });
  const provinceId = useWatch({ control: form.control, name: "provinceId" });
  const districtId = useWatch({ control: form.control, name: "districtId" });
  const provinces = useProvinces();
  const districts = useDistricts(provinceId || undefined);
  const communes = useCommunes(districtId || undefined);
  const levels = useLevels();

  const save = useMutation({
    mutationFn: async (v: Values) => {
      const fields = {
        emisCode: clean(v.emisCode),
        nameKh: v.nameKh.trim(),
        nameEn: clean(v.nameEn),
        districtId: num(v.districtId),
        communeId: num(v.communeId),
        village: clean(v.village),
        phone: clean(v.phone),
        email: clean(v.email),
      };
      const levelIds = v.levelIds.map(Number);
      if (!school) {
        return api<School>("/api/v1/schools", {
          method: "POST",
          body: { ...fields, levelIds },
          idempotencyKey: newIdempotencyKey(),
        });
      }
      const original = {
        emisCode: school.emisCode ?? undefined,
        nameKh: school.nameKh,
        nameEn: school.nameEn ?? undefined,
        districtId: num(school.districtId),
        communeId: num(school.communeId ?? undefined),
        village: school.village ?? undefined,
        phone: school.phone ?? undefined,
        email: school.email ?? undefined,
      };
      const patch = { ...changed(fields, original), isActive: v.isActive !== school.active ? v.isActive : undefined };
      let updated = school;
      if (Object.values(patch).some((x) => x !== undefined)) {
        updated = await api<School>(`/api/v1/schools/${school.id}`, {
          method: "PATCH",
          body: { version: school.version, ...patch },
        });
      }
      const sameLevels = [...v.levelIds].sort().join() === [...school.levelIds].sort().join();
      if (!sameLevels) {
        updated = await api<School>(`/api/v1/schools/${school.id}/levels`, { method: "PUT", body: { levelIds } });
      }
      return updated;
    },
    onSuccess: (saved) => {
      client.setQueryData(["school", saved.id], saved);
      client.invalidateQueries({ queryKey: ["schools"] });
      if (school) {
        toast.success(t("common.saved"));
        form.reset(form.getValues());
      } else {
        toast.success(t("schools.created"));
        router.replace(`/schools/${saved.id}`);
      }
    },
    onError: (e) => {
      applyServerErrors(e, form.setError, FIELDS, t);
      // Someone else saved first: load their version so the next save can succeed.
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT" && school) {
        client.invalidateQueries({ queryKey: ["school", school.id] });
      }
    },
  });

  const errors = form.formState.errors;
  const text = (name: "nameKh" | "nameEn" | "emisCode" | "village" | "phone" | "email", label: string, extra = {}) => (
    <Field data-invalid={!!errors[name]}>
      <FieldLabel htmlFor={name}>{label}</FieldLabel>
      <Input id={name} aria-invalid={!!errors[name]} disabled={readOnly} {...extra} {...form.register(name)} />
      <FieldError errors={[errors[name]]} />
    </Field>
  );

  return (
    <form onSubmit={form.handleSubmit((v) => save.mutate(v))} noValidate>
      <Card>
        <CardContent>
          <FieldGroup>
            <div className="grid gap-6 md:grid-cols-2">
              {text("nameKh", t("schools.nameKh"), { lang: "km" })}
              {text("nameEn", t("schools.nameEn"), { lang: "en" })}
              {text("emisCode", t("schools.emisCode"), { inputMode: "numeric" })}
              {text("phone", t("schools.phone"), { type: "tel", inputMode: "tel" })}
              {text("email", t("schools.email"), { type: "email" })}
            </div>

            <div className="grid gap-6 md:grid-cols-3">
              <Field data-invalid={!!errors.provinceId}>
                <FieldLabel htmlFor="provinceId">{t("schools.province")}</FieldLabel>
                <Controller control={form.control} name="provinceId" render={({ field }) => (
                  <PlaceSelect id="provinceId" places={provinces.data} value={field.value || undefined}
                    disabled={readOnly} invalid={!!errors.provinceId}
                    onChange={(v) => {
                      field.onChange(v ?? "");
                      form.setValue("districtId", "");
                      form.setValue("communeId", "");
                    }} />
                )} />
                <FieldError errors={[errors.provinceId]} />
              </Field>
              <Field data-invalid={!!errors.districtId}>
                <FieldLabel htmlFor="districtId">{t("schools.district")}</FieldLabel>
                <Controller control={form.control} name="districtId" render={({ field }) => (
                  <PlaceSelect id="districtId" places={districts.data} value={field.value || undefined}
                    disabled={readOnly || !provinceId} invalid={!!errors.districtId}
                    onChange={(v) => { field.onChange(v ?? ""); form.setValue("communeId", ""); }} />
                )} />
                <FieldError errors={[errors.districtId]} />
              </Field>
              <Field>
                <FieldLabel htmlFor="communeId">
                  {t("schools.commune")} <span className="text-muted-foreground font-normal">({t("common.optional")})</span>
                </FieldLabel>
                <Controller control={form.control} name="communeId" render={({ field }) => (
                  <PlaceSelect id="communeId" places={communes.data} value={field.value || undefined}
                    disabled={readOnly || !districtId} onChange={(v) => field.onChange(v ?? "")} />
                )} />
              </Field>
            </div>
            {text("village", t("schools.village"))}

            <FieldSet data-invalid={!!errors.levelIds}>
              <FieldLegend variant="label">{t("schools.levels")}</FieldLegend>
              <Controller control={form.control} name="levelIds" render={({ field }) => (
                <div className="flex flex-wrap gap-4">
                  {levels.data?.map((l) => (
                    <Field key={l.id} orientation="horizontal" className="w-auto">
                      <Checkbox id={`level-${l.id}`} disabled={readOnly}
                        checked={field.value.includes(l.id)}
                        onCheckedChange={(on) =>
                          field.onChange(on ? [...field.value, l.id] : field.value.filter((x) => x !== l.id))} />
                      <FieldLabel htmlFor={`level-${l.id}`} className="font-normal">{nameOf(l, locale)}</FieldLabel>
                    </Field>
                  ))}
                </div>
              )} />
              <FieldError errors={[errors.levelIds]} />
            </FieldSet>

            {school && (
              <Controller control={form.control} name="isActive" render={({ field }) => (
                <Field orientation="horizontal" className="w-auto">
                  <Switch id="isActive" checked={field.value} onCheckedChange={field.onChange} disabled={readOnly} />
                  <FieldLabel htmlFor="isActive">{t("common.active")}</FieldLabel>
                </Field>
              )} />
            )}
          </FieldGroup>
        </CardContent>
        {!readOnly && (
          <CardFooter className="justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => (school ? form.reset() : router.back())}>
              {t("common.cancel")}
            </Button>
            <Button type="submit" disabled={save.isPending || (!!school && !form.formState.isDirty)}>
              {save.isPending && <LoaderCircle className="animate-spin" />}
              {school ? t("common.save") : t("common.create")}
            </Button>
          </CardFooter>
        )}
      </Card>
    </form>
  );
}

