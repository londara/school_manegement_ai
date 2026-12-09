// req: S4-T07, FR-RES-003, API-RES-03, NFR-USE-05 (Khmer digits) — a class's ranking list: rank / class size, total,
// average, percent, mention; printable.
// req: S5-T09, FR-RES-002/004/005, API-RES-04/07/08 — publish the class's result (director), the homeroom teacher's
// comment per student (until published), each student's report book, one PDF for the whole class (job).
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeft, BookOpen, Download, FileText, LoaderCircle, MessageSquare, Pencil, Printer, Send } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import { toast } from "sonner";
import { PageHeader } from "@/components/app/page-header";
import { useSchoolHref } from "@/components/app/school-choice";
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
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Textarea } from "@/components/ui/textarea";
import { downloadFile, useJob } from "@/hooks/use-jobs";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { toastError } from "@/lib/errors";
import { formatDate, formatNumber } from "@/lib/khmer";
import type { Publication, RankingList, RankRow, ResultType, TeacherHome } from "@/lib/types";
import { cn } from "@/lib/utils";
import { StateRows } from "../academic/shared";
import { useClassDetail } from "../classes/shared";

/** Which results to list: the type and its period or semester (a year needs neither). */
export type RankingTarget = { type: ResultType; periodId?: string; semesterId?: string };

const COMMENT_MAX = 1000;

/** Query string of a student's report book page for this result. */
export function reportBookQuery(target: RankingTarget, yearId: string, classId: string): string {
  const q = new URLSearchParams({ year: yearId, type: target.type, class: classId });
  if (target.periodId) q.set("period", target.periodId);
  if (target.semesterId) q.set("semester", target.semesterId);
  return q.toString();
}

/** The body naming the result (publish, class PDF). */
function resultBody(target: RankingTarget) {
  return { resultType: target.type, assessmentPeriodId: target.periodId, semesterId: target.semesterId };
}

export function RankingView({ classId, target }: { classId: string; target: RankingTarget }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const schoolHref = useSchoolHref();
  const me = useMe();
  const client = useQueryClient();
  const cls = useClassDetail(classId);
  const rankingKey = ["ranking", classId, target.type, target.periodId ?? "", target.semesterId ?? ""];
  const ranking = useQuery({
    queryKey: rankingKey,
    queryFn: () => api<RankingList>(`/api/v1/classes/${classId}/results`, {
      query: { resultType: target.type, assessmentPeriodId: target.periodId, semesterId: target.semesterId },
    }),
    retry: false,
  });
  const permissions = me.data?.permissions ?? [];
  const approves = permissions.includes("SCORE_APPROVE");
  const teacher = me.data?.roles.some((r) => r.code === "TEACHER") ?? false;
  // the homeroom teacher writes the comments (the server checks it too)
  const teaching = useQuery({
    queryKey: ["me-teaching"],
    queryFn: () => api<TeacherHome>("/api/v1/me/teaching"),
    enabled: teacher,
    retry: false,
  });
  const homeroom = teaching.data?.classes.some((c) => c.classId === classId && c.homeroom) ?? false;
  const r = ranking.data;
  const published = !!r?.publishedAt;
  const n = (v: number | string) => formatNumber(v, locale);
  const fixed = (v: number) => n(v.toFixed(2));
  const className = r?.className ?? cls.data?.name;
  const yearId = cls.data?.academicYearId;
  const [editing, setEditing] = useState<RankRow>();
  const hasRows = !!r && r.rows.length > 0;

  return (
    <>
      <PageHeader
        title={className ? `${t("scores.ranking.title")} · ${className}` : t("scores.ranking.title")}
        description={(
          <>
            {t(`scores.ranking.${target.type}`)}
            {r?.calculatedAt && ` · ${t("scores.ranking.calculatedAt", { date: formatDate(r.calculatedAt, locale) })}`}
          </>
        )}
        actions={(
          <div className="flex flex-wrap gap-2 print:hidden">
            <Button variant="outline" asChild>
              {approves
                ? <Link href={schoolHref("/scores")}><ArrowLeft />{t("scores.ranking.back")}</Link>
                : <Link href={`/scores/classes/${classId}`}><ArrowLeft />{t("scores.ranking.backClass")}</Link>}
            </Button>
            <Button variant="outline" onClick={() => window.print()} disabled={!hasRows}>
              <Printer />{t("scores.ranking.print")}
            </Button>
            {hasRows && <ClassPdfButton classId={classId} target={target} />}
            {hasRows && approves && <PublishButton classId={classId} target={target} published={published} />}
          </div>
        )}
      />
      {r && hasRows && (
        <div className="flex flex-wrap items-center gap-2 print:hidden" data-testid="publication">
          {published
            ? <Badge className="bg-emerald-100 text-emerald-900 dark:bg-emerald-900/40 dark:text-emerald-100">
              <Send aria-hidden />{t("scores.publish.publishedAt", { date: formatDate(r.publishedAt, locale) })}</Badge>
            : <Badge variant="outline">{t("scores.publish.notYet")}</Badge>}
          {homeroom && !published && (
            <span className="text-muted-foreground text-sm">{t("scores.comment.hint")}</span>
          )}
        </div>
      )}
      <div className="overflow-x-auto rounded-md border print:overflow-visible print:border-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead className="w-20">{t("scores.ranking.rank")}</TableHead>
              <TableHead className="hidden sm:table-cell print:table-cell">{t("scores.ranking.code")}</TableHead>
              <TableHead>{t("scores.ranking.name")}</TableHead>
              <TableHead className="text-right">{t("scores.ranking.total")}</TableHead>
              <TableHead className="text-right">{t("scores.ranking.average")}</TableHead>
              <TableHead className="hidden text-right sm:table-cell print:table-cell">{t("scores.ranking.percent")}</TableHead>
              <TableHead>{t("scores.ranking.mention")}</TableHead>
              <TableHead className="min-w-40">{t("scores.comment.title")}</TableHead>
              <TableHead className="print:hidden"><span className="sr-only">{t("scores.book.title")}</span></TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            <StateRows query={ranking} colSpan={9} empty={false} />
            {r && r.rows.length === 0 && (
              <TableRow>
                <TableCell colSpan={9} className="text-muted-foreground py-8 text-center">
                  {t("scores.ranking.notCalculated")}
                </TableCell>
              </TableRow>
            )}
            {r?.rows.map((row) => (
              <TableRow key={row.enrollmentId}>
                <TableCell className="font-semibold tabular-nums">
                  {t("scores.ranking.of", { rank: n(row.rank), size: n(row.classSize) })}
                </TableCell>
                <TableCell className="hidden font-mono text-xs sm:table-cell print:table-cell">{row.studentCode}</TableCell>
                <TableCell>
                  <span className="font-medium">{row.nameKh}</span>
                  {row.nameLatin && locale === "en" && (
                    <span className="text-muted-foreground block text-xs">{row.nameLatin}</span>
                  )}
                </TableCell>
                <TableCell className="text-right tabular-nums">{fixed(row.total)}</TableCell>
                <TableCell className="text-right font-semibold tabular-nums">{fixed(row.average)}</TableCell>
                <TableCell className="hidden text-right tabular-nums sm:table-cell print:table-cell">
                  {fixed(row.percent)}
                </TableCell>
                <TableCell className={cn(row.passing === false && "text-destructive")}>
                  {(locale === "en" ? row.mentionEn : row.mentionKh) ?? row.mentionKh ?? ""}
                  {row.letterGrade && ` (${row.letterGrade})`}
                </TableCell>
                <TableCell className="max-w-64 text-sm whitespace-normal">
                  <div className="flex items-start gap-1">
                    <span className="min-w-0 flex-1 break-words" data-testid={`comment-${row.enrollmentId}`}>
                      {row.teacherComment ?? ""}
                    </span>
                    {homeroom && !published && (
                      <Button variant="ghost" size="icon" className="size-8 shrink-0 print:hidden"
                        aria-label={t("scores.comment.editFor", { name: row.nameKh })}
                        onClick={() => setEditing(row)}>
                        {row.teacherComment ? <Pencil /> : <MessageSquare />}
                      </Button>
                    )}
                  </div>
                </TableCell>
                <TableCell className="print:hidden">
                  {yearId && (
                    <Button variant="ghost" size="sm" asChild>
                      <Link href={schoolHref(`/scores/students/${row.studentId}/report-book?${reportBookQuery(target, yearId, classId)}`)}
                        aria-label={t("scores.book.openFor", { name: row.nameKh })}>
                        <BookOpen />{t("scores.book.open")}
                      </Link>
                    </Button>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      {editing && (
        <CommentDialog row={editing} onClose={() => setEditing(undefined)} onSaved={(text) => {
          // only this row changed: update the list without reading it again
          client.setQueryData<RankingList>(rankingKey, (old) => old && {
            ...old, rows: old.rows.map((x) => (x.resultId === editing.resultId ? { ...x, teacherComment: text } : x)),
          });
          setEditing(undefined);
        }} />
      )}
    </>
  );
}

/** Publish (or publish again) this class's result after a confirmation. */
function PublishButton({ classId, target, published }: { classId: string; target: RankingTarget; published: boolean }) {
  const t = useTranslations();
  const client = useQueryClient();
  const publish = useMutation({
    mutationFn: () => api<Publication>(`/api/v1/classes/${classId}/results/publish`, {
      method: "POST", body: resultBody(target),
    }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ["ranking", classId] });
      toast.success(t("scores.publish.classDone"));
    },
    onError: (e) => toastError(e, t),
  });
  if (published) return null;
  return (
    <AlertDialog>
      <AlertDialogTrigger asChild>
        <Button disabled={publish.isPending}>
          {publish.isPending ? <LoaderCircle className="animate-spin" /> : <Send />}{t("scores.publish.class")}
        </Button>
      </AlertDialogTrigger>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{t("scores.publish.classTitle")}</AlertDialogTitle>
          <AlertDialogDescription>{t("scores.publish.confirmBody")}</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>{t("common.cancel")}</AlertDialogCancel>
          <AlertDialogAction onClick={() => publish.mutate()}>{t("scores.publish.class")}</AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

/** One PDF with every student's report book (background job), then its download. */
function ClassPdfButton({ classId, target }: { classId: string; target: RankingTarget }) {
  const t = useTranslations();
  const [jobId, setJobId] = useState<string>();
  const job = useJob(jobId);
  const status = job.data?.status;
  const start = useMutation({
    mutationFn: () => api<{ jobId: string }>(`/api/v1/classes/${classId}/report-books/pdf`, {
      method: "POST", body: resultBody(target),
    }),
    onSuccess: (queued) => setJobId(queued.jobId),
    onError: (e) => toastError(e, t),
  });
  const busy = start.isPending || (!!jobId && status !== "SUCCEEDED" && status !== "FAILED");
  const fileId = status === "SUCCEEDED" ? job.data?.resultFileId : null;
  if (fileId) {
    return (
      <Button onClick={() => downloadFile(fileId).catch((e) => toastError(e, t))}>
        <Download />{t("scores.book.classDownload")}
      </Button>
    );
  }
  return (
    <>
      <Button variant="outline" disabled={busy} onClick={() => start.mutate()}>
        {busy ? <LoaderCircle className="animate-spin" /> : <FileText />}
        {busy ? t("scores.book.making") : t("scores.book.classPdf")}
      </Button>
      {status === "FAILED" && (
        <span role="alert" className="text-destructive self-center text-sm">
          {job.data?.error?.message ?? t("scores.book.failed")}
        </span>
      )}
    </>
  );
}

/** The homeroom teacher's comment for one student (up to 1000 characters; empty clears it). */
function CommentDialog({ row, onClose, onSaved }: {
  row: RankRow;
  onClose: () => void;
  onSaved: (text: string | null) => void;
}) {
  const t = useTranslations();
  const [text, setText] = useState(row.teacherComment ?? "");
  const [error, setError] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: () => api<{ resultId: string; teacherComment: string | null }>(
      `/api/v1/student-results/${row.resultId}/comment`, { method: "PATCH", body: { teacherComment: text } }),
    onSuccess: (saved) => {
      toast.success(t("scores.comment.saved"));
      onSaved(saved.teacherComment);
    },
    onError: (e) => {
      const field = e instanceof ApiError ? e.errors.find((x) => x.field === "teacherComment") : undefined;
      if (field) setError(field.message);
      else toastError(e, t);
    },
  });
  return (
    <Dialog open onOpenChange={(open) => { if (!open) onClose(); }}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("scores.comment.title")} · {row.nameKh}</DialogTitle>
          <DialogDescription>{t("scores.comment.body")}</DialogDescription>
        </DialogHeader>
        <Field data-invalid={!!error}>
          <FieldLabel htmlFor="teacher-comment">{t("scores.comment.label")}</FieldLabel>
          <Textarea id="teacher-comment" value={text} maxLength={COMMENT_MAX} rows={5} aria-invalid={!!error}
            onChange={(e) => { setText(e.target.value); setError(null); }} />
          <p className="text-muted-foreground text-right text-xs tabular-nums">{text.length} / {COMMENT_MAX}</p>
          {error && <FieldError>{error}</FieldError>}
        </Field>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
          <Button onClick={() => save.mutate()} disabled={save.isPending}>
            {save.isPending && <LoaderCircle className="animate-spin" />}{t("common.save")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
