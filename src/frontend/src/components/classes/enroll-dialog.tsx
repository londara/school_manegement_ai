// req: FR-CLS-003 (enroll students), BR-002 (one active class per student and year), API-CLS-06
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, Search, UserPlus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { useAppLocale } from "@/hooks/use-me";
import { useDebounced } from "@/hooks/use-reference";
import { api, newIdempotencyKey } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { formatNumber, toWesternDigits } from "@/lib/khmer";
import type { ClassDetail, ClassStudent, Page, StudentRow } from "@/lib/types";
import { studentsChanged, today } from "./shared";

/** The API takes at most this many students per request. */
const MAX = 200;

/** "Enroll students" button with a search + multi-select dialog. Only students without a class can be chosen. */
export function EnrollDialog({ cls }: { cls: ClassDetail }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState("");
  const [chosen, setChosen] = useState<Map<string, StudentRow>>(new Map());
  const [enrolledOn, setEnrolledOn] = useState(today);
  const [repeater, setRepeater] = useState(false);
  const search = useDebounced(toWesternDigits(q.trim()));

  const students = useQuery({
    queryKey: ["enroll-search", cls.schoolId, search],
    queryFn: () => api<Page<StudentRow>>(`/api/v1/schools/${cls.schoolId}/students`, { query: { q: search, limit: 50 } }),
    enabled: open,
  });

  const enroll = useMutation({
    mutationFn: () =>
      api<ClassStudent[]>(`/api/v1/classes/${cls.id}/enrollments`, {
        method: "POST",
        idempotencyKey: newIdempotencyKey(),
        body: {
          studentIds: [...chosen.keys()].map(Number),
          enrolledOn: enrolledOn || undefined,
          isRepeater: repeater || undefined,
        },
      }),
    onSuccess: (list) => {
      studentsChanged(client, cls.id, list);
      client.invalidateQueries({ queryKey: ["enroll-search"] });
      toast.success(t("classes.enrolled"));
      setOpen(false);
      reset();
    },
  });

  const reset = () => {
    setQ("");
    setChosen(new Map());
    setEnrolledOn(today());
    setRepeater(false);
    enroll.reset();
  };

  const toggle = (s: StudentRow, on: boolean) => {
    const next = new Map(chosen);
    if (on) next.set(s.id, s); else next.delete(s.id);
    setChosen(next);
  };
  const rows = students.data?.items ?? [];

  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); if (!o) reset(); }}>
      <DialogTrigger asChild>
        <Button><UserPlus />{t("classes.enroll")}</Button>
      </DialogTrigger>
      <DialogContent className="flex max-h-[90dvh] flex-col">
        <DialogHeader>
          <DialogTitle>{t("classes.enrollTitle", { name: cls.name })}</DialogTitle>
          <DialogDescription>{t("classes.enrollBody")}</DialogDescription>
        </DialogHeader>
        <div className="relative">
          <Search className="text-muted-foreground absolute top-1/2 left-2.5 size-4 -translate-y-1/2" />
          <Input className="h-10 pl-8" value={q} onChange={(e) => setQ(e.target.value)}
            placeholder={t("classes.searchStudents")} aria-label={t("classes.searchStudents")} />
        </div>
        <ul className="-mx-1 min-h-32 flex-1 overflow-y-auto" aria-label={t("classes.students")}>
          {students.isPending && Array.from({ length: 4 }, (_, i) => (
            <li key={i} className="p-2"><Skeleton className="h-8 w-full" /></li>
          ))}
          {students.isError && <li className="text-destructive p-2 text-sm">{errorText(students.error, t)}</li>}
          {students.isSuccess && rows.length === 0 && (
            <li className="text-muted-foreground p-2 text-sm">{t("common.nothingFound")}</li>
          )}
          {rows.map((s) => {
            const taken = s.classId !== null;
            const full = !chosen.has(s.id) && chosen.size >= MAX;
            const box = `enroll-${s.id}`;
            return (
              <li key={s.id}>
                <label htmlFor={box}
                  className="hover:bg-muted flex min-h-11 items-center gap-3 rounded-md px-2 py-1.5 has-disabled:opacity-60">
                  <Checkbox id={box} disabled={taken || full} checked={chosen.has(s.id)}
                    onCheckedChange={(on) => toggle(s, on === true)} aria-label={s.nameKh} />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate font-medium">{s.nameKh}</span>
                    <span className="text-muted-foreground block truncate text-xs">
                      {formatNumber(s.studentCode, locale)}{s.nameLatin ? ` · ${s.nameLatin}` : ""}
                    </span>
                  </span>
                  {taken && (
                    <span className="text-muted-foreground shrink-0 text-xs">
                      {t("classes.inClass", { name: s.className ?? "" })}
                    </span>
                  )}
                </label>
              </li>
            );
          })}
        </ul>
        <div className="grid gap-3 sm:grid-cols-2">
          <Field>
            <FieldLabel htmlFor="enrolledOn">{t("classes.enrolledOn")}</FieldLabel>
            <Input id="enrolledOn" type="date" className="h-10" value={enrolledOn}
              onChange={(e) => setEnrolledOn(e.target.value)} />
          </Field>
          <Field orientation="horizontal" className="self-end">
            <Checkbox id="enrollRepeater" checked={repeater} onCheckedChange={(on) => setRepeater(on === true)} />
            <FieldLabel htmlFor="enrollRepeater" className="font-normal">{t("classes.enrollAsRepeater")}</FieldLabel>
          </Field>
        </div>
        {enroll.isError && (
          <p role="alert" className="text-destructive text-sm">{errorText(enroll.error, t)}</p>
        )}
        <DialogFooter className="items-center">
          <span className="text-muted-foreground mr-auto text-sm" aria-live="polite">
            {t("classes.selected", { count: formatNumber(chosen.size, locale) })}
          </span>
          <Button type="button" variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
          <Button type="button" disabled={chosen.size === 0 || enroll.isPending} onClick={() => enroll.mutate()}>
            {enroll.isPending && <LoaderCircle className="animate-spin" />}
            {t("classes.enrollSubmit")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
