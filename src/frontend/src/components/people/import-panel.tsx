// req: FR-STU-003 (Excel import + error report), API-STU-12/13, API-STF-07, API-SCO-05, FR-OPS-002 (job progress)
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CircleCheck, Download, FileWarning, LoaderCircle, RotateCcw, Upload } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { useJob, downloadFile, downloadTemplate, uploadFile } from "@/hooks/use-jobs";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";

const MAX_BYTES = 10 * 1024 * 1024;

export type ResultKey = "students" | "guardians" | "enrollments" | "staff" | "scores" | "absent" | "added" | "replaced";

/**
 * 엑셀 가져오기 패널. One Excel import: download the template, upload the file, start the job, follow its
 * progress, then show the counts — or the failure with the error report when rows were rejected.
 */
export function ImportPanel({ templatePath, startPath, extraBody, resultKeys, listKey, hint, onSucceeded, children, inputId = "import-file" }: {
  /** API path of the template download (e.g. /api/v1/students/import-template). */
  templatePath: string;
  /** API path that starts the job with {@code {fileId}} (e.g. /api/v1/schools/1/students/import). */
  startPath: string;
  /** More request fields (e.g. {@code confirmDuplicates}). */
  extraBody?: Record<string, unknown>;
  /** Counts of the job result to show, in order. */
  resultKeys: ResultKey[];
  /** Query to refresh after a successful import (a list name, or a full query key). */
  listKey: string | readonly unknown[];
  /** Text under the title (default: the people template hint). */
  hint?: string;
  /** Called once when the job succeeded (e.g. to refresh more queries). */
  onSucceeded?: () => void;
  /** Extra options shown above the start button. */
  children?: ReactNode;
  /** ID of the file input (unique when a page has two panels). */
  inputId?: string;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File>();
  const [fileProblem, setFileProblem] = useState<string>();
  const [jobId, setJobId] = useState<string>();

  const start = useMutation({
    mutationFn: async (f: File) => {
      const stored = await uploadFile(f);
      return api<{ jobId: string }>(startPath, { method: "POST", body: { fileId: Number(stored.id), ...extraBody } });
    },
    onSuccess: (r) => setJobId(r.jobId),
    onError: (e) => toastError(e, t),
  });
  const job = useJob(jobId);
  const status = job.data?.status;

  useEffect(() => {
    if (status !== "SUCCEEDED") return;
    client.invalidateQueries({ queryKey: typeof listKey === "string" ? [listKey] : listKey });
    onSucceeded?.();
    // listKey and onSucceeded are read when the job ends, not watched
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [status, client]);

  const choose = (f: File | undefined) => {
    setFile(undefined);
    setFileProblem(undefined);
    if (!f) return;
    if (!f.name.toLowerCase().endsWith(".xlsx")) setFileProblem(t("people.import.wrongType"));
    else if (f.size > MAX_BYTES) setFileProblem(t("people.import.tooLarge"));
    else setFile(f);
  };
  const reset = () => {
    setJobId(undefined);
    setFile(undefined);
    start.reset();
    if (input.current) input.current.value = "";
  };

  const busy = start.isPending || (!!jobId && status !== "SUCCEEDED" && status !== "FAILED");
  const progress = Math.max(0, Math.min(100, job.data?.progress ?? 0));
  const stepText = start.isPending
    ? t("people.import.uploading")
    : status === "QUEUED" || !status ? t("people.import.queued") : t("people.import.running");

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("people.import.template")}</CardTitle>
        <CardDescription>{hint ?? t("people.import.templateHint")}</CardDescription>
      </CardHeader>
      <CardContent className="space-y-6">
        <Button type="button" variant="outline" onClick={() => downloadTemplate(templatePath)}>
          <Download />{t("people.import.template")}
        </Button>

        {!jobId && (
          <FieldGroup>
            <Field data-invalid={!!fileProblem}>
              <FieldLabel htmlFor={inputId}>{t("people.import.file")}</FieldLabel>
              <Input ref={input} id={inputId} type="file" disabled={start.isPending} aria-invalid={!!fileProblem}
                accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                onChange={(e) => choose(e.target.files?.[0])} />
              <FieldError>{fileProblem}</FieldError>
            </Field>
            {children}
          </FieldGroup>
        )}

        {busy && (
          <div className="space-y-2" aria-live="polite">
            <div className="flex items-center gap-2 text-sm">
              <LoaderCircle className="size-4 animate-spin" />
              <span>{job.data?.progressMessage ?? stepText}</span>
              <span className="text-muted-foreground ml-auto">{formatNumber(progress, locale)}%</span>
            </div>
            <div role="progressbar" aria-label={t("people.import.progress")} aria-valuemin={0} aria-valuemax={100}
              aria-valuenow={progress} className="bg-muted h-2 overflow-hidden rounded-full">
              <div className="bg-primary h-full transition-all" style={{ width: `${progress}%` }} />
            </div>
          </div>
        )}

        {job.isError && <p role="alert" className="text-destructive text-sm">{errorText(job.error, t)}</p>}

        {status === "SUCCEEDED" && (
          <Alert>
            <CircleCheck />
            <AlertTitle>{t("people.import.succeeded")}</AlertTitle>
            <AlertDescription>
              <dl className="grid grid-cols-[1fr_auto] gap-x-6 gap-y-1">
                {resultKeys.map((k) => (
                  <div key={k} className="contents">
                    <dt>{t(`people.import.results.${k}`)}</dt>
                    <dd className="text-foreground text-right font-semibold" data-testid={`result-${k}`}>
                      {formatNumber(Number(job.data?.result?.[k] ?? 0), locale)}
                    </dd>
                  </div>
                ))}
              </dl>
            </AlertDescription>
          </Alert>
        )}

        {status === "FAILED" && (
          <Alert variant="destructive">
            <FileWarning />
            <AlertTitle>{t("people.import.failed")}</AlertTitle>
            <AlertDescription className="space-y-3">
              <p>{job.data?.error?.message}</p>
              {job.data?.resultFileId && (
                <>
                  <p>{t("people.import.errorReportHint")}</p>
                  <Button type="button" variant="outline"
                    onClick={() => downloadFile(job.data!.resultFileId!).catch((e) => toastError(e, t))}>
                    <Download />{t("people.import.errorReport")}
                  </Button>
                </>
              )}
            </AlertDescription>
          </Alert>
        )}
      </CardContent>
      <CardFooter className="justify-end gap-2">
        {jobId && !busy ? (
          <Button type="button" variant="outline" onClick={reset}><RotateCcw />{t("people.import.again")}</Button>
        ) : (
          <Button type="button" disabled={!file || busy} onClick={() => file && start.mutate(file)}>
            {busy ? <LoaderCircle className="animate-spin" /> : <Upload />}
            {t("people.import.start")}
          </Button>
        )}
      </CardFooter>
    </Card>
  );
}
