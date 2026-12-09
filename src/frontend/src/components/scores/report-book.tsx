// req: S5-T09, FR-RES-005, API-RES-06/09, NFR-USE-05 (Khmer digits) — one student's report book on screen (staff:
// also before publishing) and its PDF: stored once and shared; the first request starts a job, the download follows.
"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { ArrowLeft, Download, LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { PageHeader } from "@/components/app/page-header";
import { useSchoolHref } from "@/components/app/school-choice";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useJob } from "@/hooks/use-jobs";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatDate, formatNumber } from "@/lib/khmer";
import type { ReportBook, ReportBookMark, StudentPdf } from "@/lib/types";
import { cn } from "@/lib/utils";
import type { RankingTarget } from "./ranking";

/** Query of the report book API for a result. */
function bookQuery(yearId: string, target: RankingTarget) {
  return {
    academicYearId: yearId, resultType: target.type, assessmentPeriodId: target.periodId, semesterId: target.semesterId,
  };
}

export function ReportBookView({ studentId, yearId, target, classId, family, backHref }: {
  studentId: string;
  yearId: string;
  target: RankingTarget;
  classId?: string;
  /** S5-T10: parent / student screens — the family endpoint (published only, even for a parent who is staff). */
  family?: boolean;
  backHref?: string;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const schoolHref = useSchoolHref();
  const path = family ? `/api/v1/me/children/${studentId}/report-book` : `/api/v1/students/${studentId}/report-book`;
  const book = useQuery({
    queryKey: ["report-book", family ? "family" : "staff", studentId, yearId, target.type, target.periodId ?? "",
      target.semesterId ?? ""],
    queryFn: () => api<ReportBook>(path, { query: bookQuery(yearId, target) }),
    retry: false,
  });
  const b = book.data;
  const n = (v: number | string) => formatNumber(v, locale);
  const fixed = (v: number) => n(Number(v).toFixed(2));
  const mark = (m: ReportBookMark | undefined) => !m || (m.score === null && !m.absent) ? "—"
    : m.absent ? t("scores.book.absent") : n(m.score ?? "");
  const rankingQuery = new URLSearchParams({ type: target.type });
  if (target.periodId) rankingQuery.set("period", target.periodId);
  if (target.semesterId) rankingQuery.set("semester", target.semesterId);

  return (
    <>
      <PageHeader
        title={b ? `${t("scores.book.title")} · ${b.nameKh}` : t("scores.book.title")}
        description={b && `${b.className} · ${t(`scores.ranking.${b.resultType}`)} · ${b.academicYear}`}
        actions={(
          <div className="flex flex-wrap gap-2">
            {classId && !family && (
              <Button variant="outline" asChild>
                <Link href={schoolHref(`/scores/classes/${classId}/ranking?${rankingQuery.toString()}`)}>
                  <ArrowLeft />{t("scores.book.back")}
                </Link>
              </Button>
            )}
            {backHref && (
              <Button variant="outline" size="lg" className="h-12" asChild>
                <Link href={backHref}><ArrowLeft />{t("common.back")}</Link>
              </Button>
            )}
            {b && (
              <StudentPdfButton studentId={studentId} yearId={yearId} target={target}
                published={family || !!b.publishedAt} />
            )}
          </div>
        )}
      />
      {book.isPending && <Skeleton className="h-72 w-full" />}
      {book.isError && (
        <Card className="p-6 text-center"><p className="text-destructive">{errorText(book.error, t)}</p></Card>
      )}
      {b && (
        <div className="space-y-4">
          <Card className="grid gap-x-6 gap-y-1 p-4 text-sm sm:grid-cols-2">
            <Info label={t("scores.book.school")} value={locale === "en" && b.schoolNameEn ? b.schoolNameEn : b.schoolNameKh} />
            <Info label={t("scores.book.class")} value={b.className} />
            <Info label={t("scores.book.student")}
              value={b.nameLatin && locale === "en" ? `${b.nameKh} (${b.nameLatin})` : b.nameKh} />
            <Info label={t("scores.ranking.code")} value={b.studentCode} />
            <Info label={t("scores.book.birth")} value={formatDate(b.dateOfBirth, locale)} />
            <Info label={t("scores.book.homeroom")} value={b.homeroomTeacher ?? "—"} />
            {!family && (
              <div className="sm:col-span-2" data-testid="book-publication">
                {b.publishedAt
                  ? <Badge className="bg-emerald-100 text-emerald-900 dark:bg-emerald-900/40 dark:text-emerald-100">
                    {t("scores.publish.publishedAt", { date: formatDate(b.publishedAt, locale) })}</Badge>
                  : <Badge variant="outline">{t("scores.book.unpublished")}</Badge>}
              </div>
            )}
          </Card>

          <div className="overflow-x-auto rounded-md border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("scores.book.subject")}</TableHead>
                  {b.columns.map((c) => <TableHead key={c.periodId} className="text-right">{nameOf(c, locale)}</TableHead>)}
                  <TableHead className="text-right">{t("scores.book.max")}</TableHead>
                  <TableHead className="text-right">{t("scores.book.coefficient")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {b.subjects.map((s) => (
                  <TableRow key={s.subjectId} className={cn(!s.counted && "text-muted-foreground")}>
                    <TableCell className="font-medium">{nameOf(s, locale)}</TableCell>
                    {b.columns.map((c, i) => (
                      <TableCell key={c.periodId} className="text-right tabular-nums">{mark(s.marks[i])}</TableCell>
                    ))}
                    <TableCell className="text-right tabular-nums">{n(s.maxScore)}</TableCell>
                    <TableCell className="text-right tabular-nums">{n(s.coefficient)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
              <TableFooter>
                <TableRow>
                  <TableCell>{t("scores.ranking.total")}</TableCell>
                  <TableCell colSpan={b.columns.length + 2} className="text-right tabular-nums" data-testid="book-total">
                    {fixed(b.total)}
                  </TableCell>
                </TableRow>
              </TableFooter>
            </Table>
          </div>

          <Card className="grid gap-x-6 gap-y-1 p-4 text-sm sm:grid-cols-2" data-testid="book-figures">
            <Info label={t("scores.ranking.average")} value={fixed(b.average)} strong />
            <Info label={t("scores.ranking.rank")} value={t("scores.ranking.of", { rank: n(b.rank), size: n(b.classSize) })} strong />
            <Info label={t("scores.ranking.percent")} value={fixed(b.percent)} />
            <Info label={t("scores.ranking.mention")}
              value={`${(locale === "en" ? b.mentionEn : b.mentionKh) ?? b.mentionKh ?? ""}${b.letterGrade ? ` (${b.letterGrade})` : ""}`}
              destructive={b.passing === false} />
            <Info label={t("scores.book.absences")} value={t("scores.book.absenceCounts", {
              permission: n(b.absences.permission), noPermission: n(b.absences.noPermission), late: n(b.absences.late),
            })} />
            <Info label={t("scores.book.dates")}
              value={`${formatDate(b.absences.from, locale)} – ${formatDate(b.absences.to, locale)}`} />
          </Card>

          <Card className="gap-1 p-4">
            <h2 className="text-sm font-medium">{t("scores.comment.title")}</h2>
            <p className="text-sm whitespace-pre-line" data-testid="book-comment">
              {b.teacherComment ?? <span className="text-muted-foreground">{t("scores.book.noComment")}</span>}
            </p>
          </Card>
        </div>
      )}
    </>
  );
}

function Info({ label, value, strong, destructive }: {
  label: string; value: string; strong?: boolean; destructive?: boolean;
}) {
  return (
    <div className="flex gap-2">
      <span className="text-muted-foreground">{label}:</span>
      <span className={cn(strong && "font-semibold", destructive && "text-destructive")}>{value}</span>
    </div>
  );
}

/**
 * The student's PDF (published results only): downloads at once when it is stored; otherwise starts the job,
 * shows that it is being made, and downloads when the job has finished.
 */
function StudentPdfButton({ studentId, yearId, target, published }: {
  studentId: string; yearId: string; target: RankingTarget; published: boolean;
}) {
  const t = useTranslations();
  const [jobId, setJobId] = useState<string>();
  const job = useJob(jobId);
  const status = job.data?.status;
  const asked = useRef<string | undefined>(undefined);
  const pdf = useMutation({
    mutationFn: () => api<StudentPdf>(`/api/v1/students/${studentId}/report-book/pdf`, { query: bookQuery(yearId, target) }),
    onSuccess: (res) => {
      if (res.status === "READY" && res.link) {
        setJobId(undefined);
        window.location.assign(res.link.downloadUrl);
      } else if (res.jobId) {
        setJobId(res.jobId);
      }
    },
    onError: (e) => toastError(e, t),
  });
  // the job has made the file: ask once more for the link
  useEffect(() => {
    if (status === "SUCCEEDED" && jobId && asked.current !== jobId) {
      asked.current = jobId;
      pdf.mutate();
    }
  }, [status, jobId, pdf]);
  const making = pdf.isPending || (!!jobId && status !== "SUCCEEDED" && status !== "FAILED");

  if (!published) {
    return <span className="text-muted-foreground self-center text-sm">{t("scores.book.pdfAfterPublish")}</span>;
  }
  return (
    <>
      <Button onClick={() => pdf.mutate()} disabled={making}>
        {making ? <LoaderCircle className="animate-spin" /> : <Download />}
        {making ? t("scores.book.making") : t("scores.book.pdf")}
      </Button>
      {status === "FAILED" && (
        <Alert variant="destructive" className="w-auto">
          <AlertDescription>{job.data?.error?.message ?? t("scores.book.failed")}</AlertDescription>
        </Alert>
      )}
    </>
  );
}
