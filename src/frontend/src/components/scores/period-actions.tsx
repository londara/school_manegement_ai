// req: S4-T07, BR-034 / AMB-002 (lock per school), API-CAL-06/07 (lock / unlock with a reason), API-RES-02 (school
// calculation as a job), FR-OPS-002 (job progress), FR-RES-001 — the director's actions on one test.
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Calculator, LoaderCircle, Lock, LockOpen } from "lucide-react";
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
import { toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { AssessmentPeriod, PeriodLock, ResultType } from "@/lib/types";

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

type Summary = { classes: number; calculated: number; students: number; incomplete: string[] };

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
  const job = useJob(jobId);
  const status = job.data?.status;
  const start = useMutation({
    mutationFn: () => api<{ jobId: string }>(`/api/v1/schools/${schoolId}/results/calculate`, {
      method: "POST",
      body: type === "PERIOD" ? { resultType: type, assessmentPeriodId: period.id }
        : type === "SEMESTER" ? { resultType: type, semesterId: period.semesterId }
          : { resultType: type, academicYearId: yearId },
    }),
    onSuccess: (queued) => setJobId(queued.jobId),
    onError: (e) => toastError(e, t),
  });
  useEffect(() => {
    if (status === "SUCCEEDED") client.invalidateQueries({ queryKey: ["ranking"] });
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
        <Button onClick={() => start.mutate()} disabled={busy || needsLock}>
          {busy ? <LoaderCircle className="animate-spin" /> : <Calculator />}
          {busy ? t("scores.calc.running") : t("scores.calc.start")}
        </Button>
      </div>
      {needsLock && <p className="text-muted-foreground text-sm">{t("scores.calc.needsLock")}</p>}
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
