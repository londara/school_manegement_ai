// req: FR-ORG-001 (school location), API-LOC-01..03
"use client";

import { useTranslations } from "next-intl";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import type { Place } from "@/lib/types";

export const ALL = "all";

/**
 * Select for provinces, districts or communes. With {@code allowAll} the first item means "no filter"
 * and is reported as {@code undefined}.
 */
export function PlaceSelect({ id, places, value, onChange, disabled, allowAll, invalid, className, label }: {
  id?: string;
  /** Accessible name when there is no visible <label htmlFor> (e.g. filter bars; WCAG 4.1.2). */
  label?: string;
  places: Place[] | undefined;
  value: string | undefined;
  onChange: (value: string | undefined) => void;
  disabled?: boolean;
  allowAll?: boolean;
  invalid?: boolean;
  className?: string;
}) {
  const t = useTranslations("common");
  const ts = useTranslations("schools");
  const locale = useAppLocale();
  return (
    <Select
      value={value ?? (allowAll ? ALL : "")}
      onValueChange={(v) => onChange(v === ALL ? undefined : v)}
      disabled={disabled || !places}
    >
      <SelectTrigger id={id} className={className ?? "w-full"} aria-invalid={invalid} aria-label={label}>
        <SelectValue placeholder={ts("choose")} />
      </SelectTrigger>
      <SelectContent>
        {allowAll && <SelectItem value={ALL}>{t("all")}</SelectItem>}
        {places?.map((p) => (
          <SelectItem key={p.id} value={p.id}>{nameOf(p, locale)}</SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
}
