// req: FR-TRF-001 (transfer out: reason, letter number, to school), API-TRF-01 (request), API-TRF-06 (school search),
//      BR-013 (one waiting transfer per student)
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowRightLeft, Check, LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Controller, useForm, useWatch } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { studentKey } from "@/components/people/student-form";
import { CodeSelect, TextField, today } from "@/components/people/fields";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf, useDebounced } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import { formatNumber } from "@/lib/khmer";
import type { SchoolOption, Student, TransferRow, TransferType } from "@/lib/types";

/** Types a sending school can request (FROM_OUTSIDE is recorded by the receiving school). */
export const OUT_TYPES: TransferType[] = ["MID_YEAR", "BETWEEN_YEARS", "LEVEL_CHANGE", "TO_OUTSIDE"];
const FIELDS = ["transferType", "toSchoolId", "reason", "transferLetterNo", "leftOn"] as const;

/** Query key of the transfer lists (refresh after a change). */
export const TRANSFERS_KEY = "transfers";

function useSchema() {
  const t = useTranslations();
  const required = t("common.required");
  return z.object({
    transferType: z.string().min(1, required),
    toSchoolId: z.string(),
    reason: z.string().trim().min(1, required).max(300),
    transferLetterNo: z.string().max(50),
    leftOn: z.string(),
  }).superRefine((v, ctx) => {
    if (v.transferType !== "TO_OUTSIDE" && !v.toSchoolId) {
      ctx.addIssue({ code: "custom", path: ["toSchoolId"], message: required });
    }
  });
}
type Values = z.infer<ReturnType<typeof useSchema>>;

/** Finds a school by name or EMIS code (at least 2 letters). */
export function SchoolSearch({ value, onChange, error, excludeId }: {
  value: SchoolOption | null;
  onChange: (school: SchoolOption | null) => void;
  error?: { message?: string };
  excludeId?: string;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const [q, setQ] = useState("");
  const term = useDebounced(q.trim());
  const found = useQuery({
    queryKey: ["transfer-schools", term],
    queryFn: () => api<SchoolOption[]>("/api/v1/transfers/schools", { query: { q: term } }),
    enabled: term.length >= 2,
  });
  const options = (found.data ?? []).filter((s) => s.id !== excludeId);
  return (
    <Field data-invalid={!!error}>
      <FieldLabel htmlFor="tr-school">{t("records.transfer.toSchool")}</FieldLabel>
      <Input id="tr-school" value={q} aria-invalid={!!error} placeholder={t("records.transfer.searchSchool")}
        onChange={(e) => { setQ(e.target.value); onChange(null); }} />
      {value && (
        <p className="flex items-center gap-1 text-sm font-medium"><Check className="size-4" />{nameOf(value, locale)}</p>
      )}
      {!value && term.length >= 2 && found.isSuccess && (
        options.length === 0 ? (
          <p className="text-muted-foreground text-sm">{t("records.transfer.noSchool")}</p>
        ) : (
          <ul className="max-h-48 divide-y overflow-y-auto rounded-md border">
            {options.map((s) => (
              <li key={s.id}>
                <button type="button" className="hover:bg-muted w-full px-3 py-2 text-left text-sm"
                  onClick={() => { onChange(s); setQ(nameOf(s, locale)); }}>
                  <span className="font-medium">{nameOf(s, locale)}</span>
                  <span className="text-muted-foreground block text-xs">
                    {[s.emisCode && formatNumber(s.emisCode, locale), s.districtName, s.provinceName].filter(Boolean).join(" · ")}
                  </span>
                </button>
              </li>
            ))}
          </ul>
        )
      )}
      <FieldError errors={[error]} />
    </Field>
  );
}

/**
 * 전출 신청. Transfer the student out: type, receiving school (none for a school outside the system), reason,
 * letter number and last day. The receiving school then accepts or rejects (outside: done at once).
 */
export function TransferOutButton({ student }: { student: Student }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [school, setSchool] = useState<SchoolOption | null>(null);
  const schema = useSchema();
  const empty: Values = { transferType: "MID_YEAR", toSchoolId: "", reason: "", transferLetterNo: "", leftOn: today() };
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: empty });
  const type = useWatch({ control: form.control, name: "transferType" });
  const close = () => { setOpen(false); setSchool(null); form.reset(empty); };
  const send = useMutation({
    mutationFn: (v: Values) => api<TransferRow>("/api/v1/transfers", {
      method: "POST",
      body: {
        studentId: Number(student.id),
        transferType: v.transferType,
        toSchoolId: v.transferType === "TO_OUTSIDE" ? undefined : Number(v.toSchoolId),
        reason: v.reason.trim(),
        transferLetterNo: clean(v.transferLetterNo),
        leftOn: v.leftOn || undefined,
      },
    }),
    onSuccess: (row) => {
      client.invalidateQueries({ queryKey: studentKey(student.id) });
      client.invalidateQueries({ queryKey: [TRANSFERS_KEY] });
      client.invalidateQueries({ queryKey: ["history", student.id] });
      toast.success(row.status === "ACCEPTED" ? t("records.transfer.done") : t("records.transfer.requested"));
      close();
    },
    onError: (e) => applyServerErrors(e, form.setError, FIELDS, t),
  });
  const errors = form.formState.errors;
  return (
    <>
      <Button variant="outline" onClick={() => setOpen(true)}><ArrowRightLeft />{t("records.transfer.out")}</Button>
      <Dialog open={open} onOpenChange={(o) => (o ? setOpen(true) : close())}>
        <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-lg">
          <DialogHeader>
            <DialogTitle>{t("records.transfer.outTitle", { name: student.nameKh })}</DialogTitle>
            <DialogDescription className="sr-only">{t("records.transfer.outTitle", { name: student.nameKh })}</DialogDescription>
          </DialogHeader>
          <form id="transfer-out" noValidate onSubmit={form.handleSubmit((v) => send.mutate(v))}>
            <FieldGroup>
              <Controller control={form.control} name="transferType" render={({ field }) => (
                <CodeSelect id="tr-type" label={t("records.transfer.type")} value={field.value}
                  onChange={(v) => { field.onChange(v); if (v === "TO_OUTSIDE") { setSchool(null); form.setValue("toSchoolId", ""); } }}
                  options={OUT_TYPES} error={errors.transferType}
                  optionLabel={(c) => t(`records.transfer.types.${c}` as "records.transfer.types.MID_YEAR")} />
              )} />
              {type !== "TO_OUTSIDE" && (
                <SchoolSearch value={school} excludeId={student.schoolId} error={errors.toSchoolId}
                  onChange={(s) => { setSchool(s); form.setValue("toSchoolId", s?.id ?? "", { shouldValidate: !!s }); }} />
              )}
              <Field data-invalid={!!errors.reason}>
                <FieldLabel htmlFor="tr-reason">{t("records.transfer.reason")}</FieldLabel>
                <Textarea id="tr-reason" rows={2} maxLength={300} aria-invalid={!!errors.reason} {...form.register("reason")} />
                <FieldError errors={[errors.reason]} />
              </Field>
              <div className="grid gap-6 sm:grid-cols-2">
                <TextField id="tr-letter" label={t("records.transfer.letterNo")} optional maxLength={50}
                  error={errors.transferLetterNo} {...form.register("transferLetterNo")} />
                <TextField id="tr-leftOn" type="date" label={t("records.transfer.leftOn")} error={errors.leftOn}
                  {...form.register("leftOn")} />
              </div>
            </FieldGroup>
          </form>
          <DialogFooter>
            <Button variant="outline" onClick={close}>{t("common.cancel")}</Button>
            <Button type="submit" form="transfer-out" disabled={send.isPending}>
              {send.isPending && <LoaderCircle className="animate-spin" />}
              {t("records.transfer.out")}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </>
  );
}
