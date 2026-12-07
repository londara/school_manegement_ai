// req: FR-CLS-006 (subject teachers of a class), API-CLS-10 (list), API-CLS-11 (replace all)
"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api } from "@/lib/api";
import { errorText, toastError } from "@/lib/errors";
import type { ClassDetail, SubjectTeacher } from "@/lib/types";
import { CLASS_KEYS, NONE, StaffSelect, useSchoolStaff } from "./shared";

/** Subject → teacher table. With {@code editable}, Save sends the full list (unassigned subjects left out). */
export function TeachingAssignments({ cls, editable }: { cls: ClassDetail; editable: boolean }) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const rows = useQuery({
    queryKey: CLASS_KEYS.teachers(cls.id),
    queryFn: () => api<SubjectTeacher[]>(`/api/v1/classes/${cls.id}/teaching-assignments`),
  });
  const staff = useSchoolStaff(cls.schoolId, editable);
  // Only the rows the user changed; the rest come from the server list.
  const [edits, setEdits] = useState<Record<string, string>>({});
  const valueOf = (r: SubjectTeacher) => edits[r.subjectId] ?? r.staffId ?? NONE;
  const dirty = (rows.data ?? []).some((r) => valueOf(r) !== (r.staffId ?? NONE));

  const save = useMutation({
    mutationFn: () => {
      const items = (rows.data ?? [])
        .map((r) => ({ subjectId: r.subjectId, staffId: valueOf(r) }))
        .filter((r) => r.staffId !== NONE)
        .map((r) => ({ subjectId: Number(r.subjectId), staffId: Number(r.staffId) }));
      return api<SubjectTeacher[]>(`/api/v1/classes/${cls.id}/teaching-assignments`, { method: "PUT", body: { items } });
    },
    onSuccess: (list) => {
      client.setQueryData(CLASS_KEYS.teachers(cls.id), list);
      client.invalidateQueries({ queryKey: ["me-teaching"] });
      setEdits({});
      toast.success(t("classes.teachersSaved"));
    },
    onError: (e) => toastError(e, t),
  });

  const list = rows.data ?? [];
  // The server list may name a teacher who is not in the loaded staff list (e.g. left the school).
  const staffFor = (r: SubjectTeacher) =>
    r.staffId && !staff.data?.some((s) => s.staffId === r.staffId)
      ? [{ staffId: r.staffId, nameKh: r.staffName ?? "", nameLatin: null }, ...(staff.data ?? [])]
      : staff.data;

  return (
    <div className="space-y-3">
      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("classes.subject")}</TableHead>
              <TableHead className="w-1/2">{t("classes.teacher")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {rows.isPending && Array.from({ length: 5 }, (_, i) => (
              <TableRow key={i}><TableCell colSpan={2}><Skeleton className="h-6 w-full" /></TableCell></TableRow>
            ))}
            {rows.isError && (
              <TableRow><TableCell colSpan={2} className="text-destructive py-8 text-center">
                {errorText(rows.error, t)}
              </TableCell></TableRow>
            )}
            {rows.isSuccess && list.length === 0 && (
              <TableRow><TableCell colSpan={2} className="text-muted-foreground py-8 text-center">
                {t("classes.noSubjects")}
              </TableCell></TableRow>
            )}
            {list.map((r) => {
              const subject = nameOf(r, locale);
              return (
                <TableRow key={r.subjectId}>
                  <TableCell className="font-medium whitespace-normal">{subject}</TableCell>
                  <TableCell>
                    {editable ? (
                      <StaffSelect staff={staffFor(r)} value={valueOf(r)} label={subject}
                        noneLabel={t("classes.noTeacher")}
                        onChange={(v) => setEdits((e) => ({ ...e, [r.subjectId]: v }))} />
                    ) : (
                      <span className={r.staffName ? "" : "text-muted-foreground"}>
                        {r.staffName ?? t("classes.noTeacher")}
                      </span>
                    )}
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      </Card>
      {editable && list.length > 0 && (
        <div className="flex justify-end gap-2">
          <Button variant="outline" disabled={!dirty || save.isPending} onClick={() => setEdits({})}>
            {t("common.cancel")}
          </Button>
          <Button disabled={!dirty || save.isPending} onClick={() => save.mutate()}>
            {save.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </div>
      )}
    </div>
  );
}
