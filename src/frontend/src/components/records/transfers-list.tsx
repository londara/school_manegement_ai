// req: FR-TRF-001..004, API-TRF-02 (lists), API-TRF-03 (summary before accepting, PM 2026-12-10),
//      API-TRF-04 (accept into a class / reject with reason / cancel), BR-013
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Check, LoaderCircle, Search, X } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { ConfirmButton, LoadMore } from "@/components/app/dialogs";
import { useClassList } from "@/components/classes/shared";
import { formatDay, today } from "@/components/people/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Textarea } from "@/components/ui/textarea";
import { useAppLocale } from "@/hooks/use-me";
import { useDebounced, usePaged } from "@/hooks/use-reference";
import { api, ApiError } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import type { TransferDetail, TransferRow, TransferStatus } from "@/lib/types";
import { TRANSFERS_KEY } from "./transfer-out";

const ALL = "all";
const STATUSES: TransferStatus[] = ["REQUESTED", "ACCEPTED", "REJECTED", "CANCELLED"];
type Direction = "incoming" | "outgoing";

/** The waiting transfer seen by the receiving school: the summary and yearly history, then accept or reject. */
function IncomingDialog({ row, schoolId, canEdit, onClose }: {
  row: TransferRow;
  schoolId: string;
  canEdit: boolean;
  onClose: () => void;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [mode, setMode] = useState<"view" | "accept" | "reject">("view");
  const [classId, setClassId] = useState("");
  const [enrolledOn, setEnrolledOn] = useState(today());
  const [repeater, setRepeater] = useState(false);
  const [reason, setReason] = useState("");
  const [problem, setProblem] = useState<string>();
  const detail = useQuery({
    queryKey: [TRANSFERS_KEY, "detail", row.id],
    queryFn: () => api<TransferDetail>(`/api/v1/transfers/${row.id}`),
  });
  const classes = useClassList(schoolId);
  const done = (message: string) => {
    client.invalidateQueries({ queryKey: [TRANSFERS_KEY] });
    toast.success(message);
    onClose();
  };
  const fail = (e: unknown) => {
    if (e instanceof ApiError && e.code === "TRANSFER_NOT_PENDING") client.invalidateQueries({ queryKey: [TRANSFERS_KEY] });
    setProblem(errorText(e, t));
  };
  const version = detail.data?.transfer.version ?? row.version;
  const accept = useMutation({
    mutationFn: () => api<TransferRow>(`/api/v1/transfers/${row.id}/accept`, {
      method: "POST", body: { version, classId: Number(classId), enrolledOn, repeater },
    }),
    onSuccess: () => done(t("records.transfers.accepted", {
      name: row.nameKh, class: classes.data?.items.find((c) => c.id === classId)?.name ?? "",
    })),
    onError: fail,
  });
  const reject = useMutation({
    mutationFn: () => api<TransferRow>(`/api/v1/transfers/${row.id}/reject`, {
      method: "POST", body: { version, reason: reason.trim() },
    }),
    onSuccess: () => done(t("records.transfers.rejected")),
    onError: fail,
  });
  const num = (v: string | number) => formatNumber(v, locale);
  const pending = accept.isPending || reject.isPending;
  const submit = () => {
    setProblem(undefined);
    if (mode === "accept") {
      if (!classId) setProblem(t("common.required"));
      else accept.mutate();
    } else if (mode === "reject") {
      if (!reason.trim()) setProblem(t("common.required"));
      else reject.mutate();
    }
  };
  const title = mode === "accept" ? t("records.transfers.acceptTitle", { name: row.nameKh })
    : mode === "reject" ? t("records.transfers.rejectTitle", { name: row.nameKh }) : row.nameKh;

  return (
    <Dialog open onOpenChange={(o) => { if (!o) onClose(); }}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription>{t("records.transfers.summaryNote")}</DialogDescription>
        </DialogHeader>
        <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
          <dt className="text-muted-foreground">{t("people.students.studentCode")}</dt>
          <dd className="font-mono">{num(row.studentCode)}</dd>
          {row.nameLatin && (<><dt className="text-muted-foreground">{t("people.nameLatin")}</dt><dd>{row.nameLatin}</dd></>)}
          <dt className="text-muted-foreground">{t("people.gender")}</dt>
          <dd>{t(`people.genders.${row.gender}`)}</dd>
          {row.dateOfBirth && (<><dt className="text-muted-foreground">{t("people.dateOfBirth")}</dt>
            <dd>{formatDay(row.dateOfBirth, locale)}</dd></>)}
          {row.gradeId !== null && (<><dt className="text-muted-foreground">{t("people.students.grade")}</dt>
            <dd>{t("records.grade", { grade: num(row.gradeId) })}</dd></>)}
          <dt className="text-muted-foreground">{t("records.transfers.from")}</dt>
          <dd>{row.fromSchoolName ?? t("records.transfers.outside")}</dd>
          <dt className="text-muted-foreground">{t("records.transfer.reason")}</dt>
          <dd>{row.reason}</dd>
          {row.transferLetterNo && (<><dt className="text-muted-foreground">{t("records.transfer.letterNo")}</dt>
            <dd>{num(row.transferLetterNo)}</dd></>)}
        </dl>
        {mode === "view" && row.status === "REQUESTED" && (
          <div className="space-y-2">
            <h3 className="text-sm font-medium">{t("records.transfers.yearlyHistory")}</h3>
            {detail.isPending && <Skeleton className="h-12 w-full" />}
            <ul className="divide-y text-sm">
              {detail.data?.history.map((h, i) => (
                <li key={i} className="flex flex-wrap gap-x-3 py-1">
                  <span className="font-medium">{num(h.academicYear)}</span>
                  {h.gradeId !== null && <span>{t("records.grade", { grade: num(h.gradeId) })}</span>}
                  {h.schoolName && <span className="text-muted-foreground">{h.schoolName}</span>}
                  {h.result && <span>{t(`records.history.results.${h.result}` as "records.history.results.PROMOTED")}</span>}
                </li>
              ))}
            </ul>
          </div>
        )}
        {mode === "accept" && (
          <FieldGroup>
            <Field data-invalid={!!problem && !classId}>
              <FieldLabel htmlFor="ac-class">{t("records.transfers.class")}</FieldLabel>
              <Select value={classId} onValueChange={setClassId}>
                <SelectTrigger id="ac-class" className="w-full"><SelectValue placeholder={t("schools.choose")} /></SelectTrigger>
                <SelectContent>
                  {classes.data?.items.map((c) => (
                    <SelectItem key={c.id} value={c.id}>{c.name} · {t("records.grade", { grade: num(c.gradeId) })}</SelectItem>
                  ))}
                </SelectContent>
              </Select>
              {classes.isSuccess && classes.data.items.length === 0 && (
                <p className="text-muted-foreground text-sm">{t("records.transfers.noClasses")}</p>
              )}
            </Field>
            <Field>
              <FieldLabel htmlFor="ac-enrolledOn">{t("records.transfers.enrolledOn")}</FieldLabel>
              <Input id="ac-enrolledOn" type="date" value={enrolledOn} onChange={(e) => setEnrolledOn(e.target.value)} />
            </Field>
            <Field orientation="horizontal">
              <Checkbox id="ac-repeater" checked={repeater} onCheckedChange={(c) => setRepeater(c === true)} />
              <FieldLabel htmlFor="ac-repeater">{t("records.transfers.repeater")}</FieldLabel>
            </Field>
          </FieldGroup>
        )}
        {mode === "reject" && (
          <Field data-invalid={!!problem && !reason.trim()}>
            <FieldLabel htmlFor="rj-reason">{t("records.transfers.rejectReason")}</FieldLabel>
            <Textarea id="rj-reason" rows={2} maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)} />
          </Field>
        )}
        {problem && <FieldError role="alert">{problem}</FieldError>}
        <DialogFooter>
          {mode === "view" ? (
            canEdit && row.status === "REQUESTED" ? (
              <>
                <Button variant="outline" onClick={() => setMode("reject")}><X />{t("records.transfers.reject")}</Button>
                <Button onClick={() => setMode("accept")}><Check />{t("records.transfers.accept")}</Button>
              </>
            ) : (
              <Button onClick={onClose}>{t("common.close")}</Button>
            )
          ) : (
            <>
              <Button variant="outline" onClick={() => { setMode("view"); setProblem(undefined); }}>{t("common.back")}</Button>
              <Button variant={mode === "reject" ? "destructive" : "default"} disabled={pending} onClick={submit}>
                {pending && <LoaderCircle className="animate-spin" />}
                {mode === "reject" ? t("records.transfers.reject") : t("records.transfers.accept")}
              </Button>
            </>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/**
 * 전학 목록. Incoming and outgoing transfers of one school, newest first, with a status filter and a search by
 * student ID. Incoming waiting ones open a summary to accept into a class or reject with a reason; outgoing
 * waiting ones can be cancelled (the student stays).
 */
export function TransfersList({ schoolId, canEdit }: { schoolId: string; canEdit: boolean }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [direction, setDirection] = useState<Direction>("incoming");
  const [status, setStatus] = useState<string>("REQUESTED");
  const [code, setCode] = useState("");
  const studentCode = useDebounced(toWesternDigits(code.trim()));
  const [open, setOpen] = useState<TransferRow | null>(null);
  const list = usePaged<TransferRow>(TRANSFERS_KEY, `/api/v1/schools/${schoolId}/transfers`, {
    direction,
    status: status === ALL ? undefined : status,
    studentCode: studentCode || undefined,
  });
  const rows = list.data?.pages.flatMap((p) => p.items) ?? [];
  const cancel = useMutation({
    mutationFn: (row: TransferRow) => api<TransferRow>(`/api/v1/transfers/${row.id}/cancel`, {
      method: "POST", body: { version: row.version },
    }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: [TRANSFERS_KEY] });
      toast.success(t("records.transfers.cancelled"));
    },
    onError: (e) => toastError(e, t),
  });

  return (
    <div className="grid gap-4">
      <Tabs value={direction} onValueChange={(d) => setDirection(d as Direction)}>
        <TabsList>
          <TabsTrigger value="incoming">{t("records.transfers.incoming")}</TabsTrigger>
          <TabsTrigger value="outgoing">{t("records.transfers.outgoing")}</TabsTrigger>
        </TabsList>
      </Tabs>
      <div className="grid gap-2 sm:flex sm:items-center">
        <div className="relative sm:w-64">
          <Search className="text-muted-foreground absolute top-1/2 left-2.5 size-4 -translate-y-1/2" />
          <Input className="pl-8" placeholder={t("records.transfers.findByCode")} aria-label={t("records.transfers.findByCode")}
            value={code} onChange={(e) => setCode(e.target.value)} />
        </div>
        <Select value={status} onValueChange={setStatus}>
          <SelectTrigger className="w-full sm:w-44" aria-label={t("records.transfers.status")}><SelectValue /></SelectTrigger>
          <SelectContent>
            <SelectItem value={ALL}>{t("records.transfers.all")}</SelectItem>
            {STATUSES.map((s) => (
              <SelectItem key={s} value={s}>{t(`records.transfers.statuses.${s}` as "records.transfers.statuses.REQUESTED")}</SelectItem>
            ))}
          </SelectContent>
        </Select>
      </div>
      {list.isPending && <Skeleton className="h-24 w-full" />}
      {list.isError && <p className="text-destructive">{errorText(list.error, t)}</p>}
      {list.isSuccess && rows.length === 0 && <p className="text-muted-foreground py-8 text-center">{t("records.transfers.none")}</p>}
      <ul className="grid gap-2">
        {rows.map((r) => (
          <li key={r.id}>
            <Card className="py-3">
              <CardContent className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                <div className="min-w-0 space-y-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-medium">{r.nameKh}</span>
                    <span className="text-muted-foreground font-mono text-sm">{formatNumber(r.studentCode, locale)}</span>
                    <Badge variant={r.status === "REQUESTED" ? "default" : "outline"}>
                      {t(`records.transfers.statuses.${r.status}` as "records.transfers.statuses.REQUESTED")}
                    </Badge>
                  </div>
                  <div className="text-muted-foreground flex flex-wrap gap-x-3 text-sm">
                    <span>
                      {direction === "incoming"
                        ? `${t("records.transfers.from")}: ${r.fromSchoolName ?? t("records.transfers.outside")}`
                        : `${t("records.transfers.to")}: ${r.toSchoolName ?? t("records.transfers.outside")}`}
                    </span>
                    <span>{t(`records.transfer.types.${r.transferType}` as "records.transfer.types.MID_YEAR")}</span>
                    <span>{t("records.transfers.requestedOn", { date: formatDay(r.requestedAt, locale) })}</span>
                    {r.rejectReason && <span>{t("records.transfers.rejectedBecause", { reason: r.rejectReason })}</span>}
                  </div>
                </div>
                <div className="flex gap-2">
                  {direction === "incoming" && (
                    <Button size="sm" variant={r.status === "REQUESTED" && canEdit ? "default" : "outline"} onClick={() => setOpen(r)}>
                      {t("records.transfers.open")}
                    </Button>
                  )}
                  {direction === "outgoing" && canEdit && r.status === "REQUESTED" && (
                    <ConfirmButton destructive title={t("records.transfers.confirmCancel", { name: r.nameKh })}
                      onConfirm={() => cancel.mutate(r)}
                      trigger={<Button size="sm" variant="outline" disabled={cancel.isPending}>{t("records.transfers.cancel")}</Button>} />
                  )}
                </div>
              </CardContent>
            </Card>
          </li>
        ))}
      </ul>
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => list.fetchNextPage()} />
      {open && <IncomingDialog row={open} canEdit={canEdit}
        schoolId={schoolId} onClose={() => setOpen(null)} />}
    </div>
  );
}
