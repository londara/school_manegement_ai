// req: FR-ADM-004, FR-STU-001, FR-STU-004 — shared inputs, labels and helpers of the staff and student screens.
"use client";

import { useTranslations } from "next-intl";
import type { ComponentProps, ReactNode } from "react";
import type { FieldError as HookFieldError } from "react-hook-form";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { clean } from "@/lib/form-values";
import { formatNumber, type Locale } from "@/lib/khmer";
import type { Position, Relationship } from "@/lib/types";

export const POSITIONS: Position[] = ["DIRECTOR", "DEPUTY_DIRECTOR", "TEACHER", "ADMIN_STAFF", "LIBRARIAN", "OTHER"];
export const RELATIONSHIPS: Relationship[] = ["FATHER", "MOTHER", "GRANDPARENT", "SIBLING", "GUARDIAN", "OTHER"];
export const LOGIN_ROLES = ["TEACHER", "SCHOOL_ADMIN", "SCHOOL_DIRECTOR"] as const;

/** Select value meaning "not chosen" (Radix Select cannot use an empty string as an item value). */
export const NONE = "none";

/** Today as yyyy-mm-dd in the browser's time zone (for date inputs). */
export function today(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

/** The yyyy-mm-dd part of an API date (or empty). */
export const dateInput = (value: string | null | undefined) => (value ? value.slice(0, 10) : "");

/**
 * A calendar day (yyyy-mm-dd) as dd/mm/yyyy in the reader's digits, without a time-zone shift.
 */
export function formatDay(value: string | null | undefined, locale: Locale): string {
  const m = value ? /^(\d{4})-(\d{2})-(\d{2})/.exec(value) : null;
  return m ? formatNumber(`${m[3]}/${m[2]}/${m[1]}`, locale) : "";
}

/**
 * PATCH value for a text field that may be cleared: the new text, {@code ""} when the user emptied a field
 * that had a value (the server turns blank into "no value"), or undefined when nothing changed.
 */
export function textPatch(next: string | undefined, original: string | null | undefined): string | undefined {
  const value = clean(next);
  const before = original ?? undefined;
  if (value === before) return undefined;
  return value ?? (before !== undefined ? "" : undefined);
}

/** Labelled text input wired to react-hook-form ({@code ...form.register(name)} goes in the props). */
export function TextField({ id, label, error, optional, hint, ...input }: {
  id: string;
  label: string;
  error?: HookFieldError;
  optional?: boolean;
  hint?: ReactNode;
} & ComponentProps<typeof Input>) {
  const t = useTranslations("common");
  return (
    <Field data-invalid={!!error}>
      <FieldLabel htmlFor={id}>
        {label}
        {optional && <span className="text-muted-foreground font-normal">({t("optional")})</span>}
      </FieldLabel>
      <Input id={id} aria-invalid={!!error} {...input} />
      {hint && <FieldDescription>{hint}</FieldDescription>}
      <FieldError errors={[error]} />
    </Field>
  );
}

/** Generic labelled select over a fixed list of codes. */
export function CodeSelect({ id, label, value, onChange, options, optionLabel, error, disabled, optional }: {
  id: string;
  label: string;
  value: string;
  onChange: (value: string) => void;
  options: readonly string[];
  optionLabel: (code: string) => string;
  error?: HookFieldError;
  disabled?: boolean;
  /** Adds a "not set" choice that reports an empty string. */
  optional?: boolean;
}) {
  const t = useTranslations();
  return (
    <Field data-invalid={!!error}>
      <FieldLabel htmlFor={id}>
        {label}
        {optional && <span className="text-muted-foreground font-normal">({t("common.optional")})</span>}
      </FieldLabel>
      <Select value={value || (optional ? NONE : "")} onValueChange={(v) => onChange(v === NONE ? "" : v)}
        disabled={disabled}>
        <SelectTrigger id={id} className="w-full" aria-invalid={!!error}>
          <SelectValue placeholder={t("schools.choose")} />
        </SelectTrigger>
        <SelectContent>
          {optional && <SelectItem value={NONE}>{t("people.notSet")}</SelectItem>}
          {options.map((o) => <SelectItem key={o} value={o}>{optionLabel(o)}</SelectItem>)}
        </SelectContent>
      </Select>
      <FieldError errors={[error]} />
    </Field>
  );
}
