// req: S5-T09, FR-CLS-005, BR-006/007, API-CLS-09 — year-end promotion: choose the next year and, per class, the
// next year's class for promoted students and for repeaters; the preview shows each student's suggested result
// (from the YEAR result) and staff may change it; confirming runs the job (progress, then what was done).
"use client";

import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, LoaderCircle, TrendingUp } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolId } from "@/components/app/school-choice";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useYears } from "@/hooks/use-academic";
import { useJob } from "@/hooks/use-jobs";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { ClassRow, PromotionPreview, PromotionStudent, YearResult } from "@/lib/types";
import { CLASS_KEYS, useAcademicNames, useClassList } from "./shared";

const NONE = "none";
/** Last grades of the school levels: leaving them is GRADUATED (PM 2026-12-09). */
const LAST_GRADES = new Set([6, 9, 12]);

type Plan = { include: boolean; promotedTo?: string; repeatTo?: string; changes: Record<string, YearResult> };

/** The part of a class name after its grade number ("7A" → "A"), to find "8A" for "7A". */
function suffix(name: string): string {
  return name.replace(/^\s*\d+\s*/, "");
}

/** Next year's class for a class: same suffix in the given grade, else the first class of that grade. */
export function guessTarget(name: string, grade: number, next: ClassRow[]): string | undefined {
  const inGrade = next.filter((c) => c.gradeId === grade);
  return (inGrade.find((c) => suffix(c.name) === suffix(name)) ?? inGrade[0])?.id;
}

export function PromotionView() {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const schoolId = useSchoolId();
  const names = useAcademicNames();
  const years = useYears();
  const current = years.data?.find((y) => y.current);
  // The year that ends: the current one, or — once next year has been made current — the one just before it
  // (BR-006: the server refuses any other; S5-T13 review M4)
  const previous = current && [...(years.data ?? [])].filter((y) => y.endDate < current.startDate)
    .sort((a, b) => b.startDate.localeCompare(a.startDate))[0];
  const endingChoices = [current, previous].filter((y): y is NonNullable<typeof y> => !!y);
  const [fromId, setFromId] = useState<string>();
  const ending = endingChoices.find((y) => y.id === fromId) ?? current;
  const later = (years.data ?? []).filter((y) => ending && y.startDate > ending.endDate)
    .sort((a, b) => a.startDate.localeCompare(b.startDate));
  const [nextId, setNextId] = useState<string>();
  const nextYear = later.find((y) => y.id === nextId) ?? later[0];
  const from = useClassList(schoolId, ending?.id);
  const next = useClassList(schoolId, nextYear?.id);
  // only what the user changed; each class's plan = the guessed targets + these changes
  const [edits, setEdits] = useState<Record<string, Partial<Plan>>>({});
  const [shown, setShown] = useState(false);
  const [jobId, setJobId] = useState<string>();
  const job = useJob(jobId);
  const n = (v: number) => formatNumber(v, locale);

  const fromItems = from.data?.items;
  const nextItems = next.data?.items;
  const plans: Record<string, Plan> = Object.fromEntries((nextItems ? fromItems ?? [] : []).map((c) => [c.id, {
    include: true,
    promotedTo: c.gradeId < 12 ? guessTarget(c.name, c.gradeId + 1, nextItems ?? []) : undefined,
    repeatTo: guessTarget(c.name, c.gradeId, nextItems ?? []),
    changes: {},
    ...edits[c.id],
  }]));

  const body = ending && nextYear && {
    academicYearId: ending.id,
    nextAcademicYearId: nextYear.id,
    classes: (fromItems ?? []).filter((c) => plans[c.id]?.include).map((c) => {
      const p = plans[c.id];
      return {
        classId: c.id,
        promotedToClassId: p.promotedTo,
        repeatToClassId: p.repeatTo,
        changes: Object.entries(p.changes).map(([enrollmentId, yearResult]) => ({ enrollmentId, yearResult })),
      };
    }),
  };
  const preview = useQuery({
    queryKey: ["promotion-preview", schoolId, body],
    queryFn: () => api<PromotionPreview>(`/api/v1/schools/${schoolId}/promotion`, {
      method: "POST", query: { dryRun: true }, body,
    }),
    enabled: shown && !!schoolId && !!body && body.classes.length > 0,
    placeholderData: keepPreviousData,
    retry: false,
  });
  const confirm = useMutation({
    mutationFn: () => api<{ jobId: string }>(`/api/v1/schools/${schoolId}/promotion`, { method: "POST", body }),
    onSuccess: (queued) => setJobId(queued.jobId),
    onError: (e) => toastError(e, t),
  });
  const status = job.data?.status;
  useEffect(() => {
    if (status === "SUCCEEDED") {
      client.invalidateQueries({ queryKey: CLASS_KEYS.all });
      client.invalidateQueries({ queryKey: ["promotion-preview"] });
    }
  }, [status, client]);
  const running = confirm.isPending || (!!jobId && status !== "SUCCEEDED" && status !== "FAILED");
  const done = status === "SUCCEEDED" ? job.data?.result as Record<string, number> | null : null;

  const update = (classId: string, change: Partial<Plan>) =>
    setEdits((old) => ({ ...old, [classId]: { ...old[classId], ...change } }));
  const setResult = (classId: string, s: PromotionStudent, value: YearResult) => {
    const changes = { ...plans[classId].changes };
    if (value === s.suggested) delete changes[s.enrollmentId];
    else changes[s.enrollmentId] = value;
    update(classId, { changes });
  };
  const p = preview.data;

  return (
    <>
      <PageHeader title={t("classes.promotion.title")} description={t("classes.promotion.body")} />
      <SchoolChoice />
      {years.isSuccess && !current && (
        <Card className="p-6 text-center"><p className="text-muted-foreground">{t("classes.noCurrentYear")}</p></Card>
      )}
      {ending && years.isSuccess && later.length === 0 && (
        <Alert><AlertDescription>{t("classes.promotion.noNextYear")}</AlertDescription></Alert>
      )}
      {schoolId && ending && nextYear && (
        <>
          <Card className="flex-row flex-wrap items-center gap-3 p-4">
            {endingChoices.length > 1
              ? (
                <Select value={ending.id} onValueChange={(v) => { setFromId(v); setNextId(undefined); setEdits({}); }}>
                  <SelectTrigger className="w-full sm:w-56" aria-label={t("classes.promotion.endingYear")}>
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    {endingChoices.map((y) => (
                      <SelectItem key={y.id} value={y.id}>{t("classes.promotion.from", { year: y.name })}</SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              )
              : <span className="text-sm">{t("classes.promotion.from", { year: ending.name })}</span>}
            <span aria-hidden>→</span>
            <Select value={nextYear.id} onValueChange={(v) => { setNextId(v); setEdits({}); }}>
              <SelectTrigger className="w-full sm:w-56" aria-label={t("classes.promotion.nextYear")}>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {later.map((y) => <SelectItem key={y.id} value={y.id}>{y.name}</SelectItem>)}
              </SelectContent>
            </Select>
          </Card>
          {(from.isPending || next.isPending) && <Skeleton className="h-40 w-full" />}
          {fromItems && fromItems.length === 0 && (
            <Card className="p-6 text-center"><p className="text-muted-foreground">{t("classes.noClasses")}</p></Card>
          )}
          {nextItems && nextItems.length === 0 && (
            <Alert><AlertDescription>{t("classes.promotion.noNextClasses")}</AlertDescription></Alert>
          )}
          {fromItems && nextItems && fromItems.length > 0 && (
            <Card className="gap-0 p-0">
              <Table aria-label={t("classes.promotion.classes")}>
                <TableHeader>
                  <TableRow>
                    <TableHead className="w-10"><span className="sr-only">{t("classes.promotion.include")}</span></TableHead>
                    <TableHead>{t("classes.name")}</TableHead>
                    <TableHead>{t("classes.promotion.promotedTo")}</TableHead>
                    <TableHead>{t("classes.promotion.repeatTo")}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {fromItems.map((c) => {
                    const plan = plans[c.id];
                    if (!plan) return null;
                    return (
                      <TableRow key={c.id}>
                        <TableCell>
                          <Checkbox checked={plan.include} aria-label={t("classes.promotion.includeClass", { name: c.name })}
                            onCheckedChange={(v) => update(c.id, { include: v === true })} />
                        </TableCell>
                        <TableCell>
                          <span className="font-medium">{c.name}</span>
                          <span className="text-muted-foreground block text-xs">{names.grade(c.gradeId)}</span>
                        </TableCell>
                        <TableCell>
                          {c.gradeId < 12 && (
                            <TargetSelect label={t("classes.promotion.promotedToFor", { name: c.name })}
                              classes={nextItems.filter((x) => x.gradeId === c.gradeId + 1)} value={plan.promotedTo}
                              onChange={(v) => update(c.id, { promotedTo: v })} />
                          )}
                        </TableCell>
                        <TableCell>
                          <TargetSelect label={t("classes.promotion.repeatToFor", { name: c.name })}
                            classes={nextItems.filter((x) => x.gradeId === c.gradeId)} value={plan.repeatTo}
                            onChange={(v) => update(c.id, { repeatTo: v })} />
                        </TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
            </Card>
          )}
          {fromItems && fromItems.length > 0 && (
            <div className="flex flex-wrap gap-2">
              <Button variant="outline" onClick={() => setShown(true)} disabled={!body || body.classes.length === 0}>
                {t("classes.promotion.preview")}
              </Button>
            </div>
          )}
        </>
      )}

      {shown && preview.isFetching && !p && <Skeleton className="h-64 w-full" />}
      {shown && preview.isError && (
        <Alert variant="destructive"><AlertDescription>{errorText(preview.error, t)}</AlertDescription></Alert>
      )}
      {shown && p && (
        <section className="space-y-3" aria-label={t("classes.promotion.previewTitle")}>
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="flex-1 font-medium">{t("classes.promotion.previewTitle")}</h2>
            <span className="text-muted-foreground text-sm">
              {t("classes.promotion.passRule", { percent: n(p.passPercent) })}
            </span>
          </div>
          {p.missing > 0 && (
            <Alert variant="destructive">
              <AlertDescription data-testid="promotion-missing">
                {t("classes.promotion.missing", { count: n(p.missing) })}
              </AlertDescription>
            </Alert>
          )}
          {p.classes.map((pc) => (
            <Card key={pc.classId} className="gap-2 p-0">
              <div className="flex flex-wrap items-center gap-2 px-4 pt-4">
                <h3 className="flex-1 font-semibold">{pc.className}</h3>
                <Badge variant="secondary">{t("classes.promotion.count.PROMOTED", { count: n(pc.promoted) })}</Badge>
                <Badge variant="secondary">{t("classes.promotion.count.REPEAT", { count: n(pc.repeat) })}</Badge>
                {pc.graduated > 0 && (
                  <Badge variant="secondary">{t("classes.promotion.count.GRADUATED", { count: n(pc.graduated) })}</Badge>
                )}
                {pc.missing > 0 && (
                  <Badge variant="destructive">{t("classes.promotion.count.missing", { count: n(pc.missing) })}</Badge>
                )}
              </div>
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t("classes.promotion.student")}</TableHead>
                    <TableHead className="text-right">{t("classes.promotion.percent")}</TableHead>
                    <TableHead>{t("classes.promotion.suggested")}</TableHead>
                    <TableHead>{t("classes.promotion.result")}</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {pc.students.map((s) => (
                    <TableRow key={s.enrollmentId}>
                      <TableCell>
                        <span className="font-medium">{s.nameKh}</span>
                        <span className="text-muted-foreground block font-mono text-xs">{s.studentCode}</span>
                      </TableCell>
                      <TableCell className="text-right tabular-nums">
                        {s.percent === null ? "—" : formatNumber(Number(s.percent).toFixed(2), locale)}
                      </TableCell>
                      <TableCell>{s.suggested ? t(`classes.promotion.results.${s.suggested}`) : "—"}</TableCell>
                      <TableCell>
                        {s.done
                          ? <Badge variant="outline"><CheckCircle2 aria-hidden />{t(`classes.promotion.results.${s.result}`)}</Badge>
                          : (
                            <Select value={s.result ?? ""} onValueChange={(v) => setResult(pc.classId, s, v as YearResult)}>
                              <SelectTrigger className="w-full sm:w-44" aria-invalid={!s.result}
                                aria-label={t("classes.promotion.resultFor", { name: s.nameKh })}>
                                <SelectValue placeholder={t("classes.choose")} />
                              </SelectTrigger>
                              <SelectContent>
                                {(["PROMOTED", "REPEAT", "GRADUATED"] as const)
                                  .filter((r) => (r !== "PROMOTED" || pc.gradeId < 12)
                                    && (r !== "GRADUATED" || LAST_GRADES.has(pc.gradeId)))
                                  .map((r) => <SelectItem key={r} value={r}>{t(`classes.promotion.results.${r}`)}</SelectItem>)}
                              </SelectContent>
                            </Select>
                          )}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </Card>
          ))}
          <div className="flex flex-wrap items-center gap-2">
            <AlertDialog>
              <AlertDialogTrigger asChild>
                <Button disabled={p.missing > 0 || running || preview.isFetching}>
                  {running ? <LoaderCircle className="animate-spin" /> : <TrendingUp />}
                  {running ? t("classes.promotion.running") : t("classes.promotion.confirm")}
                </Button>
              </AlertDialogTrigger>
              <AlertDialogContent>
                <AlertDialogHeader>
                  <AlertDialogTitle>{t("classes.promotion.confirmTitle")}</AlertDialogTitle>
                  <AlertDialogDescription>{t("classes.promotion.confirmBody")}</AlertDialogDescription>
                </AlertDialogHeader>
                <AlertDialogFooter>
                  <AlertDialogCancel>{t("common.cancel")}</AlertDialogCancel>
                  <AlertDialogAction onClick={() => confirm.mutate()}>{t("classes.promotion.confirm")}</AlertDialogAction>
                </AlertDialogFooter>
              </AlertDialogContent>
            </AlertDialog>
          </div>
          {running && jobId && (
            <div role="progressbar" aria-label={t("classes.promotion.running")} aria-valuemin={0} aria-valuemax={100}
              aria-valuenow={job.data?.progress ?? 0} className="bg-muted h-2 overflow-hidden rounded-full">
              <div className="bg-primary h-full transition-all" style={{ width: `${job.data?.progress ?? 0}%` }} />
            </div>
          )}
          {done && (
            <Alert>
              <AlertDescription data-testid="promotion-done">
                {t("classes.promotion.done", {
                  promoted: n(done.promoted ?? 0), repeat: n(done.repeat ?? 0), graduated: n(done.graduated ?? 0),
                  already: n(done.alreadyDone ?? 0),
                })}
              </AlertDescription>
            </Alert>
          )}
          {status === "FAILED" && (
            <Alert variant="destructive">
              <AlertDescription>{job.data?.error?.message ?? t("classes.promotion.failed")}</AlertDescription>
            </Alert>
          )}
        </section>
      )}
    </>
  );
}

function TargetSelect({ label, classes, value, onChange }: {
  label: string;
  classes: ClassRow[];
  value: string | undefined;
  onChange: (value: string | undefined) => void;
}) {
  const t = useTranslations();
  return (
    <Select value={value ?? NONE} onValueChange={(v) => onChange(v === NONE ? undefined : v)}>
      <SelectTrigger className="w-full sm:w-44" aria-label={label}>
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        <SelectItem value={NONE}>{t("classes.promotion.noTarget")}</SelectItem>
        {classes.map((c) => <SelectItem key={c.id} value={c.id}>{c.name}</SelectItem>)}
      </SelectContent>
    </Select>
  );
}
