// req: S4-T07, BR-034 / AMB-002 (lock per school), API-CAL-06/07 (lock / unlock with a reason), API-RES-02 (school
// calculation as a job), FR-OPS-002 (job progress), FR-RES-001 — the director's actions on one test.
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Calculator, LoaderCircle, Lock, LockOpen, Send } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { toast } from "sonner";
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
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { useJob } from "@/hooks/use-jobs";
import { useAppLocale } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { AssessmentPeriod, PeriodLock, Publication, ResultType } from "@/lib/types";

const REASON_MAX = 500;

/** After a lock change every screen showing the lock or the sheets reads again. */
function useLockChanged() {
  const client = useQueryClient();
  return () => {
    for (const key of ["score-periods", "school-score-overview", "score-overview", "score-sheet"]) {
      client.invalidateQueries({ queryKey: [key] });
    }
  };
}

/** Lock (with a confirmation) or unlock (with a reason) one test for one school. */
export function LockControl({ schoolId, period }: { schoolId: string; period: AssessmentPeriod }) {
  const t = useTranslations();
  const changed = useLockChanged();
  const [unlockOpen, setUnlockOpen] = useState(false);
  const [reason, setReason] = useState("");
  const [reasonError, setReasonError] = useState<string | null>(null);
  const path = `/api/v1/schools/${schoolId}/assessment-periods/${period.id}`;

  const lock = useMutation({
    mutationFn: () => api<PeriodLock>(`${path}/lock`, { method: "POST", body: {} }),
    onSuccess: () => { changed(); toast.success(t("scores.lock.lockedDone")); },
    onError: (e) => toastError(e, t),
  });
  const unlock = useMutation({
    mutationFn: (why: string) => api<PeriodLock>(`${path}/unlock`, { method: "POST", body: { reason: why } }),
    onSuccess: () => {
      changed();
      setUnlockOpen(false);
      setReason("");
      toast.success(t("scores.lock.unlocked"));
    },
    onError: (e) => {
      const field = e instanceof ApiError ? e.errors.find((x) => x.field === "reason") : undefined;
      if (field) setReasonError(field.message);
      else toastError(e, t);
    },
  });
  const submitUnlock = () => {
    const why = reason.trim();
    if (!why) {
      setReasonError(t("common.required"));
      return;
    }
    unlock.mutate(why);
  };

  return (
    <div className="flex flex-wrap items-center gap-2">
      {period.locked
        ? <Badge variant="secondary" data-testid="lock-state"><Lock aria-hidden />{t("scores.lock.locked")}</Badge>
        : <Badge variant="outline" data-testid="lock-state"><LockOpen aria-hidden />{t("scores.lock.open")}</Badge>}
      {!period.locked && (
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button disabled={lock.isPending}>
              {lock.isPending ? <LoaderCircle className="animate-spin" /> : <Lock />}{t("scores.lock.lock")}
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>{t("scores.lock.lockTitle")}</AlertDialogTitle>
              <AlertDialogDescription>{t("scores.lock.lockBody")}</AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>{t("common.cancel")}</AlertDialogCancel>
              <AlertDialogAction onClick={() => lock.mutate()}>{t("scores.lock.lock")}</AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      )}
      {period.locked && (
        <Button variant="outline" onClick={() => { setReasonError(null); setUnlockOpen(true); }}>
          <LockOpen />{t("scores.lock.unlock")}
        </Button>
      )}
      <Dialog open={unlockOpen} onOpenChange={setUnlockOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>{t("scores.lock.unlockTitle")}</DialogTitle>
            <DialogDescription>{t("scores.lock.unlockBody")}</DialogDescription>
          </DialogHeader>
          <Field data-invalid={!!reasonError}>
            <FieldLabel htmlFor="unlock-reason">{t("scores.lock.reason")}</FieldLabel>
            <Textarea id="unlock-reason" value={reason} maxLength={REASON_MAX} aria-invalid={!!reasonError}
              placeholder={t("scores.lock.reasonPlaceholder")}
              onChange={(e) => { setReason(e.target.value); setReasonError(null); }} />
            {reasonError && <FieldError>{reasonError}</FieldError>}
          </Field>
          <DialogFooter>
            <Button variant="outline" onClick={() => setUnlockOpen(false)}>{t("common.cancel")}</Button>
            <Button onClick={submitUnlock} disabled={unlock.isPending}>
              {unlock.isPending && <LoaderCircle className="animate-spin" />}{t("scores.lock.unlock")}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  );
}

type Summary = { classes: number; calculated: number; students: number; incomplete: string[]; unlocked?: string[] };

/** "Calculate results" for the whole school as a background job, with its progress and summary. */
export function CalculateControl({ schoolId, yearId, period, semesterNumber, type, onType }: {
  schoolId: string;
  yearId: string;
  period: AssessmentPeriod;
  semesterNumber: number | undefined;
  type: ResultType;
  onType: (type: ResultType) => void;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [jobId, setJobId] = useState<string>();
  const [republish, setRepublish] = useState(false);
  const job = useJob(jobId);
  const status = job.data?.status;
  // S5-T09: published results are calculated again only after the director confirms (they are withdrawn)
  const start = useMutation({
    mutationFn: (confirmRepublish: boolean) => api<{ jobId: string }>(`/api/v1/schools/${schoolId}/results/calculate`, {
      method: "POST",
      body: {
        ...resultTarget(type, period, yearId),
        ...(confirmRepublish ? { confirmRepublish: true } : {}),
      },
    }),
    onSuccess: (queued) => { setRepublish(false); setJobId(queued.jobId); },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "RESULTS_ALREADY_PUBLISHED") setRepublish(true);
      else toastError(e, t);
    },
  });
  useEffect(() => {
    if (status === "SUCCEEDED") {
      client.invalidateQueries({ queryKey: ["ranking"] });
      client.invalidateQueries({ queryKey: ["publications"] });
    }
  }, [status, client]);

  const busy = start.isPending || (!!jobId && status !== "SUCCEEDED" && status !== "FAILED");
  const progress = Math.max(0, Math.min(100, job.data?.progress ?? 0));
  const summary = status === "SUCCEEDED" ? (job.data?.result as Summary | null) : null;
  const n = (v: number) => formatNumber(v, locale);
  const needsLock = type === "PERIOD" && !period.locked;
  const label = (r: ResultType) => r === "SEMESTER"
    ? t("scores.calc.SEMESTER", { n: semesterNumber === undefined ? "" : n(semesterNumber) })
    : t(`scores.calc.${r}`);

  return (
    <Card className="gap-3 p-4">
      <h2 className="font-medium">{t("scores.calc.title")}</h2>
      <div className="flex flex-wrap items-center gap-2">
        <Select value={type} onValueChange={(v) => { onType(v as ResultType); setJobId(undefined); }} disabled={busy}>
          <SelectTrigger className="w-full sm:w-56" aria-label={t("scores.calc.type")}>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {(["PERIOD", "SEMESTER", "YEAR"] as const).map((r) => <SelectItem key={r} value={r}>{label(r)}</SelectItem>)}
          </SelectContent>
        </Select>
        <Button onClick={() => start.mutate(false)} disabled={busy || needsLock}>
          {busy ? <LoaderCircle className="animate-spin" /> : <Calculator />}
          {busy ? t("scores.calc.running") : t("scores.calc.start")}
        </Button>
      </div>
      {needsLock && <p className="text-muted-foreground text-sm">{t("scores.calc.needsLock")}</p>}
      <AlertDialog open={republish} onOpenChange={setRepublish}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{t("scores.calc.republishTitle")}</AlertDialogTitle>
            <AlertDialogDescription>{t("scores.calc.republishBody")}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>{t("common.cancel")}</AlertDialogCancel>
            <AlertDialogAction onClick={() => start.mutate(true)}>{t("scores.calc.republishConfirm")}</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
      {busy && jobId && (
        <div role="progressbar" aria-label={t("scores.calc.running")} aria-valuemin={0} aria-valuemax={100}
          aria-valuenow={progress} className="bg-muted h-2 overflow-hidden rounded-full">
          <div className="bg-primary h-full transition-all" style={{ width: `${progress}%` }} />
        </div>
      )}
      {summary && (
        <Alert>
          <AlertDescription data-testid="calc-summary">
            <p>{t("scores.calc.done", {
              calculated: n(summary.calculated), classes: n(summary.classes), students: n(summary.students),
            })}</p>
            {summary.incomplete.length > 0 && (
              <>
                <p className="mt-1 font-medium">{t("scores.calc.incomplete")}</p>
                <ul className="list-disc pl-5">{summary.incomplete.map((x) => <li key={x}>{x}</li>)}</ul>
              </>
            )}
            {(summary.unlocked?.length ?? 0) > 0 && (
              <>
                <p className="mt-1 font-medium">{t("scores.calc.unlocked")}</p>
                <ul className="list-disc pl-5">{summary.unlocked?.map((x) => <li key={x}>{x}</li>)}</ul>
              </>
            )}
          </AlertDescription>
        </Alert>
      )}
      {status === "FAILED" && (
        <Alert variant="destructive">
          <AlertDescription>{job.data?.error?.message ?? t("scores.calc.failed")}</AlertDescription>
        </Alert>
      )}
    </Card>
  );
}

/** The result a calculation or publication is about: the test, its semester, or the year. */
export function resultTarget(type: ResultType, period: AssessmentPeriod, yearId: string) {
  return type === "PERIOD" ? { resultType: type, assessmentPeriodId: period.id }
    : type === "SEMESTER" ? { resultType: type, semesterId: period.semesterId }
      : { resultType: type, academicYearId: yearId };
}

type PublishOutcome = { published: number; notPublished: { className: string; reason: string }[] };

/**
 * "Publish results" for every class of the school (one request per class, one after the other), then the list of
 * classes not published with the reason (not calculated, scores changed since, test unlocked …).
 */
// req: S5-T09, FR-RES-004, API-RES-04, BR-039 (families see only published results)
export function PublishControl({ classes, type, period, yearId }: {
  classes: { classId: string; className: string }[];
  type: ResultType;
  period: AssessmentPeriod;
  yearId: string;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [outcome, setOutcome] = useState<PublishOutcome>();
  const publish = useMutation({
    mutationFn: async () => {
      const result: PublishOutcome = { published: 0, notPublished: [] };
      const { resultType, assessmentPeriodId, semesterId } = resultTarget(type, period, yearId) as {
        resultType: ResultType; assessmentPeriodId?: string; semesterId?: string;
      };
      for (const c of classes) {
        try {
          await api<Publication>(`/api/v1/classes/${c.classId}/results/publish`, {
            method: "POST", body: { resultType, assessmentPeriodId, semesterId },
          });
          result.published++;
        } catch (e) {
          result.notPublished.push({ className: c.className, reason: errorText(e, t) });
        }
      }
      return result;
    },
    onSuccess: (r) => {
      setOutcome(r);
      client.invalidateQueries({ queryKey: ["ranking"] });
      if (r.published > 0) toast.success(t("scores.publish.done", { count: formatNumber(r.published, locale) }));
    },
  });
  const n = (v: number) => formatNumber(v, locale);

  return (
    <Card className="gap-3 p-4">
      <div className="flex flex-wrap items-center gap-2">
        <div className="min-w-0 flex-1">
          <h2 className="font-medium">{t("scores.publish.title")}</h2>
          <p className="text-muted-foreground text-sm">{t("scores.publish.body")}</p>
        </div>
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button disabled={publish.isPending || classes.length === 0}>
              {publish.isPending ? <LoaderCircle className="animate-spin" /> : <Send />}
              {publish.isPending ? t("scores.publish.running") : t("scores.publish.start")}
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>{t("scores.publish.confirmTitle")}</AlertDialogTitle>
              <AlertDialogDescription>{t("scores.publish.confirmBody")}</AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>{t("common.cancel")}</AlertDialogCancel>
              <AlertDialogAction onClick={() => { setOutcome(undefined); publish.mutate(); }}>
                {t("scores.publish.start")}
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      </div>
      {outcome && (
        <Alert variant={outcome.notPublished.length > 0 ? "destructive" : "default"}>
          <AlertDescription data-testid="publish-summary">
            <p>{t("scores.publish.summary", { published: n(outcome.published), classes: n(classes.length) })}</p>
            {outcome.notPublished.length > 0 && (
              <>
                <p className="mt-1 font-medium">{t("scores.publish.notPublished")}</p>
                <ul className="list-disc pl-5">
                  {outcome.notPublished.map((x) => <li key={x.className}>{x.className}: {x.reason}</li>)}
                </ul>
              </>
            )}
          </AlertDescription>
        </Alert>
      )}
    </Card>
  );
}
