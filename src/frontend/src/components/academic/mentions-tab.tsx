// req: FR-ADM-007 (mention bands per year / level), BR-037 (bands cover 0–100, no gap / overlap), API-CUR-05 (GET), API-CUR-06 (PUT)
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CircleAlert, LoaderCircle, Plus, Trash2 } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useYears } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf, useLevels } from "@/hooks/use-reference";
import { api, ApiError } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber, type Locale } from "@/lib/khmer";
import type { MentionBands } from "@/lib/types";
import { bandProblem, type BandProblem } from "./mention-bands";
import { numberText, OptionSelect, parseNumber, pickYear, RULE_KEYS, StateRows, useAcademicAccess } from "./shared";

type Row = {
  key: number;
  min: string;
  max: string;
  mentionKh: string;
  mentionEn: string;
  letterGrade: string;
  passing: boolean;
};
type Errors = Record<string, string>;
type TextField = "min" | "max" | "mentionKh" | "mentionEn" | "letterGrade";

let lastKey = 0;
const newKey = () => ++lastKey;
/** Server field name → row field. */
const SERVER_FIELD: Record<string, TextField> = {
  minPercent: "min", maxPercent: "max", mentionKh: "mentionKh", mentionEn: "mentionEn", letterGrade: "letterGrade",
};

function toRows(data: MentionBands, locale: Locale): Row[] {
  return data.items.map((b) => ({
    key: newKey(),
    min: numberText(b.minPercent, locale),
    max: numberText(b.maxPercent, locale),
    mentionKh: b.mentionKh,
    mentionEn: b.mentionEn,
    letterGrade: b.letterGrade,
    passing: b.passing,
  }));
}

/** Field problems of each row, keyed {@code i.field}. */
function fieldErrors(rows: Row[], t: (key: string) => string): Errors {
  const errors: Errors = {};
  rows.forEach((r, i) => {
    for (const f of ["min", "max"] as const) {
      const n = parseNumber(r[f]);
      if (n === undefined) errors[`${i}.${f}`] = t("common.required");
      else if (!(n >= 0 && n <= 100)) errors[`${i}.${f}`] = t("academic.percentRange");
    }
    if (!r.mentionKh.trim()) errors[`${i}.mentionKh`] = t("common.required");
    if (!r.mentionEn.trim()) errors[`${i}.mentionEn`] = t("common.required");
    if (!r.letterGrade.trim()) errors[`${i}.letterGrade`] = t("common.required");
    else if (r.letterGrade.trim().length > 2) errors[`${i}.letterGrade`] = t("academic.letterGradeHint");
  });
  return errors;
}

/** BR-037 problem of the rows, or null when they are fine (or not all numbers yet). */
function rowsProblem(rows: Row[]): BandProblem | null {
  const bands = rows.map((r) => ({ min: parseNumber(r.min), max: parseNumber(r.max) }));
  if (bands.some((b) => b.min === undefined || b.max === undefined || Number.isNaN(b.min) || Number.isNaN(b.max))) {
    return rows.length === 0 ? { key: "bandsEmpty" } : null;
  }
  return bandProblem(bands as { min: number; max: number }[]);
}

/** 등급 구간 편집기 / Editable mention bands; remounted when the loaded data changes. */
function MentionsEditor({ data, query }: { data: MentionBands; query: Record<string, string> }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [rows, setRows] = useState(() => toRows(data, locale));
  const [errors, setErrors] = useState<Errors>({});
  const [serverProblem, setServerProblem] = useState<string>();
  const [dirty, setDirty] = useState(false);
  const problem = rowsProblem(rows);

  const changed = (next: Row[]) => {
    setRows(next);
    setServerProblem(undefined);
    setDirty(true);
  };
  const update = (key: number, patch: Partial<Row>) => changed(rows.map((r) => (r.key === key ? { ...r, ...patch } : r)));
  const add = () => changed([...rows, {
    key: newKey(), min: rows.length ? rows[rows.length - 1].max : numberText(0, locale), max: "",
    mentionKh: "", mentionEn: "", letterGrade: "", passing: true,
  }]);
  const remove = (key: number) => {
    changed(rows.filter((r) => r.key !== key));
    setErrors({});
  };

  const save = useMutation({
    mutationFn: () => api<MentionBands>("/api/v1/mention-rules", {
      method: "PUT",
      query,
      body: {
        items: rows.map((r) => ({
          minPercent: parseNumber(r.min),
          maxPercent: parseNumber(r.max),
          mentionKh: r.mentionKh.trim(),
          mentionEn: r.mentionEn.trim(),
          letterGrade: r.letterGrade.trim(),
          isPassing: r.passing,
        })),
      },
    }),
    onSuccess: (saved) => {
      client.setQueryData([...RULE_KEYS.mentions, query], saved);
      toast.success(t("common.saved"));
    },
    onError: (e) => {
      if (!(e instanceof ApiError)) return toastError(e, t);
      const mapped: Errors = {};
      for (const p of e.errors) {
        const m = /^items\[(\d+)\]\.(\w+)$/.exec(p.field);
        if (m && SERVER_FIELD[m[2]]) mapped[`${m[1]}.${SERVER_FIELD[m[2]]}`] = p.message;
      }
      setErrors(mapped);
      if (e.code === "MENTION_BANDS_INVALID") setServerProblem(e.message);
      else if (Object.keys(mapped).length < e.errors.length || e.errors.length === 0) toastError(e, t);
    },
  });

  const submit = () => {
    const problems = fieldErrors(rows, t);
    setErrors(problems);
    if (Object.keys(problems).length > 0 || problem) return;
    save.mutate();
  };

  const problemText = problem
    ? t(`academic.${problem.key}`, "band" in problem ? { band: formatNumber(problem.band, locale) } : {})
    : serverProblem;

  const input = (r: Row, i: number, name: TextField, label: string, extra = {}) => {
    const err = errors[`${i}.${name}`];
    const id = `band-${name}-${i}`;
    return (
      <Field data-invalid={!!err}>
        <FieldLabel htmlFor={id} className="text-xs">{label}</FieldLabel>
        <Input id={id} value={r[name]} aria-invalid={!!err} {...extra}
          onChange={(e) => update(r.key, { [name]: e.target.value })} />
        {err && <FieldError>{err}</FieldError>}
      </Field>
    );
  };

  return (
    <Card>
      <CardContent className="grid gap-3">
        <p className="text-muted-foreground text-sm">{t("academic.bandsRule")}</p>
        {rows.map((r, i) => (
          <div key={r.key} data-testid="band-row"
            className="grid grid-cols-2 items-start gap-3 rounded-lg border p-3 lg:grid-cols-[repeat(2,minmax(0,1fr))_repeat(2,minmax(0,2fr))_minmax(0,1fr)_auto_auto]">
            {input(r, i, "min", t("academic.minPercent"), { inputMode: "decimal" })}
            {input(r, i, "max", t("academic.maxPercent"), { inputMode: "decimal" })}
            {input(r, i, "mentionKh", t("academic.mentionKh"), { lang: "km" })}
            {input(r, i, "mentionEn", t("academic.mentionEn"), { lang: "en" })}
            {input(r, i, "letterGrade", t("academic.letterGrade"), { maxLength: 2, className: "uppercase" })}
            <Field orientation="horizontal" className="w-auto self-center lg:pt-5">
              <Checkbox id={`band-passing-${i}`} checked={r.passing}
                onCheckedChange={(on) => update(r.key, { passing: on === true })} />
              <FieldLabel htmlFor={`band-passing-${i}`} className="text-xs font-normal">{t("academic.passing")}</FieldLabel>
            </Field>
            <Button type="button" variant="ghost" size="icon" className="justify-self-end lg:mt-5"
              aria-label={t("academic.removeRow", { number: formatNumber(i + 1, locale) })} onClick={() => remove(r.key)}>
              <Trash2 />
            </Button>
          </div>
        ))}
        <div>
          <Button type="button" variant="outline" size="sm" onClick={add}><Plus />{t("academic.addBand")}</Button>
        </div>
        {problemText && (dirty || serverProblem) && (
          <Alert variant="destructive" data-testid="bands-problem">
            <CircleAlert />
            <AlertDescription>{problemText}</AlertDescription>
          </Alert>
        )}
      </CardContent>
      <CardFooter className="justify-end gap-2">
        <Button type="button" variant="outline" disabled={!dirty || save.isPending}
          onClick={() => { setRows(toRows(data, locale)); setErrors({}); setServerProblem(undefined); setDirty(false); }}>
          {t("common.cancel")}
        </Button>
        <Button type="button" onClick={submit} disabled={!dirty || save.isPending}>
          {save.isPending && <LoaderCircle className="animate-spin" />}
          {t("common.save")}
        </Button>
      </CardFooter>
    </Card>
  );
}

/** 읽기 전용 표 / Read-only view of the mention bands. */
function MentionsTable({ data, state }: { data: MentionBands | undefined; state: Parameters<typeof StateRows>[0]["query"] }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const items = data?.items ?? [];
  return (
    <Card className="py-0">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>{t("academic.range")}</TableHead>
            <TableHead>{t("academic.mention")}</TableHead>
            <TableHead className="hidden sm:table-cell">{t("academic.letterGrade")}</TableHead>
            <TableHead className="text-right">{t("academic.passing")}</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          <StateRows query={state} colSpan={4} empty={items.length === 0} />
          {items.map((b) => (
            <TableRow key={b.minPercent}>
              <TableCell>{formatNumber(b.minPercent, locale)}–{formatNumber(b.maxPercent, locale)}%</TableCell>
              <TableCell className="font-medium">{locale === "en" ? b.mentionEn || b.mentionKh : b.mentionKh}</TableCell>
              <TableCell className="hidden font-mono sm:table-cell">{b.letterGrade}</TableCell>
              <TableCell className="text-right">
                <Badge variant={b.passing ? "secondary" : "outline"}>{b.passing ? t("common.yes") : t("common.no")}</Badge>
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Card>
  );
}

/** 등급(Mention) 탭 / Mention bands tab: bands per year and education level. */
export function MentionsTab() {
  const t = useTranslations();
  const locale = useAppLocale();
  const access = useAcademicAccess();
  const years = useYears();
  const levels = useLevels();
  const [chosenYear, setChosenYear] = useState<string>();
  const [chosenLevel, setChosenLevel] = useState<string>();
  const yearId = pickYear(years.data, chosenYear);
  const levelId = chosenLevel ?? levels.data?.[0]?.id;
  const complete = !!yearId && !!levelId;
  const query: Record<string, string> = complete ? { academicYearId: yearId!, levelId: levelId! } : {};

  const bands = useQuery({
    queryKey: [...RULE_KEYS.mentions, query],
    queryFn: () => api<MentionBands>("/api/v1/mention-rules", { query }),
    enabled: complete,
  });

  return (
    <div className="grid gap-4">
      <div className="grid gap-3 sm:flex sm:flex-wrap sm:items-end">
        <Field className="sm:w-44">
          <FieldLabel htmlFor="band-year">{t("academic.year")}</FieldLabel>
          <OptionSelect id="band-year" value={yearId} onChange={setChosenYear}
            options={(years.data ?? []).map((y) => ({ value: y.id, label: formatNumber(y.name, locale) }))} />
        </Field>
        <Field className="sm:w-56">
          <FieldLabel htmlFor="band-level">{t("academic.level")}</FieldLabel>
          <OptionSelect id="band-level" value={levelId} onChange={setChosenLevel}
            options={(levels.data ?? []).map((l) => ({ value: l.id, label: nameOf(l, locale) }))} />
        </Field>
      </div>

      {!complete && (years.isPending || levels.isPending) && <Skeleton className="h-40 w-full" />}
      {!complete && !years.isPending && !levels.isPending && (
        <p className="text-muted-foreground py-8 text-center">{t("common.nothingFound")}</p>
      )}
      {complete && access.curriculum && (
        bands.isPending ? (
          <Skeleton className="h-40 w-full" />
        ) : bands.isError ? (
          <p className="text-destructive py-8 text-center">{errorText(bands.error, t)}</p>
        ) : (
          <MentionsEditor key={`${JSON.stringify(query)}-${bands.dataUpdatedAt}`} data={bands.data!} query={query} />
        )
      )}
      {complete && !access.curriculum && <MentionsTable data={bands.data} state={bands} />}
    </div>
  );
}
