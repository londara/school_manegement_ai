// req: S4-T06, FR-SCO-001/002, BR-031..034, NFR-USE-03 (phone-first: 360 px, large touch targets, weak internet),
// API-SCO-01/02 — the teacher's score sheet: one number per student, Absent toggle, row errors on their own rows,
// "complete x / y", sticky Save (retry with the same Idempotency-Key), read-only with a banner when locked; S4-T08 / API-SCO-05 Excel import of the same sheet.
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronLeft, FileSpreadsheet, Info, LoaderCircle, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useEffect, useMemo, useRef, useState } from "react";
import { toast } from "sonner";
import { ImportPanel } from "@/components/people/import-panel";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import { type ParsedScore, parseScore, rowOf, saveScores, type ScoreEntry, scoreText } from "@/lib/scores";
import type { ScoreRow, ScoreSheet as Sheet } from "@/lib/types";
import { cn } from "@/lib/utils";

/** Query key of one sheet. */
export const scoreSheetKey = (classId: string, periodId: string, subjectId: string) =>
  ["score-sheet", classId, periodId, subjectId] as const;

/** The sheet page of one class, test and subject. */
export function ScoreSheetView({ classId, periodId, subjectId }: { classId: string; periodId: string; subjectId: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const sheet = useQuery({
    queryKey: scoreSheetKey(classId, periodId, subjectId),
    queryFn: () => api<Sheet>(`/api/v1/classes/${classId}/scores`, { query: { assessmentPeriodId: periodId, subjectId } }),
    retry: false,
  });
  const data = sheet.data;
  const client = useQueryClient();
  const [importing, setImporting] = useState(false);
  const [dirty, setDirty] = useState(false);
  const canImport = !!data && data.editable && data.students.length > 0;

  return (
    <div className="mx-auto w-full max-w-2xl space-y-3">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight">
          {data ? nameOf({ nameKh: data.subjectNameKh, nameEn: data.subjectNameEn }, locale) : t("scores.sheet.title")}
        </h1>
        {data && (
          <p className="text-muted-foreground flex flex-wrap items-center gap-x-2 text-sm">
            <span>{data.className}</span>
            <span aria-hidden>·</span>
            <span>{nameOf({ nameKh: data.periodNameKh, nameEn: data.periodNameEn }, locale)}</span>
            <Badge variant="secondary" data-testid="max-score">
              {t("scores.sheet.max", { max: formatNumber(data.maxScore, locale) })}
            </Badge>
          </p>
        )}
      </div>
      <div className="flex flex-wrap gap-2">
        <Button asChild variant="outline" className="h-11">
          <Link href={`/scores/classes/${classId}?period=${periodId}`}><ChevronLeft />{t("scores.sheet.subjects")}</Link>
        </Button>
        {canImport && (
          <Button type="button" variant="outline" className="h-11" aria-expanded={importing}
            onClick={() => setImporting((v) => !v)}>
            <FileSpreadsheet />{importing ? t("scores.import.close") : t("scores.import.open")}
          </Button>
        )}
      </div>
      {canImport && importing && (dirty ? (
        <Alert data-testid="import-unsaved">
          <TriangleAlert />
          <AlertDescription>{t("scores.import.unsaved")}</AlertDescription>
        </Alert>
      ) : (
        <ImportPanel hint={t("scores.import.hint")}
          templatePath={`/api/v1/classes/${classId}/scores/import-template?assessmentPeriodId=${encodeURIComponent(periodId)}&subjectId=${encodeURIComponent(subjectId)}`}
          startPath={`/api/v1/classes/${classId}/scores/import`}
          extraBody={{ assessmentPeriodId: Number(periodId), subjectId: Number(subjectId) }}
          resultKeys={["scores", "absent"]} listKey={scoreSheetKey(classId, periodId, subjectId)}
          onSucceeded={() => client.invalidateQueries({ queryKey: ["score-overview", classId, periodId] })} />
      ))}

      {sheet.isPending && (
        <div className="space-y-2">
          {Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-16 w-full rounded-xl" />)}
        </div>
      )}
      {sheet.isError && (
        <Card className="items-center gap-3 p-6 text-center">
          <p className="text-destructive">{errorText(sheet.error, t)}</p>
          <Button variant="outline" onClick={() => sheet.refetch()}>{t("common.retry")}</Button>
        </Card>
      )}
      {data && <SheetForm key={`${data.version ?? 0}:${data.updatedAt ?? ""}`} sheet={data} onDirty={setDirty} />}
    </div>
  );
}

type Mark = { text: string; absent: boolean };
type Marks = Record<string, Mark>;

/** Rows the save sends: a score or absent; empty rows are left out (no score yet). Bad rows block the save. */
function entriesOf(rows: ScoreRow[], marks: Marks, parsed: Record<string, ParsedScore>): ScoreEntry[] {
  return rows.flatMap<ScoreEntry>((r) => {
    const mark = marks[r.enrollmentId];
    if (mark.absent) return [{ enrollmentId: r.enrollmentId, score: null, isAbsent: true }];
    const p = parsed[r.enrollmentId];
    return p.kind === "ok" ? [{ enrollmentId: r.enrollmentId, score: p.value, isAbsent: false }] : [];
  });
}

/** The students and the sticky Save bar. Remounted when the server's version changes. */
function SheetForm({ sheet, onDirty }: { sheet: Sheet; onDirty: (dirty: boolean) => void }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [marks, setMarks] = useState<Marks>(() => Object.fromEntries(sheet.students.map((r) =>
    [r.enrollmentId, { text: scoreText(r.score, locale), absent: r.isAbsent }])));
  // Problems are shown once a row was left (blur) or a save was tried; server problems until the row changes.
  const [shown, setShown] = useState<Set<string>>(() => new Set());
  const [serverErrors, setServerErrors] = useState<Record<string, string>>({});
  const inputs = useRef<(HTMLInputElement | null)[]>([]);
  // One key per request body: a retry of the same save reuses it, a changed sheet gets a new one.
  const keyRef = useRef<{ body: string; key: string } | null>(null);

  const max = sheet.maxScore;
  const parsed = useMemo(() => Object.fromEntries(Object.entries(marks).map(([id, m]) =>
    [id, m.absent ? ({ kind: "empty" } as ParsedScore) : parseScore(m.text, max, sheet.decimals)])), [marks, max, sheet.decimals]);
  const entries = useMemo(() => entriesOf(sheet.students, marks, parsed), [sheet.students, marks, parsed]);
  const original = useMemo(() => JSON.stringify(sheet.students.flatMap<ScoreEntry>((r) =>
    r.isAbsent ? [{ enrollmentId: r.enrollmentId, score: null, isAbsent: true }]
      : r.score !== null ? [{ enrollmentId: r.enrollmentId, score: r.score, isAbsent: false }] : [])), [sheet.students]);
  const bad = sheet.students.filter((r) => parsed[r.enrollmentId].kind === "bad");
  const dirty = JSON.stringify(entries) !== original || bad.length > 0;
  const editable = sheet.editable;

  useEffect(() => onDirty(dirty), [dirty, onDirty]);

  // Leaving the page with unsaved scores asks first (the browser's own dialog).
  useEffect(() => {
    if (!dirty || !editable) return;
    const warn = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [dirty, editable]);

  const save = useMutation({
    mutationFn: (scores: ScoreEntry[]) => {
      const body = { version: sheet.version, scores };
      const text = JSON.stringify(body);
      if (keyRef.current?.body !== text) keyRef.current = { body: text, key: newIdempotencyKey() };
      return saveScores(sheet.classId, sheet.periodId, sheet.subjectId, body, keyRef.current.key);
    },
    onSuccess: (saved) => {
      client.setQueryData(scoreSheetKey(sheet.classId, sheet.periodId, sheet.subjectId), saved);
      client.invalidateQueries({ queryKey: ["score-overview", sheet.classId, sheet.periodId] });
      toast.success(t("scores.sheet.saved"));
    },
    onError: (error, scores) => {
      if (error instanceof ApiError && error.code === "VERSION_CONFLICT") {
        toast.error(t("scores.sheet.conflict"));
        client.invalidateQueries({ queryKey: scoreSheetKey(sheet.classId, sheet.periodId, sheet.subjectId) });
        return;
      }
      if (error instanceof ApiError && error.errors.length > 0) {
        // errors[].field is scores[i].… of the rows sent: put each message on its student's row
        const byRow: Record<string, string> = {};
        for (const e of error.errors) {
          const sent = scores[rowOf(e.field)];
          if (sent) byRow[sent.enrollmentId] = e.message;
        }
        setServerErrors(byRow);
      }
      toastError(error, t);
    },
  });

  const change = (id: string, next: Partial<Mark>) => {
    setMarks((m) => ({ ...m, [id]: { ...m[id], ...next } }));
    setServerErrors((e) => {
      if (!(id in e)) return e;
      const rest = { ...e };
      delete rest[id];
      return rest;
    });
  };
  const show = (id: string) => setShown((s) => (s.has(id) ? s : new Set(s).add(id)));

  const submit = () => {
    if (bad.length > 0) {
      setShown(new Set(sheet.students.map((r) => r.enrollmentId)));
      toast.error(t("scores.sheet.fixErrors"));
      inputs.current[sheet.students.indexOf(bad[0])]?.focus();
      return;
    }
    save.mutate(entries);
  };

  const problemText = (id: string): string | undefined => {
    if (serverErrors[id]) return serverErrors[id];
    const p = parsed[id];
    if (p.kind !== "bad" || !shown.has(id)) return undefined;
    return t(`scores.problem.${p.problem}`, {
      max: formatNumber(max, locale),
      decimals: formatNumber(sheet.decimals, locale),
    });
  };

  return (
    <>
      {!editable && (
        <Alert>
          <TriangleAlert />
          <AlertDescription data-testid="not-editable">
            {sheet.notEditable && t.has(`scores.notEditable.${sheet.notEditable}`)
              ? t(`scores.notEditable.${sheet.notEditable}`)
              : t("scores.notEditable.FORBIDDEN")}
          </AlertDescription>
        </Alert>
      )}
      {editable && sheet.students.length > 0 && (
        <Alert>
          <Info />
          <AlertDescription>{t("scores.sheet.hint")}</AlertDescription>
        </Alert>
      )}
      {sheet.students.length === 0 && (
        <Card className="p-6 text-center"><p className="text-muted-foreground">{t("scores.sheet.noStudents")}</p></Card>
      )}

      <ol className="space-y-2" aria-label={sheet.className}>
        {sheet.students.map((row, i) => {
          const mark = marks[row.enrollmentId];
          const name = row.nameLatin && locale === "en" ? `${row.nameKh} (${row.nameLatin})` : row.nameKh;
          const problem = problemText(row.enrollmentId);
          const errorId = `score-error-${row.enrollmentId}`;
          return (
            <li key={row.enrollmentId}>
              <Card className={cn("gap-1 px-3 py-2", problem && "border-destructive")}>
                <div className="flex items-center gap-2">
                  <span className="text-muted-foreground w-6 shrink-0 text-right text-sm tabular-nums">
                    {formatNumber(i + 1, locale)}
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-base leading-tight font-medium">{row.nameKh}</span>
                    {row.nameLatin && <span className="text-muted-foreground block truncate text-xs">{row.nameLatin}</span>}
                  </span>
                  <Input
                    ref={(el) => { inputs.current[i] = el; }}
                    aria-label={t("scores.sheet.scoreFor", { name })}
                    aria-invalid={!!problem}
                    aria-describedby={problem ? errorId : undefined}
                    inputMode="decimal"
                    enterKeyHint={i < sheet.students.length - 1 ? "next" : "done"}
                    autoComplete="off"
                    className="h-11 w-20 shrink-0 text-right text-lg tabular-nums"
                    value={mark.absent ? "" : mark.text}
                    placeholder={mark.absent ? "—" : ""}
                    disabled={!editable || mark.absent || save.isPending}
                    onChange={(e) => change(row.enrollmentId, { text: e.target.value })}
                    onBlur={() => show(row.enrollmentId)}
                    onKeyDown={(e) => {
                      if (e.key !== "Enter") return;
                      e.preventDefault();
                      const next = inputs.current.slice(i + 1).find((el) => el && !el.disabled);
                      if (next) next.focus();
                      else e.currentTarget.blur();
                    }}
                  />
                  <Button type="button" variant={mark.absent ? "default" : "outline"} aria-pressed={mark.absent}
                    aria-label={t("scores.sheet.absentFor", { name })} disabled={!editable || save.isPending}
                    className={cn("h-11 shrink-0 px-2.5 text-sm",
                      mark.absent && "bg-red-600 text-white hover:bg-red-600/90 dark:bg-red-700")}
                    onClick={() => change(row.enrollmentId, { absent: !mark.absent, text: "" })}>
                    {t("scores.sheet.absent")}
                  </Button>
                </div>
                {problem && (
                  <p id={errorId} role="alert" className="text-destructive pl-8 text-sm">{problem}</p>
                )}
              </Card>
            </li>
          );
        })}
      </ol>

      {sheet.students.length > 0 && (
        <div className="bg-background/95 sticky bottom-0 z-20 -mx-4 border-t px-4 pt-3 pb-[max(0.75rem,env(safe-area-inset-bottom))] backdrop-blur md:-mx-6 md:px-6 print:hidden">
          <div className="mx-auto flex w-full max-w-2xl flex-col gap-2">
            <p className="text-muted-foreground text-center text-sm" data-testid="sheet-progress">
              {t("scores.sheet.progress", {
                done: formatNumber(entries.length, locale),
                students: formatNumber(sheet.students.length, locale),
              })}
            </p>
            {editable && (
              <Button size="lg" className="h-12 w-full text-base" disabled={!dirty || save.isPending} onClick={submit}>
                {save.isPending && <LoaderCircle className="animate-spin" />}
                {save.isPending ? t("scores.sheet.saving")
                  : !dirty ? t("scores.sheet.upToDate")
                    : sheet.version === null ? t("scores.sheet.save") : t("scores.sheet.saveAgain")}
              </Button>
            )}
          </div>
        </div>
      )}
    </>
  );
}
