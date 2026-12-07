// req: FR-OPS-002 (progress), API-JOB-01..03, FR-STU-003 (import + error report)
"use client";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { Job, StoredFile } from "@/lib/types";

/** Uploads one .xlsx file for an import; returns the stored file (its ID starts the import). */
export async function uploadFile(file: File): Promise<StoredFile> {
  const form = new FormData();
  form.append("file", file);
  return api<StoredFile>("/api/v1/files/uploads", { method: "POST", form });
}

/** Opens a short-lived signed download link for a file the user owns (e.g. an import error report). */
export async function downloadFile(fileId: string) {
  const link = await api<{ downloadUrl: string }>(`/api/v1/files/${fileId}`);
  window.location.assign(link.downloadUrl);
}

/** Starts a browser download of a template served by the API (cookies authenticate the GET). */
export function downloadTemplate(path: string) {
  window.location.assign(path);
}

const DONE = new Set(["SUCCEEDED", "FAILED"]);

/** Polls a background job every second until it ends. */
export function useJob(jobId: string | undefined) {
  return useQuery({
    queryKey: ["job", jobId],
    queryFn: () => api<Job>(`/api/v1/jobs/${jobId}`),
    enabled: !!jobId,
    refetchInterval: (query) => (query.state.data && DONE.has(query.state.data.status) ? false : 1000),
  });
}
