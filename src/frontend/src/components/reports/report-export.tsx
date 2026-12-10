// req: API-RPT-06, FR-RPT-002, S7-T08 — export the enrollment or dropout report of the open area to Excel or PDF
//      (background job, then a download). Plain layout until the district office form (EXT-010) arrives.
"use client";

import { useMutation } from "@tanstack/react-query";
import { Download, FileSpreadsheet, FileText, LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { downloadFile, useJob } from "@/hooks/use-jobs";
import { api } from "@/lib/api";
import { toastError } from "@/lib/errors";
import type { AreaLevel } from "@/lib/types";

type Format = "XLSX" | "PDF";

/** One format: start the export, follow the job, then offer the download. */
function ExportButton({ kind, level, id, format }: {
  kind: "enrollment" | "dropouts";
  level: AreaLevel;
  id: string | null;
  format: Format;
}) {
  const t = useTranslations();
  const [jobId, setJobId] = useState<string>();
  const job = useJob(jobId);
  const status = job.data?.status;
  const start = useMutation({
    mutationFn: () => api<{ jobId: string }>(`/api/v1/reports/${kind}/export`, {
      method: "POST", body: { format, scope: level, id },
    }),
    onSuccess: (queued) => setJobId(queued.jobId),
    onError: (e) => toastError(e, t),
  });
  const busy = start.isPending || (!!jobId && status !== "SUCCEEDED" && status !== "FAILED");
  const fileId = status === "SUCCEEDED" ? job.data?.resultFileId : null;
  const label = format === "PDF" ? "PDF" : "Excel";
  if (fileId) {
    return (
      <Button size="sm" onClick={() => downloadFile(fileId).catch((e) => toastError(e, t))}>
        <Download />{t("reports.export.download", { format: label })}
      </Button>
    );
  }
  return (
    <>
      <Button size="sm" variant="outline" disabled={busy} onClick={() => start.mutate()}>
        {busy ? <LoaderCircle className="animate-spin" /> : format === "PDF" ? <FileText /> : <FileSpreadsheet />}
        {busy ? t("reports.export.making") : t("reports.export.start", { format: label })}
      </Button>
      {status === "FAILED" && (
        <span role="alert" className="text-destructive self-center text-sm">
          {job.data?.error?.message ?? t("reports.export.failed")}
        </span>
      )}
    </>
  );
}

/** Excel and PDF export of the report shown, with a note that the layout is the plain one for now. */
export function ReportExport({ kind, level, id }: {
  kind: "enrollment" | "dropouts";
  level: AreaLevel;
  id: string | null;
}) {
  const t = useTranslations();
  return (
    <div className="grid gap-2">
      <div className="flex flex-wrap gap-2">
        <ExportButton kind={kind} level={level} id={id} format="XLSX" />
        <ExportButton kind={kind} level={level} id={id} format="PDF" />
      </div>
      <p className="text-muted-foreground text-xs">{t("reports.export.plainLayout")}</p>
    </div>
  );
}
