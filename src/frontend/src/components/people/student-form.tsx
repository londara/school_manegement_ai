// req: FR-STU-001 (register), FR-STU-002 (temporary ID → official ID, history kept), FR-STU-005 (class S data
//      only with permission), BR-001 (one record per child: duplicate check), BR-003, BR-009, API-STU-03/04/05
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, ShieldAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { Controller, useForm, useWatch } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { PlaceSelect } from "@/components/app/place-select";
import { useSchoolHref } from "@/components/app/school-choice";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter } from "@/components/ui/card";
import {
  Field,
  FieldContent,
  FieldDescription,
  FieldGroup,
  FieldLabel,
  FieldLegend,
  FieldSeparator,
  FieldSet,
} from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { useCommunes, useDistricts, useProvinces } from "@/hooks/use-reference";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import { formatDate, formatNumber } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { Place, School, Sensitive, Student } from "@/lib/types";
import { CodeSelect, dateInput, TextField, textPatch, today } from "./fields";

const FIELDS = ["studentCode", "nameKh", "nameLatin", "gender", "dateOfBirth", "placeOfBirth", "communeId", "village",
  "addressDetail", "ethnicity", "disabilityNote", "idPoorLevel", "idPoorNumber"] as const;

/** Query key of one student's details. */
export const studentKey = (id: string) => ["student", id] as const;

type SensitiveValues = {
  ethnicity: string;
  hasDisability: boolean;
  disabilityNote: string;
  isIdPoor: boolean;
  idPoorLevel: string;
  idPoorNumber: string;
};

const sensitiveValues = (s: Sensitive | null | undefined): SensitiveValues => ({
  ethnicity: s?.ethnicity ?? "",
  hasDisability: !!s?.hasDisability,
  disabilityNote: s?.disabilityNote ?? "",
  isIdPoor: !!s?.isIdPoor,
  idPoorLevel: s?.idPoorLevel ? String(s.idPoorLevel) : "",
  idPoorNumber: s?.idPoorNumber ?? "",
});

/** The class S request body: details only when their switch is on (the server replaces all fields). */
const sensitiveBody = (v: SensitiveValues) => ({
  ethnicity: clean(v.ethnicity),
  hasDisability: v.hasDisability,
  disabilityNote: v.hasDisability ? clean(v.disabilityNote) : undefined,
  isIdPoor: v.isIdPoor,
  idPoorLevel: v.isIdPoor && v.idPoorLevel ? Number(v.idPoorLevel) : undefined,
  idPoorNumber: v.isIdPoor ? clean(v.idPoorNumber) : undefined,
});

/**
 * 학생 등록/수정 폼. Create form ({@code student} absent, needs {@code schoolId}) or edit form. The address
 * starts in the school's district. Sensitive (class S) fields are rendered only when the user may see them.
 */
export function StudentForm({ student, schoolId, readOnly }: { student?: Student; schoolId?: string; readOnly?: boolean }) {
  const sid = student?.schoolId ?? schoolId;
  const school = useQuery({
    queryKey: ["school", sid],
    queryFn: () => api<School>(`/api/v1/schools/${sid}`),
    enabled: !!sid,
    staleTime: 5 * 60_000,
    retry: false,
  });
  if (sid && school.isPending) return <Skeleton className="h-96 w-full" />;
  return <StudentFormBody student={student} schoolId={sid} readOnly={readOnly} home={school.data} />;
}

function StudentFormBody({ student, schoolId, readOnly, home }: {
  student?: Student;
  schoolId?: string;
  readOnly?: boolean;
  home?: School;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const href = useSchoolHref();
  const client = useQueryClient();
  const { data: me } = useMe();
  const [duplicate, setDuplicate] = useState<{ message: string; values: Values } | null>(null);
  const showSensitive = student ? student.sensitiveVisible : can(me, "STUDENT_SENSITIVE_VIEW");

  const required = t("common.required");
  const invalid = t("common.invalid");
  const schema = z.object({
    studentCode: z.string().max(30),
    nameKh: z.string().trim().min(1, required).max(200),
    nameLatin: z.string().max(200),
    gender: z.string().min(1, required),
    dateOfBirth: z.string().min(1, required).refine((v) => v < today(), invalid),
    placeOfBirth: z.string().max(200),
    provinceId: z.string(),
    districtId: z.string(),
    communeId: z.string(),
    village: z.string().max(100),
    addressDetail: z.string().max(300),
    ethnicity: z.string().max(50),
    hasDisability: z.boolean(),
    disabilityNote: z.string().max(300),
    isIdPoor: z.boolean(),
    idPoorLevel: z.string(),
    idPoorNumber: z.string().max(30),
  });
  type Values = z.infer<typeof schema>;

  const original = sensitiveValues(student?.sensitive);
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      studentCode: student?.studentCode ?? "",
      nameKh: student?.nameKh ?? "",
      nameLatin: student?.nameLatin ?? "",
      gender: student?.gender ?? "",
      dateOfBirth: dateInput(student?.dateOfBirth),
      placeOfBirth: student?.placeOfBirth ?? "",
      provinceId: home?.provinceId ?? "",
      districtId: home?.districtId ?? "",
      communeId: student?.communeId ?? "",
      village: student?.village ?? "",
      addressDetail: student?.addressDetail ?? "",
      ...original,
    },
  });
  const [provinceId, districtId, communeId, hasDisability, isIdPoor] = useWatch({
    control: form.control,
    name: ["provinceId", "districtId", "communeId", "hasDisability", "isIdPoor"],
  });
  const provinces = useProvinces();
  const districts = useDistricts(provinceId || undefined);
  const communes = useCommunes(districtId || undefined);
  // The saved commune may lie outside the chosen district: keep it selectable so it is not lost.
  const communeChoices: Place[] | undefined = communes.data && communeId && !communes.data.some((c) => c.id === communeId)
    ? [...communes.data, { id: communeId, parentId: null, code: communeId, nameKh: `#${communeId}`, nameEn: `#${communeId}` }]
    : communes.data;

  const save = useMutation({
    mutationFn: async ({ v, confirmDuplicate }: { v: Values; confirmDuplicate: boolean }) => {
      const sensitive = sensitiveBody(v);
      if (!student) {
        const anySensitive = !!sensitive.ethnicity || sensitive.hasDisability || sensitive.isIdPoor;
        return api<Student>("/api/v1/students", {
          method: "POST",
          idempotencyKey: newIdempotencyKey(), // one key per submit attempt
          body: {
            schoolId: Number(schoolId),
            studentCode: clean(v.studentCode),
            nameKh: v.nameKh.trim(),
            nameLatin: clean(v.nameLatin),
            gender: v.gender,
            dateOfBirth: v.dateOfBirth,
            placeOfBirth: clean(v.placeOfBirth),
            communeId: v.communeId ? Number(v.communeId) : undefined,
            village: clean(v.village),
            addressDetail: clean(v.addressDetail),
            // Never sent without STUDENT_SENSITIVE_VIEW (the server would answer 403).
            sensitive: showSensitive && anySensitive ? sensitive : undefined,
            confirmDuplicate: confirmDuplicate || undefined,
          },
        });
      }
      const sensitiveChanged = JSON.stringify(sensitive) !== JSON.stringify(sensitiveBody(original));
      const code = clean(v.studentCode);
      return api<Student>(`/api/v1/students/${student.id}`, {
        method: "PATCH",
        body: {
          version: student.version,
          studentCode: code && code !== student.studentCode ? code : undefined,
          nameKh: v.nameKh.trim() !== student.nameKh ? v.nameKh.trim() : undefined,
          nameLatin: textPatch(v.nameLatin, student.nameLatin),
          gender: v.gender !== student.gender ? v.gender : undefined,
          dateOfBirth: v.dateOfBirth !== dateInput(student.dateOfBirth) ? v.dateOfBirth : undefined,
          placeOfBirth: textPatch(v.placeOfBirth, student.placeOfBirth),
          communeId: v.communeId && v.communeId !== (student.communeId ?? "") ? Number(v.communeId) : undefined,
          village: textPatch(v.village, student.village),
          addressDetail: textPatch(v.addressDetail, student.addressDetail),
          sensitive: showSensitive && sensitiveChanged ? sensitive : undefined,
        },
      });
    },
    onSuccess: (saved) => {
      setDuplicate(null);
      client.setQueryData(studentKey(saved.id), saved);
      client.invalidateQueries({ queryKey: ["students"] });
      if (student) {
        toast.success(t("common.saved"));
        form.reset(form.getValues());
      } else {
        toast.success(t("people.students.created"));
        router.replace(href(`/students/${saved.id}`));
      }
    },
    onError: (e, { v }) => {
      if (e instanceof ApiError && e.code === "POSSIBLE_DUPLICATE_STUDENT") {
        setDuplicate({ message: e.message, values: v });
        return;
      }
      setDuplicate(null);
      if (e instanceof ApiError && e.code === "DUPLICATE_CODE") {
        form.setError("studentCode", { type: "server", message: e.message });
        return;
      }
      applyServerErrors(e, form.setError, FIELDS, t);
      if (e instanceof ApiError && e.code === "VERSION_CONFLICT" && student) {
        client.invalidateQueries({ queryKey: studentKey(student.id) });
      }
    },
  });

  const errors = form.formState.errors;
  return (
    <>
      <form onSubmit={form.handleSubmit((v) => save.mutate({ v, confirmDuplicate: false }))} noValidate>
        <Card>
          <CardContent>
            <FieldGroup>
              <div className="grid gap-6 md:grid-cols-2">
                <TextField id="nameKh" label={t("people.nameKh")} lang="km" disabled={readOnly}
                  error={errors.nameKh} {...form.register("nameKh")} />
                <TextField id="nameLatin" label={t("people.nameLatin")} lang="en" optional disabled={readOnly}
                  error={errors.nameLatin} {...form.register("nameLatin")} />
                <Controller control={form.control} name="gender" render={({ field }) => (
                  <CodeSelect id="gender" label={t("people.gender")} value={field.value} onChange={field.onChange}
                    options={["M", "F"]} disabled={readOnly} error={errors.gender}
                    optionLabel={(g) => t(`people.genders.${g}` as "people.genders.M")} />
                )} />
                <TextField id="dateOfBirth" type="date" label={t("people.dateOfBirth")} max={today()}
                  disabled={readOnly} error={errors.dateOfBirth} {...form.register("dateOfBirth")} />
                <div className="space-y-2 md:col-span-2">
                  <TextField id="studentCode" label={t("people.students.studentCode")} optional={!student}
                    autoCapitalize="characters" disabled={readOnly} error={errors.studentCode}
                    hint={student ? (student.temporary ? t("people.students.temporaryHint") : undefined)
                      : t("people.students.studentCodeHint")}
                    {...form.register("studentCode")} />
                  {student?.temporary && <Badge variant="outline">{t("people.students.temporary")}</Badge>}
                </div>
                <TextField id="placeOfBirth" label={t("people.students.placeOfBirth")} optional disabled={readOnly}
                  error={errors.placeOfBirth} {...form.register("placeOfBirth")} />
              </div>

              {student && student.codeChanges.length > 0 && (
                <div className="space-y-1">
                  <p className="text-sm font-medium">{t("people.students.codeHistory")}</p>
                  <ul className="text-muted-foreground space-y-1 text-sm">
                    {student.codeChanges.map((c) => (
                      <li key={`${c.oldCode}-${c.changedAt}`}>
                        <span className="font-mono">
                          {t("people.students.codeChange", {
                            old: formatNumber(c.oldCode, locale),
                            new: formatNumber(c.newCode, locale),
                          })}
                        </span>
                        {" · "}{formatDate(c.changedAt, locale)}
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              <FieldSeparator />
              <FieldSet>
                <FieldLegend variant="label">{t("people.students.address")}</FieldLegend>
                <div className="grid gap-6 md:grid-cols-3">
                  <Field>
                    <FieldLabel htmlFor="provinceId">{t("people.students.province")}</FieldLabel>
                    <Controller control={form.control} name="provinceId" render={({ field }) => (
                      <PlaceSelect id="provinceId" places={provinces.data} value={field.value || undefined}
                        disabled={readOnly} onChange={(v) => {
                          field.onChange(v ?? "");
                          form.setValue("districtId", "");
                          form.setValue("communeId", "", { shouldDirty: true });
                        }} />
                    )} />
                  </Field>
                  <Field>
                    <FieldLabel htmlFor="districtId">{t("people.students.district")}</FieldLabel>
                    <Controller control={form.control} name="districtId" render={({ field }) => (
                      <PlaceSelect id="districtId" places={districts.data} value={field.value || undefined}
                        disabled={readOnly || !provinceId} onChange={(v) => {
                          field.onChange(v ?? "");
                          form.setValue("communeId", "", { shouldDirty: true });
                        }} />
                    )} />
                  </Field>
                  <Field>
                    <FieldLabel htmlFor="communeId">
                      {t("people.students.commune")}
                      <span className="text-muted-foreground font-normal">({t("common.optional")})</span>
                    </FieldLabel>
                    <Controller control={form.control} name="communeId" render={({ field }) => (
                      <PlaceSelect id="communeId" places={communeChoices} value={field.value || undefined}
                        disabled={readOnly || !districtId} onChange={(v) => field.onChange(v ?? "")} />
                    )} />
                  </Field>
                </div>
                <div className="grid gap-6 md:grid-cols-2">
                  <TextField id="village" label={t("people.students.village")} optional disabled={readOnly}
                    error={errors.village} {...form.register("village")} />
                  <TextField id="addressDetail" label={t("people.students.addressDetail")} optional
                    disabled={readOnly} error={errors.addressDetail} {...form.register("addressDetail")} />
                </div>
              </FieldSet>

              {showSensitive && (
                <>
                  <FieldSeparator />
                  <FieldSet data-testid="sensitive-section">
                    <FieldLegend className="flex items-center gap-2">
                      <ShieldAlert className="size-4" />{t("people.students.sensitive.title")}
                    </FieldLegend>
                    <FieldDescription>{t("people.students.sensitive.hint")}</FieldDescription>
                    <TextField id="ethnicity" label={t("people.students.sensitive.ethnicity")} optional
                      disabled={readOnly} error={errors.ethnicity} {...form.register("ethnicity")} />
                    <Controller control={form.control} name="hasDisability" render={({ field }) => (
                      <Field orientation="horizontal">
                        <Switch id="hasDisability" checked={field.value} onCheckedChange={field.onChange}
                          disabled={readOnly} />
                        <FieldContent>
                          <FieldLabel htmlFor="hasDisability">{t("people.students.sensitive.hasDisability")}</FieldLabel>
                        </FieldContent>
                      </Field>
                    )} />
                    {hasDisability && (
                      <TextField id="disabilityNote" label={t("people.students.sensitive.disabilityNote")} optional
                        disabled={readOnly} error={errors.disabilityNote} {...form.register("disabilityNote")} />
                    )}
                    <Controller control={form.control} name="isIdPoor" render={({ field }) => (
                      <Field orientation="horizontal">
                        <Switch id="isIdPoor" checked={field.value} onCheckedChange={field.onChange}
                          disabled={readOnly} />
                        <FieldContent>
                          <FieldLabel htmlFor="isIdPoor">{t("people.students.sensitive.isIdPoor")}</FieldLabel>
                        </FieldContent>
                      </Field>
                    )} />
                    {isIdPoor && (
                      <div className="grid gap-6 md:grid-cols-2">
                        <Controller control={form.control} name="idPoorLevel" render={({ field }) => (
                          <CodeSelect id="idPoorLevel" label={t("people.students.sensitive.idPoorLevel")} optional
                            value={field.value} onChange={field.onChange} options={["1", "2"]} disabled={readOnly}
                            error={errors.idPoorLevel}
                            optionLabel={(l) => t("people.students.sensitive.level", { level: formatNumber(l, locale) })} />
                        )} />
                        <TextField id="idPoorNumber" label={t("people.students.sensitive.idPoorNumber")} optional
                          disabled={readOnly} error={errors.idPoorNumber} {...form.register("idPoorNumber")} />
                      </div>
                    )}
                  </FieldSet>
                </>
              )}
            </FieldGroup>
          </CardContent>
          {!readOnly && (
            <CardFooter className="justify-end gap-2">
              <Button type="button" variant="outline" onClick={() => (student ? form.reset() : router.back())}>
                {t("common.cancel")}
              </Button>
              <Button type="submit" disabled={save.isPending || (!!student && !form.formState.isDirty)}>
                {save.isPending && <LoaderCircle className="animate-spin" />}
                {student ? t("common.save") : t("common.create")}
              </Button>
            </CardFooter>
          )}
        </Card>
      </form>

      <AlertDialog open={!!duplicate} onOpenChange={(open) => { if (!open) setDuplicate(null); }}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{t("people.students.duplicateTitle")}</AlertDialogTitle>
            <AlertDialogDescription>{duplicate?.message}</AlertDialogDescription>
          </AlertDialogHeader>
          <p className="text-muted-foreground text-sm">{t("people.students.duplicateBody")}</p>
          <AlertDialogFooter>
            <AlertDialogCancel>{t("common.cancel")}</AlertDialogCancel>
            <AlertDialogAction disabled={save.isPending} onClick={(e) => {
              e.preventDefault(); // keep the dialog until the resend answers
              if (duplicate) save.mutate({ v: duplicate.values, confirmDuplicate: true });
            }}>
              {save.isPending && <LoaderCircle className="animate-spin" />}
              {t("people.students.createAnyway")}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}
