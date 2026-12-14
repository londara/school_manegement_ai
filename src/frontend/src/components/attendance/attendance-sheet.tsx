// req: S3-T08, FR-ATT-001..003, BR-023..025, NFR-USE-03 (phone-first: 360 px, large touch targets, weak internet),
// API-ATT-01/02 — the teacher's attendance sheet: everyone present, one tap per late / absent student, sticky Save.
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CalendarDays, ChevronLeft, ChevronRight, Info, LoaderCircle, MessageSquareText, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useMemo, useRef, useState } from "react";
import { toast } from "sonner";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { useYears } from "@/hooks/use-academic";
import { useAppLocale, useMe } from "@/hooks/use-me";
import { api, ApiError, newIdempotencyKey } from "@/lib/api";
import {
  type Absence, addDays, dateWindow, NEXT_STATUS, saveSheet, schoolTime, schoolToday, TEACHER_DAYS_BACK,
} from "@/lib/attendance";
import { errorText, toastError } from "@/lib/errors";
import { formatDate, formatNumber } from "@/lib/khmer";
import type { AttendanceSheet as Sheet, AttendanceStatus, SheetRow } from "@/lib/types";
import { cn } from "@/lib/utils";

/** Query key of one class's sheet on one date. */
export const sheetKey = (classId: string, date: string) => ["attendance-sheet", classId, date] as const;

/** Colours of the status chip: present stays quiet, the others stand out (also told by text, not colour only). */
const CHIP: Record<AttendanceStatus, string> = {
  PRESENT: "bg-muted text-muted-foreground",
  LATE: "bg-amber-100 text-amber-900 dark:bg-amber-900/40 dark:text-amber-100",
  ABSENT_PERMISSION: "bg-sky-100 text-sky-900 dark:bg-sky-900/40 dark:text-sky-100",
  ABSENT_NO_PERMISSION: "bg-red-100 text-red-900 dark:bg-red-900/40 dark:text-red-100",
};

/** The sheet page: date picker + the sheet of that date. */
export function AttendanceSheetView({ classId, date }: { classId: string; date?: string }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const router = useRouter();
  const pathname = usePathname();
  const { data: me } = useMe();
  const years = useYears();
  const today = schoolToday();
  const day = date && /^\d{4}-\d{2}-\d{2}$/.test(date) ? date : today;
  const year = years.data?.find((y) => y.startDate <= day && y.endDate >= day) ?? years.data?.find((y) => y.current);
  const range = dateWindow(me, year, today);
  const sheet = useQuery({
    queryKey: sheetKey(classId, day),
    queryFn: () => api<Sheet>(`/api/v1/classes/${classId}/attendance`, { query: { date: day } }),
    retry: false,
  });
  const go = (next: string) => router.replace(`${pathname}?date=${next}`);

  return (
    <div className="mx-auto w-full max-w-2xl space-y-3">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight">
          {sheet.data?.className ?? t("attendance.sheet.title")}
        </h1>
        <p className="text-muted-foreground text-sm">{t("attendance.sheet.title")}</p>
      </div>

      <div className="flex items-center gap-2">
        <Button variant="outline" size="icon" className="size-11 shrink-0" aria-label={t("attendance.sheet.prevDay")}
          disabled={day <= range.min} onClick={() => go(addDays(day, -1))}>
          <ChevronLeft />
        </Button>
        <label className="relative flex-1">
          <span className="sr-only">{t("attendance.sheet.date")}</span>
          <CalendarDays className="text-muted-foreground pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2"
            aria-hidden />
          <Input id="attendance-date" type="date" className="h-11 pl-9 text-base" value={day} min={range.min}
            max={range.max} onChange={(e) => e.target.value && go(e.target.value)} />
        </label>
        <Button variant="outline" size="icon" className="size-11 shrink-0" aria-label={t("attendance.sheet.nextDay")}
          disabled={day >= range.max} onClick={() => go(addDays(day, 1))}>
          <ChevronRight />
        </Button>
      </div>
      <p className="text-muted-foreground text-sm" data-testid="sheet-date">{formatDate(day, locale)}</p>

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
      {sheet.data && <SheetForm key={`${sheet.data.date}:${sheet.data.version ?? 0}`} sheet={sheet.data} />}
    </div>
  );
}

type Marks = Record<string, { status: AttendanceStatus; note: string }>;

const initialMarks = (rows: SheetRow[]): Marks =>
  Object.fromEntries(rows.map((r) => [r.enrollmentId, { status: r.status, note: r.note ?? "" }]));

const absencesOf = (marks: Marks): Absence[] =>
  Object.entries(marks)
    .filter(([, m]) => m.status !== "PRESENT")
    .map(([enrollmentId, m]) => ({
      enrollmentId,
      status: m.status as Absence["status"],
      ...(m.note.trim() ? { note: m.note.trim() } : {}),
    }));

/** The list of students and the sticky Save bar. Remounted when the server's version changes. */
function SheetForm({ sheet }: { sheet: Sheet }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [marks, setMarks] = useState<Marks>(() => initialMarks(sheet.students));
  const [openNote, setOpenNote] = useState<string | null>(null);
  // One key per request body: a retry of the same save reuses it, a changed list gets a new one.
  const keyRef = useRef<{ body: string; key: string } | null>(null);

  const absences = useMemo(() => absencesOf(marks), [marks]);
  const original = useMemo(() => JSON.stringify(absencesOf(initialMarks(sheet.students))), [sheet.students]);
  const dirty = JSON.stringify(absences) !== original;
  const count = (s: AttendanceStatus) => Object.values(marks).filter((m) => m.status === s).length;
  const late = count("LATE");
  const absent = count("ABSENT_PERMISSION") + count("ABSENT_NO_PERMISSION");

  const save = useMutation({
    mutationFn: () => {
      const body = { version: sheet.version, absences };
      const text = JSON.stringify(body);
      if (keyRef.current?.body !== text) keyRef.current = { body: text, key: newIdempotencyKey() };
      return saveSheet(sheet.classId, sheet.date, body, keyRef.current.key);
    },
    onSuccess: (saved) => {
      client.setQueryData(sheetKey(sheet.classId, sheet.date), saved);
      client.invalidateQueries({ queryKey: ["attendance-daily"] });
      toast.success(t("attendance.sheet.saved"));
    },
    onError: (error) => {
      if (error instanceof ApiError && error.code === "VERSION_CONFLICT") {
        toast.error(t("attendance.sheet.conflict"));
        client.invalidateQueries({ queryKey: sheetKey(sheet.classId, sheet.date) });
        return;
      }
      toastError(error, t);
    },
  });

  const editable = sheet.editable;
  const tap = (row: SheetRow) => {
    if (!editable || save.isPending) return;
    setMarks((m) => ({ ...m, [row.enrollmentId]: { ...m[row.enrollmentId], status: NEXT_STATUS[m[row.enrollmentId].status] } }));
  };
  const setNote = (id: string, note: string) => setMarks((m) => ({ ...m, [id]: { ...m[id], note } }));
  const canSave = editable && !save.isPending && (dirty || !sheet.taken) && sheet.students.length > 0;

  return (
    <>
      {sheet.taken && sheet.takenAt && (
        <Alert>
          <Info />
          <AlertDescription>
            {t("attendance.sheet.alreadyTaken", { time: formatNumber(schoolTime(sheet.updatedAt ?? sheet.takenAt), locale) })}
          </AlertDescription>
        </Alert>
      )}
      {!editable && sheet.notEditable && (
        <Alert>
          <TriangleAlert />
          <AlertDescription data-testid="not-editable">
            {t.has(`attendance.notEditable.${sheet.notEditable}`)
              ? t(`attendance.notEditable.${sheet.notEditable}`, { days: formatNumber(TEACHER_DAYS_BACK, locale) })
              : t("attendance.notEditable.FORBIDDEN")}
          </AlertDescription>
        </Alert>
      )}
      {editable && sheet.students.length > 0 && (
        <p className="text-muted-foreground text-sm">{t("attendance.sheet.hint")}</p>
      )}
      {sheet.students.length === 0 && (
        <Card className="p-6 text-center"><p className="text-muted-foreground">{t("attendance.sheet.noStudents")}</p></Card>
      )}

      <ol className="space-y-2" aria-label={sheet.className}>
        {sheet.students.map((row, i) => {
          const mark = marks[row.enrollmentId];
          const name = row.nameLatin && locale === "en" ? `${row.nameKh} (${row.nameLatin})` : row.nameKh;
          const noteOpen = openNote === row.enrollmentId || (mark.status !== "PRESENT" && mark.note !== "");
          return (
            <li key={row.enrollmentId}>
              <Card className={cn("gap-0 overflow-hidden p-0", mark.status !== "PRESENT" && "border-foreground/20")}>
                <div className="flex items-stretch">
                  <button type="button" onClick={() => tap(row)} disabled={!editable}
                    aria-label={`${name}: ${t(`attendance.status.${mark.status}`)}`}
                    className="focus-visible:ring-ring/50 flex min-h-16 flex-1 items-center gap-3 px-3 py-2 text-left outline-none select-none focus-visible:ring-3 active:bg-muted/60 disabled:cursor-default">
                    {/* WCAG 2.5.3 (axe label-content-name-mismatch): the row number and the short status are drawn
                        with CSS, so the visible text is the name, which the aria-label starts with */}
                    <span aria-hidden="true" data-testid="row-number" data-n={formatNumber(i + 1, locale)}
                      className="text-muted-foreground w-7 shrink-0 text-right text-sm tabular-nums before:content-[attr(data-n)]" />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-base leading-tight font-medium">{row.nameKh}</span>
                      {row.nameLatin && (
                        <span className="text-muted-foreground block truncate text-xs">({row.nameLatin})</span>
                      )}
                    </span>
                    <span aria-hidden="true" data-testid="row-status" data-short={t(`attendance.short.${mark.status}`)}
                      className={cn("shrink-0 rounded-full px-3 py-1.5 text-sm font-medium after:content-[attr(data-short)]",
                        CHIP[mark.status])} />
                  </button>
                  {mark.status !== "PRESENT" && (
                    <button type="button" aria-label={t("attendance.sheet.noteFor", { name })}
                      aria-expanded={noteOpen} disabled={!editable && !mark.note}
                      onClick={() => setOpenNote(openNote === row.enrollmentId ? null : row.enrollmentId)}
                      className="text-muted-foreground hover:text-foreground focus-visible:ring-ring/50 flex w-12 items-center justify-center border-l outline-none focus-visible:ring-3">
                      <MessageSquareText className="size-5" />
                    </button>
                  )}
                </div>
                {mark.status !== "PRESENT" && noteOpen && (
                  <div className="border-t px-3 py-2">
                    <Input aria-label={t("attendance.sheet.noteFor", { name })} value={mark.note} maxLength={200}
                      placeholder={t("attendance.sheet.notePlaceholder")} disabled={!editable}
                      onChange={(e) => setNote(row.enrollmentId, e.target.value)} />
                  </div>
                )}
              </Card>
            </li>
          );
        })}
      </ol>

      {sheet.students.length > 0 && (
        <div className="bg-background/95 sticky bottom-0 z-20 -mx-4 border-t px-4 pt-3 pb-[max(0.75rem,env(safe-area-inset-bottom))] backdrop-blur md:-mx-6 md:px-6 print:hidden">
          <div className="mx-auto flex w-full max-w-2xl flex-col gap-2">
            <p className="text-muted-foreground text-center text-sm" data-testid="sheet-summary">
              {t("attendance.sheet.summary", {
                students: formatNumber(sheet.students.length, locale),
                present: formatNumber(sheet.students.length - late - absent, locale),
                late: formatNumber(late, locale),
                absent: formatNumber(absent, locale),
              })}
            </p>
            {editable && (
              <Button size="lg" className="h-12 w-full text-base" disabled={!canSave} onClick={() => save.mutate()}>
                {save.isPending && <LoaderCircle className="animate-spin" />}
                {save.isPending ? t("attendance.sheet.saving")
                  : !sheet.taken ? t("attendance.sheet.save")
                    : dirty ? t("attendance.sheet.saveAgain") : t("attendance.sheet.upToDate")}
              </Button>
            )}
            <Link href={`/attendance/classes/${sheet.classId}/summary?month=${sheet.date.slice(0, 7)}`}
              className="text-primary text-center text-sm underline-offset-4 hover:underline">
              {t("attendance.sheet.monthly")}
            </Link>
          </div>
        </div>
      )}
    </>
  );
}
