// req: FR-ADM-005, FR-ADM-006, FR-ADM-007, API-CAL-01..05, API-CUR-01..06 — shared parts of the academic setup tabs
"use client";

import type { UseQueryResult } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { callerSchool } from "@/components/app/role-fields";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { TableCell, TableRow } from "@/components/ui/table";
import { useMe } from "@/hooks/use-me";
import { errorText } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import { formatNumber, type Locale } from "@/lib/khmer";
import { can } from "@/lib/menu";
import type { AcademicYear } from "@/lib/types";

/** Query keys of the per-selection data (curriculum, mention bands). */
export const RULE_KEYS = {
  curriculum: ["curriculum"] as const,
  mentions: ["mention-rules"] as const,
};

/**
 * 쓰기 권한 판단 / Who may change national academic data.
 * School roles only read; others need SYSTEM_ADMIN (calendar, school week), CALENDAR_MANAGE (holidays) or
 * CURRICULUM_MANAGE (subjects, curriculum, mentions).
 * The backend still enforces this; the UI only hides the controls.
 */
export function useAcademicAccess() {
  const { data: me } = useMe();
  const schoolRole = !!callerSchool(me);
  return {
    ready: !!me,
    calendar: !schoolRole && can(me, "SYSTEM_ADMIN"),
    curriculum: !schoolRole && can(me, "CURRICULUM_MANAGE"),
    holidays: !schoolRole && can(me, "CALENDAR_MANAGE"),
  };
}

/** The chosen year, or the current year, or the newest one. */
export function pickYear(years: AcademicYear[] | undefined, chosen: string | undefined): string | undefined {
  if (chosen && years?.some((y) => y.id === chosen)) return chosen;
  return years?.find((y) => y.current)?.id ?? years?.[0]?.id;
}

export type Option = { value: string; label: string };

/** A simple select over a list of options (radix Select, full width on phones). */
export function OptionSelect({ id, value, onChange, options, placeholder, className, invalid, disabled, label }: {
  id: string;
  value: string | undefined;
  onChange: (value: string) => void;
  options: Option[];
  placeholder?: string;
  className?: string;
  invalid?: boolean;
  disabled?: boolean;
  /** Accessible name when there is no visible label. */
  label?: string;
}) {
  const t = useTranslations();
  return (
    <Select value={value ?? ""} onValueChange={onChange} disabled={disabled}>
      <SelectTrigger id={id} className={className ?? "w-full"} aria-invalid={invalid} aria-label={label}>
        <SelectValue placeholder={placeholder ?? t("schools.choose")} />
      </SelectTrigger>
      <SelectContent>
        {options.map((o) => (
          <SelectItem key={o.value} value={o.value}>{o.label}</SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
}

/** Loading, error and empty rows of a table (shown instead of data rows). */
export function StateRows({ query, colSpan, empty }: {
  query: Pick<UseQueryResult, "isPending" | "isError" | "error">;
  colSpan: number;
  empty: boolean;
}) {
  const t = useTranslations();
  if (query.isPending) {
    return Array.from({ length: 3 }, (_, i) => (
      <TableRow key={i}><TableCell colSpan={colSpan}><Skeleton className="h-5 w-full" /></TableCell></TableRow>
    ));
  }
  if (query.isError) {
    return (
      <TableRow><TableCell colSpan={colSpan} className="text-destructive py-8 text-center">
        {errorText(query.error, t)}
      </TableCell></TableRow>
    );
  }
  if (empty) {
    return (
      <TableRow><TableCell colSpan={colSpan} className="text-muted-foreground py-8 text-center">
        {t("common.nothingFound")}
      </TableCell></TableRow>
    );
  }
  return null;
}

/** Number typed by the user (Khmer or Western digits); undefined when empty, NaN when not a number. */
export function parseNumber(text: string): number | undefined {
  const v = clean(text);
  if (v === undefined) return undefined;
  return /^-?\d+(\.\d+)?$/.test(v) ? Number(v) : NaN;
}

/** A number as input text in the reader's digits ("" for null). */
export function numberText(value: number | null | undefined, locale: Locale): string {
  return value === null || value === undefined ? "" : formatNumber(value, locale);
}
