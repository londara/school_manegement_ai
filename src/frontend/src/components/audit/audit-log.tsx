// req: FR-OPS-001, API-AUD-01 (history of one record), API-AUD-02 (one user's changes, at most 31 days) — S7-T11.
//      The server limits a director to their own school and masks personal data; this screen only shows it.
"use client";

import { useTranslations } from "next-intl";
import { useState, type FormEvent } from "react";
import { LoadMore } from "@/components/app/dialogs";
import { CodeSelect, today } from "@/components/people/fields";
import { formatTime } from "@/components/reports/report-parts";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useAppLocale } from "@/hooks/use-me";
import { usePaged } from "@/hooks/use-reference";
import { errorText } from "@/lib/errors";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import type { AuditLog } from "@/lib/types";

/** Tables people look up most (the API accepts any audited table). */
export const AUDIT_TABLES = [
  "students", "guardians", "enrollments", "scores", "score_sheets", "classes", "staff", "users", "user_roles",
  "student_transfers", "prior_education_records", "national_exam_results", "student_certificates", "announcements",
  "result_publications",
] as const;
export const MAX_DAYS = 31;

type Search =
  | { mode: "record"; tableName: string; recordId: string }
  | { mode: "user"; userId: string; from: string; to: string };

/** Days from {@code from} to {@code to}, both included (yyyy-mm-dd). */
export function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000) + 1;
}

/** A yyyy-mm-dd day {@code n} days before {@code day}. */
function minusDays(day: string, n: number): string {
  const d = new Date(`${day}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() - n);
  return d.toISOString().slice(0, 10);
}

/** The changed fields as "key: value" lines (the server sends changed fields only, masked). */
function Changes({ label, data }: { label: string; data: unknown }) {
  if (data === null || data === undefined) return null;
  const entries = typeof data === "object" && !Array.isArray(data) ? Object.entries(data as Record<string, unknown>) : [["", data]];
  return (
    <div className="min-w-0">
      <p className="text-muted-foreground text-xs">{label}</p>
      <dl className="grid grid-cols-[auto_1fr] gap-x-2 text-xs">
        {entries.map(([k, v]) => (
          <div key={String(k)} className="contents">
            <dt className="font-mono">{String(k)}</dt>
            <dd className="font-mono break-all">{typeof v === "object" ? JSON.stringify(v) : String(v)}</dd>
          </div>
        ))}
      </dl>
    </div>
  );
}

function Results({ search, onUser }: { search: Search; onUser: (userId: string) => void }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const query = search.mode === "record"
    ? { tableName: search.tableName, recordId: search.recordId }
    : { userId: search.userId, from: search.from, to: search.to };
  const list = usePaged<AuditLog>("audit-logs", "/api/v1/audit-logs", query);
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];
  const table = (name: string) => (AUDIT_TABLES as readonly string[]).includes(name)
    ? t(`audit.tables.${name}` as "audit.tables.students") : name;
  return (
    <div className="grid gap-2">
      {list.isPending && <Skeleton className="h-24 w-full" />}
      {list.isError && <p role="alert" className="text-destructive">{errorText(list.error, t)}</p>}
      {list.isSuccess && rows.length === 0 && <p className="text-muted-foreground py-8 text-center">{t("audit.none")}</p>}
      <ul className="grid gap-2">
        {rows.map((r) => (
          <li key={r.id}>
            <Card className="py-3">
              <CardContent className="grid gap-2">
                <div className="flex flex-wrap items-center gap-2 text-sm">
                  <span className="font-medium tabular-nums">{formatTime(r.createdAt, locale)}</span>
                  <Badge variant="secondary">{r.action}</Badge>
                  <span>{table(r.tableName)}{r.recordId && ` #${formatNumber(r.recordId, locale)}`}</span>
                  <span className="text-muted-foreground">·</span>
                  {r.userId ? (
                    <button type="button" className="hover:underline" title={t("audit.userChanges")}
                      onClick={() => onUser(r.userId!)}>
                      {r.userName ?? r.userId} ({formatNumber(r.userId, locale)})
                    </button>
                  ) : <span className="text-muted-foreground">{t("audit.system")}</span>}
                </div>
                {r.reason && <p className="text-sm">{t("audit.reason")}: {r.reason}</p>}
                <div className="grid gap-3 sm:grid-cols-2">
                  <Changes label={t("audit.before")} data={r.oldData} />
                  <Changes label={t("audit.after")} data={r.newData} />
                </div>
              </CardContent>
            </Card>
          </li>
        ))}
      </ul>
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => list.fetchNextPage()} />
    </div>
  );
}

/**
 * 감사 로그 화면. Search by record (what, which ID) or by user (user ID and up to 31 days); newest first. A
 * user's name in a result opens their changes of the last 31 days.
 */
export function AuditLogView() {
  const t = useTranslations();
  const [mode, setMode] = useState<"record" | "user">("record");
  const [tableName, setTableName] = useState<string>("students");
  const [recordId, setRecordId] = useState("");
  const [userId, setUserId] = useState("");
  const [to, setTo] = useState(today());
  const [from, setFrom] = useState(minusDays(today(), MAX_DAYS - 1));
  const [problem, setProblem] = useState<string>();
  const [search, setSearch] = useState<Search | null>(null);

  const digits = (v: string) => toWesternDigits(v.trim());
  const submit = (e: FormEvent) => {
    e.preventDefault();
    setProblem(undefined);
    if (mode === "record") {
      if (!/^\d+$/.test(digits(recordId))) return setProblem(t(digits(recordId) ? "common.invalid" : "common.required"));
      setSearch({ mode, tableName, recordId: digits(recordId) });
    } else {
      if (!/^\d+$/.test(digits(userId))) return setProblem(t(digits(userId) ? "common.invalid" : "common.required"));
      if (!from || !to || to < from || daysBetween(from, to) > MAX_DAYS) return setProblem(t("audit.maxDays"));
      setSearch({ mode, userId: digits(userId), from, to });
    }
  };
  const showUser = (id: string) => {
    const end = today();
    const start = minusDays(end, MAX_DAYS - 1);
    setMode("user");
    setUserId(id);
    setFrom(start);
    setTo(end);
    setProblem(undefined);
    setSearch({ mode: "user", userId: id, from: start, to: end });
  };

  return (
    <div className="grid gap-4">
      <Tabs value={mode} onValueChange={(m) => { setMode(m as "record" | "user"); setProblem(undefined); }}>
        <TabsList>
          <TabsTrigger value="record">{t("audit.byRecord")}</TabsTrigger>
          <TabsTrigger value="user">{t("audit.byUser")}</TabsTrigger>
        </TabsList>
      </Tabs>
      <form noValidate onSubmit={submit} className="grid items-end gap-3 sm:grid-cols-[repeat(3,minmax(0,14rem))_auto]">
        {mode === "record" ? (
          <>
            <CodeSelect id="au-table" label={t("audit.table")} value={tableName} onChange={setTableName}
              options={AUDIT_TABLES} optionLabel={(c) => t(`audit.tables.${c}` as "audit.tables.students")} />
            <Field>
              <FieldLabel htmlFor="au-record">{t("audit.recordId")}</FieldLabel>
              <Input id="au-record" inputMode="numeric" value={recordId} onChange={(e) => setRecordId(e.target.value)} />
            </Field>
          </>
        ) : (
          <>
            <Field>
              <FieldLabel htmlFor="au-user">{t("audit.userId")}</FieldLabel>
              <Input id="au-user" inputMode="numeric" value={userId} onChange={(e) => setUserId(e.target.value)} />
            </Field>
            <Field>
              <FieldLabel htmlFor="au-from">{t("audit.from")}</FieldLabel>
              <Input id="au-from" type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
            </Field>
            <Field>
              <FieldLabel htmlFor="au-to">{t("audit.to")}</FieldLabel>
              <Input id="au-to" type="date" value={to} onChange={(e) => setTo(e.target.value)} />
              <FieldDescription>{t("audit.maxDays")}</FieldDescription>
            </Field>
          </>
        )}
        <Button type="submit">{t("audit.search")}</Button>
      </form>
      {problem && <FieldError>{problem}</FieldError>}
      {search && <Results key={JSON.stringify(search)} search={search} onUser={showUser} />}
    </div>
  );
}
