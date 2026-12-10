// req: FR-RPT-001..005 (dashboards, "data as of"), BR-060 (counts with female), NFR-USE-01 (Khmer digits)
"use client";

import { Clock } from "lucide-react";
import { useTranslations } from "next-intl";
import { Card, CardContent } from "@/components/ui/card";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale } from "@/hooks/use-me";
import { formatDate, formatNumber, type Locale } from "@/lib/khmer";
import type { GradeTotals, ReportTotals } from "@/lib/types";

/** A time as dd/mm/yyyy hh:mm in the reader's digits (browser time zone, Cambodia for the users). */
export function formatTime(value: string | null | undefined, locale: Locale): string {
  if (!value) return "";
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) return "";
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${formatDate(d, locale)} ${formatNumber(`${pad(d.getHours())}:${pad(d.getMinutes())}`, locale)}`;
}

/** "Data as of …" from the nightly count, or "not counted yet". */
export function DataAsOf({ value }: { value: string | null }) {
  const t = useTranslations("reports");
  const locale = useAppLocale();
  return (
    <p className="text-muted-foreground flex items-center gap-1.5 text-sm">
      <Clock className="size-4" aria-hidden />
      {value ? t("dataAsOf", { time: formatTime(value, locale) }) : t("notYet")}
    </p>
  );
}

/** The measures shown as tiles and table columns: [label key, total field, female field]. */
export const MEASURES = [
  ["students", "studentsTotal", "studentsFemale"],
  ["repeaters", "repeatersTotal", "repeatersFemale"],
  ["dropouts", "dropoutsTotal", "dropoutsFemale"],
  ["idPoor", "idPoorTotal", "idPoorFemale"],
  ["disability", "disabilityTotal", "disabilityFemale"],
] as const satisfies readonly (readonly [string, keyof ReportTotals, keyof ReportTotals])[];

/** One headline number with its label and the female count under it. */
function Tile({ label, value, female }: { label: string; value: number; female?: number }) {
  const t = useTranslations("reports");
  const locale = useAppLocale();
  return (
    <Card className="gap-1 py-3">
      <CardContent className="space-y-0.5">
        <p className="text-muted-foreground text-sm">{label}</p>
        <p className="text-2xl font-semibold tabular-nums">{formatNumber(value, locale)}</p>
        {female !== undefined && (
          <p className="text-muted-foreground text-xs">{t("female", { count: formatNumber(female, locale) })}</p>
        )}
      </CardContent>
    </Card>
  );
}

/** Headline tiles: the five measures with female, then transfers and classes. */
export function MeasureTiles({ totals }: { totals: ReportTotals }) {
  const t = useTranslations("reports.measures");
  return (
    <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4">
      {MEASURES.map(([key, total, female]) => (
        <Tile key={key} label={t(key)} value={totals[total]} female={totals[female]} />
      ))}
      <Tile label={t("transferredIn")} value={totals.transferredIn} />
      <Tile label={t("transferredOut")} value={totals.transferredOut} />
      <Tile label={t("classes")} value={totals.classes} />
    </div>
  );
}

/** A number and its female count in one cell ("120 / F 58"). */
export function CountCell({ total, female }: { total: number; female: number }) {
  const t = useTranslations("reports");
  const locale = useAppLocale();
  return (
    <TableCell className="text-right tabular-nums">
      {formatNumber(total, locale)}
      <span className="text-muted-foreground text-xs"> / {t("femaleShort")} {formatNumber(female, locale)}</span>
    </TableCell>
  );
}

/** Measures per grade, with a total row (the table view of the counts). */
export function GradeTable({ grades, totals }: { grades: GradeTotals[]; totals: ReportTotals }) {
  const t = useTranslations("reports");
  const locale = useAppLocale();
  const row = (label: string, v: ReportTotals, strong = false) => (
    <TableRow key={label} className={strong ? "font-semibold" : undefined}>
      <TableCell>{label}</TableCell>
      {MEASURES.map(([key, total, female]) => <CountCell key={key} total={v[total]} female={v[female]} />)}
    </TableRow>
  );
  return (
    <Table>
      <TableHeader>
        <TableRow>
          <TableHead>{t("grade")}</TableHead>
          {MEASURES.map(([key]) => <TableHead key={key} className="text-right">{t(`measures.${key}`)}</TableHead>)}
        </TableRow>
      </TableHeader>
      <TableBody>
        {grades.map((g) => row(formatNumber(g.gradeId, locale), g.totals))}
        {grades.length > 0 && row(t("total"), totals, true)}
      </TableBody>
    </Table>
  );
}
