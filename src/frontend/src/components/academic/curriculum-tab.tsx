// req: FR-ADM-007 (curriculum per year / grade / track), EXT-003 (grades 10–12 need a track), BR-064 (copy rules to a new year),
//      API-CUR-03 (GET), API-CUR-04 (PUT), API-CUR-06 (copy)
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Copy, LoaderCircle, Plus, Trash2 } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardFooter } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import {
  Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { hasTracks, useGrades, useSubjects, useTracks, useYears } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api, ApiError } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber, type Locale } from "@/lib/khmer";
import type { AcademicYear, Curriculum, Subject } from "@/lib/types";
import {
  numberText, OptionSelect, parseNumber, pickYear, RULE_KEYS, StateRows, useAcademicAccess,
} from "./shared";

type Row = {
  key: number;
  subjectId: string;
  maxScore: string;
  coefficient: string;
  hoursPerWeek: string;
  counted: boolean;
  sortOrder: string;
};
type Errors = Record<string, string>;

let lastKey = 0;
const newKey = () => ++lastKey;
const ROW_FIELD = /^items\[(\d+)\]\.(subjectId|maxScore|coefficient|hoursPerWeek|countedInAverage|sortOrder)$/;

function toRows(data: Curriculum, locale: Locale): Row[] {
  return data.items.map((i) => ({
    key: newKey(),
    subjectId: i.subjectId,
    maxScore: numberText(i.maxScore, locale),
    coefficient: numberText(i.coefficient, locale),
    hoursPerWeek: numberText(i.hoursPerWeek, locale),
    counted: i.countedInAverage,
    sortOrder: numberText(i.sortOrder, locale),
  }));
}

/** Client checks; keys match the server's field names ({@code items[0].maxScore}). */
function validate(rows: Row[], t: (key: string) => string): Errors {
  const errors: Errors = {};
  const seen = new Set<string>();
  rows.forEach((r, i) => {
    const at = (f: string) => `items[${i}].${f}`;
    if (!r.subjectId) errors[at("subjectId")] = t("common.required");
    else if (seen.has(r.subjectId)) errors[at("subjectId")] = t("academic.duplicateSubject");
    seen.add(r.subjectId);
    const max = parseNumber(r.maxScore);
    if (max === undefined) errors[at("maxScore")] = t("common.required");
    else if (!(max > 0)) errors[at("maxScore")] = t("academic.positive");
    const coef = parseNumber(r.coefficient);
    if (coef !== undefined && !(coef > 0)) errors[at("coefficient")] = t("academic.positive");
    const hours = parseNumber(r.hoursPerWeek);
    if (hours !== undefined && !(hours >= 0)) errors[at("hoursPerWeek")] = t("common.invalid");
    const order = parseNumber(r.sortOrder);
    if (order !== undefined && !Number.isInteger(order)) errors[at("sortOrder")] = t("common.invalid");
  });
  return errors;
}

/** 교육과정 편집기 / Editable subject rows of one curriculum; remounted when the loaded data changes. */
function CurriculumEditor({ data, query, subjects }: {
  data: Curriculum;
  query: Record<string, string>;
  subjects: Subject[];
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [rows, setRows] = useState(() => toRows(data, locale));
  const [errors, setErrors] = useState<Errors>({});
  const [dirty, setDirty] = useState(false);

  const update = (key: number, patch: Partial<Row>) => {
    setRows((old) => old.map((r) => (r.key === key ? { ...r, ...patch } : r)));
    setDirty(true);
  };
  const add = () => {
    setRows((old) => [...old, {
      key: newKey(), subjectId: "", maxScore: "", coefficient: numberText(1, locale), hoursPerWeek: "", counted: true,
      sortOrder: numberText(old.length + 1, locale),
    }]);
    setDirty(true);
  };
  const remove = (key: number) => {
    setRows((old) => old.filter((r) => r.key !== key));
    setErrors({});
    setDirty(true);
  };

  const save = useMutation({
    mutationFn: () => api<Curriculum>("/api/v1/curriculum-subjects", {
      method: "PUT",
      query,
      body: {
        items: rows.map((r, i) => ({
          subjectId: Number(r.subjectId),
          maxScore: parseNumber(r.maxScore),
          coefficient: parseNumber(r.coefficient),
          hoursPerWeek: parseNumber(r.hoursPerWeek),
          countedInAverage: r.counted,
          sortOrder: parseNumber(r.sortOrder) ?? i + 1,
        })),
      },
    }),
    onSuccess: (saved) => {
      client.setQueryData([...RULE_KEYS.curriculum, query], saved);
      toast.success(t("common.saved"));
    },
    onError: (e) => {
      if (e instanceof ApiError && e.errors.length > 0) {
        const known = e.errors.filter((p) => ROW_FIELD.test(p.field));
        setErrors(Object.fromEntries(known.map((p) => [p.field, p.message])));
        if (known.length === e.errors.length) return;
      }
      toastError(e, t);
    },
  });

  const submit = () => {
    const problems = validate(rows, t);
    setErrors(problems);
    if (Object.keys(problems).length === 0) save.mutate();
  };

  const subjectOptions = (current: string) => subjects
    .filter((s) => s.active || s.id === current)
    .map((s) => ({
      value: s.id,
      label: `${s.code} · ${nameOf(s, locale)}${s.active ? "" : ` (${t("common.inactive")})`}`,
    }));

  const numberField = (r: Row, i: number, name: "maxScore" | "coefficient" | "hoursPerWeek" | "sortOrder", label: string) => {
    const err = errors[`items[${i}].${name}`];
    const id = `cur-${name}-${i}`;
    return (
      <Field data-invalid={!!err}>
        <FieldLabel htmlFor={id} className="text-xs">{label}</FieldLabel>
        <Input id={id} inputMode="decimal" value={r[name]} aria-invalid={!!err}
          onChange={(e) => update(r.key, { [name]: e.target.value })} />
        {err && <FieldError>{err}</FieldError>}
      </Field>
    );
  };

  return (
    <Card>
      <CardContent className="grid gap-3">
        {rows.length === 0 && <p className="text-muted-foreground py-4 text-center">{t("academic.noSubjectsYet")}</p>}
        {rows.map((r, i) => {
          const subjectErr = errors[`items[${i}].subjectId`];
          return (
            <div key={r.key} data-testid="curriculum-row"
              className="grid grid-cols-2 items-start gap-3 rounded-lg border p-3 lg:grid-cols-[minmax(0,3fr)_repeat(4,minmax(0,1fr))_auto_auto]">
              <Field data-invalid={!!subjectErr} className="col-span-2 lg:col-span-1">
                <FieldLabel htmlFor={`cur-subject-${i}`} className="text-xs">{t("academic.subject")}</FieldLabel>
                <OptionSelect id={`cur-subject-${i}`} value={r.subjectId} invalid={!!subjectErr}
                  onChange={(v) => update(r.key, { subjectId: v })} options={subjectOptions(r.subjectId)} />
                {subjectErr && <FieldError>{subjectErr}</FieldError>}
              </Field>
              {numberField(r, i, "maxScore", t("academic.maxScore"))}
              {numberField(r, i, "coefficient", t("academic.coefficient"))}
              {numberField(r, i, "hoursPerWeek", t("academic.hoursPerWeek"))}
              {numberField(r, i, "sortOrder", t("academic.sortOrder"))}
              <Field orientation="horizontal" className="w-auto self-center lg:pt-5">
                <Checkbox id={`cur-counted-${i}`} checked={r.counted}
                  onCheckedChange={(on) => update(r.key, { counted: on === true })} />
                <FieldLabel htmlFor={`cur-counted-${i}`} className="text-xs font-normal">{t("academic.countedInAverage")}</FieldLabel>
              </Field>
              <Button type="button" variant="ghost" size="icon" className="justify-self-end lg:mt-5"
                aria-label={t("academic.removeRow", { number: formatNumber(i + 1, locale) })} onClick={() => remove(r.key)}>
                <Trash2 />
              </Button>
            </div>
          );
        })}
        <div>
          <Button type="button" variant="outline" size="sm" onClick={add}><Plus />{t("academic.addSubject")}</Button>
        </div>
      </CardContent>
      <CardFooter className="justify-end gap-2">
        <Button type="button" variant="outline" disabled={!dirty || save.isPending}
          onClick={() => { setRows(toRows(data, locale)); setErrors({}); setDirty(false); }}>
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

/** 읽기 전용 표 / Read-only view of a curriculum (school roles and users without CURRICULUM_MANAGE). */
function CurriculumTable({ data, state }: {
  data: Curriculum | undefined;
  state: Parameters<typeof StateRows>[0]["query"];
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const items = data?.items ?? [];
  return (
    <Card className="py-0">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>{t("academic.subject")}</TableHead>
            <TableHead className="text-right">{t("academic.maxScore")}</TableHead>
            <TableHead className="hidden text-right sm:table-cell">{t("academic.coefficient")}</TableHead>
            <TableHead className="hidden sm:table-cell">{t("academic.countedInAverage")}</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          <StateRows query={state} colSpan={4} empty={items.length === 0} />
          {items.map((i) => (
            <TableRow key={i.subjectId}>
              <TableCell>
                <div className="font-medium">{nameOf(i, locale)}</div>
                <div className="text-muted-foreground font-mono text-xs">{i.subjectCode}</div>
              </TableCell>
              <TableCell className="text-right">{formatNumber(i.maxScore, locale)}</TableCell>
              <TableCell className="hidden text-right sm:table-cell">{formatNumber(i.coefficient, locale)}</TableCell>
              <TableCell className="hidden sm:table-cell">{i.countedInAverage ? t("common.yes") : t("common.no")}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Card>
  );
}

/** 다른 학년도로 복사 / Copies all curriculum rules and mention bands of one year to another (BR-064). */
function CopyDialog({ years, fromYearId }: { years: AcademicYear[]; fromYearId: string | undefined }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [from, setFrom] = useState<string>();
  const [to, setTo] = useState<string>();
  const [tried, setTried] = useState(false);
  const yearOptions = years.map((y) => ({ value: y.id, label: formatNumber(y.name, locale) }));
  const fromId = from ?? fromYearId;
  const problem = !fromId || !to ? t("common.required") : fromId === to ? t("academic.sameYear") : null;

  const copy = useMutation({
    mutationFn: () => api<{ curriculumRows: number; mentionRows: number }>("/api/v1/curriculum-subjects/copy", {
      method: "POST",
      body: { fromYearId: Number(fromId), toYearId: Number(to) },
    }),
    onSuccess: (r) => {
      client.invalidateQueries({ queryKey: RULE_KEYS.curriculum });
      client.invalidateQueries({ queryKey: RULE_KEYS.mentions });
      toast.success(t("academic.copied", {
        curriculum: formatNumber(r.curriculumRows, locale), mentions: formatNumber(r.mentionRows, locale),
      }));
      setOpen(false);
    },
    onError: (e) => toastError(e, t),
  });

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); setFrom(undefined); setTo(undefined); setTried(false); }}>
      <DialogTrigger asChild>
        <Button variant="outline"><Copy />{t("academic.copyToYear")}</Button>
      </DialogTrigger>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("academic.copyToYear")}</DialogTitle>
          <DialogDescription>{t("academic.copyHelp")}</DialogDescription>
        </DialogHeader>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field>
            <FieldLabel htmlFor="copy-from">{t("academic.fromYear")}</FieldLabel>
            <OptionSelect id="copy-from" value={fromId} onChange={setFrom} options={yearOptions} />
          </Field>
          <Field data-invalid={tried && !!problem}>
            <FieldLabel htmlFor="copy-to">{t("academic.toYear")}</FieldLabel>
            <OptionSelect id="copy-to" value={to} onChange={setTo} options={yearOptions} invalid={tried && !!problem} />
            {tried && problem && <FieldError>{problem}</FieldError>}
          </Field>
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
          <Button type="button" disabled={copy.isPending}
            onClick={() => { setTried(true); if (!problem) copy.mutate(); }}>
            {copy.isPending && <LoaderCircle className="animate-spin" />}
            {t("academic.copy")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/** 교육과정 탭 / Curriculum tab: subjects, max scores and coefficients per year / grade / track. */
export function CurriculumTab() {
  const t = useTranslations();
  const locale = useAppLocale();
  const access = useAcademicAccess();
  const years = useYears();
  const grades = useGrades();
  const tracks = useTracks();
  const subjects = useSubjects();
  const [chosenYear, setChosenYear] = useState<string>();
  const [gradeId, setGradeId] = useState<string>();
  const [trackId, setTrackId] = useState<string>();
  const yearId = pickYear(years.data, chosenYear);
  const needsTrack = hasTracks(gradeId);
  const complete = !!yearId && !!gradeId && (!needsTrack || !!trackId);
  const query: Record<string, string> = complete
    ? { academicYearId: yearId!, gradeId: gradeId!, ...(needsTrack ? { trackId: trackId! } : {}) }
    : {};

  const curriculum = useQuery({
    queryKey: [...RULE_KEYS.curriculum, query],
    queryFn: () => api<Curriculum>("/api/v1/curriculum-subjects", { query }),
    enabled: complete,
  });

  return (
    <div className="grid gap-4">
      <div className="grid gap-3 sm:flex sm:flex-wrap sm:items-end">
        <Field className="sm:w-44">
          <FieldLabel htmlFor="cur-year">{t("academic.year")}</FieldLabel>
          <OptionSelect id="cur-year" value={yearId} onChange={setChosenYear}
            options={(years.data ?? []).map((y) => ({ value: y.id, label: formatNumber(y.name, locale) }))} />
        </Field>
        <Field className="sm:w-44">
          <FieldLabel htmlFor="cur-grade">{t("academic.grade")}</FieldLabel>
          <OptionSelect id="cur-grade" value={gradeId}
            onChange={(v) => { setGradeId(v); if (!hasTracks(v)) setTrackId(undefined); }}
            options={(grades.data ?? []).map((g) => ({ value: g.id, label: nameOf(g, locale) }))} />
        </Field>
        {needsTrack && (
          <Field className="sm:w-44">
            <FieldLabel htmlFor="cur-track">{t("academic.track")}</FieldLabel>
            <OptionSelect id="cur-track" value={trackId} onChange={setTrackId}
              options={(tracks.data ?? []).map((tr) => ({ value: tr.id, label: nameOf(tr, locale) }))} />
          </Field>
        )}
        {access.curriculum && (years.data?.length ?? 0) > 1 && (
          <div className="sm:ml-auto"><CopyDialog years={years.data ?? []} fromYearId={yearId} /></div>
        )}
      </div>

      {!complete && (
        <p className="text-muted-foreground rounded-lg border border-dashed p-6 text-center">
          {needsTrack ? t("academic.chooseTrack") : t("academic.chooseGrade")}
        </p>
      )}
      {complete && curriculum.data && (
        <div className="flex flex-wrap gap-2">
          <Badge variant="secondary">
            {t("academic.subjectCount", { count: formatNumber(curriculum.data.items.length, locale) })}
          </Badge>
        </div>
      )}
      {complete && access.curriculum && (
        curriculum.isPending || subjects.isPending ? (
          <Skeleton className="h-40 w-full" />
        ) : curriculum.isError ? (
          <p className="text-destructive py-8 text-center">{errorText(curriculum.error, t)}</p>
        ) : (
          <CurriculumEditor key={`${JSON.stringify(query)}-${curriculum.dataUpdatedAt}`}
            data={curriculum.data!} query={query} subjects={subjects.data ?? []} />
        )
      )}
      {complete && !access.curriculum && <CurriculumTable data={curriculum.data} state={curriculum} />}
    </div>
  );
}
