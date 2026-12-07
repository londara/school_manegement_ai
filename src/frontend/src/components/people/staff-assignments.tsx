// req: FR-ADM-004, API-STF-02 (assignment history), API-STF-06 (end assignment: transfer / retire, history kept)
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, LogOut } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { FieldGroup } from "@/components/ui/field";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAppLocale } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import type { Staff, StaffAssignment } from "@/lib/types";
import { formatDay, TextField, today } from "./fields";
import { staffKey } from "./staff-form";

/** Asks for the last working day, then ends one current assignment. */
function EndAssignmentDialog({ staff, assignment }: { staff: Staff; assignment: StaffAssignment }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [endDate, setEndDate] = useState(today());
  const [problem, setProblem] = useState<string>();
  const end = useMutation({
    mutationFn: () =>
      api<Staff>(`/api/v1/staff-assignments/${assignment.id}/end`, { method: "POST", body: { endDate } }),
    onSuccess: (saved) => {
      client.setQueryData(staffKey(staff.id), saved);
      client.invalidateQueries({ queryKey: ["staff"] });
      setOpen(false);
      toast.success(t("people.staff.ended"));
    },
    onError: (e) => setProblem(errorText(e, t)),
  });
  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); setProblem(undefined); }}>
      <DialogTrigger asChild>
        <Button variant="outline" size="sm"><LogOut />{t("people.staff.endAssignment")}</Button>
      </DialogTrigger>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("people.staff.endTitle", { name: staff.nameKh, school: assignment.schoolName })}</DialogTitle>
          <DialogDescription>{t("people.staff.endBody")}</DialogDescription>
        </DialogHeader>
        <FieldGroup>
          <TextField id="endDate" type="date" label={t("people.staff.endDate")} value={endDate}
            min={assignment.startDate.slice(0, 10)} onChange={(e) => setEndDate(e.target.value)} />
        </FieldGroup>
        {problem && <p role="alert" className="text-destructive text-sm">{problem}</p>}
        <DialogFooter>
          <Button variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
          <Button variant="destructive" disabled={!endDate || end.isPending} onClick={() => end.mutate()}>
            {end.isPending && <LoaderCircle className="animate-spin" />}
            {t("people.staff.endAssignment")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/** Work history of a staff member, newest first; current assignments can be ended by managers. */
export function StaffAssignments({ staff, canManage }: { staff: Staff; canManage: boolean }) {
  const t = useTranslations();
  const locale = useAppLocale();
  return (
    <Card>
      <CardHeader><CardTitle>{t("people.staff.history")}</CardTitle></CardHeader>
      <CardContent className="px-0 sm:px-6">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>{t("people.staff.school")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("people.staff.startDate")}</TableHead>
              <TableHead className="hidden sm:table-cell">{t("people.staff.endDate")}</TableHead>
              {canManage && <TableHead className="text-right"><span className="sr-only">{t("common.actions")}</span></TableHead>}
            </TableRow>
          </TableHeader>
          <TableBody>
            {staff.assignments.length === 0 && (
              <TableRow><TableCell colSpan={4} className="text-muted-foreground py-6 text-center">
                {t("common.nothingFound")}
              </TableCell></TableRow>
            )}
            {staff.assignments.map((a) => (
              <TableRow key={a.id}>
                <TableCell className="whitespace-normal">
                  <div className="font-medium">{a.schoolName}</div>
                  <div className="text-muted-foreground text-xs">
                    {t(`people.positions.${a.position}` as "people.positions.TEACHER")}
                  </div>
                  <div className="text-muted-foreground text-xs sm:hidden">
                    {formatDay(a.startDate, locale)} – {a.endDate ? formatDay(a.endDate, locale) : t("people.current")}
                  </div>
                </TableCell>
                <TableCell className="hidden sm:table-cell">{formatDay(a.startDate, locale)}</TableCell>
                <TableCell className="hidden sm:table-cell">
                  {a.endDate ? formatDay(a.endDate, locale) : <Badge variant="secondary">{t("people.current")}</Badge>}
                </TableCell>
                {canManage && (
                  <TableCell className="text-right">
                    {!a.endDate && <EndAssignmentDialog staff={staff} assignment={a} />}
                  </TableCell>
                )}
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </CardContent>
    </Card>
  );
}
