// req: FR-ADM-004, API-STF-05 (assign an existing staff member — moved from another school — by staff code)
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle, UserPlus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { toast } from "sonner";
import { useSchoolHref } from "@/components/app/school-choice";
import { Button } from "@/components/ui/button";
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
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { clean } from "@/lib/form-values";
import type { Staff } from "@/lib/types";
import { CodeSelect, POSITIONS, TextField, today } from "./fields";
import { staffKey } from "./staff-form";

/** "Add from another school": finds the staff member by code and starts an assignment at this school. */
export function AddStaffDialog({ schoolId }: { schoolId: string }) {
  const t = useTranslations();
  const router = useRouter();
  const href = useSchoolHref();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [staffCode, setStaffCode] = useState("");
  const [position, setPosition] = useState("TEACHER");
  const [startDate, setStartDate] = useState(today());
  const [problem, setProblem] = useState<string>();
  const add = useMutation({
    mutationFn: () =>
      api<Staff>(`/api/v1/schools/${schoolId}/staff-assignments`, {
        method: "POST",
        body: { staffCode: clean(staffCode), position, startDate },
      }),
    onSuccess: (staff) => {
      client.setQueryData(staffKey(staff.id), staff);
      client.invalidateQueries({ queryKey: ["staff"] });
      setOpen(false);
      toast.success(t("people.staff.added"));
      router.push(href(`/staff/${staff.id}`));
    },
    onError: (e) => setProblem(errorText(e, t)),
  });
  const ready = !!clean(staffCode) && !!startDate;
  return (
    <Dialog open={open} onOpenChange={(o) => { setOpen(o); setProblem(undefined); }}>
      <DialogTrigger asChild>
        <Button variant="outline"><UserPlus />{t("people.staff.addExisting")}</Button>
      </DialogTrigger>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("people.staff.addExisting")}</DialogTitle>
          <DialogDescription>{t("people.staff.addExistingBody")}</DialogDescription>
        </DialogHeader>
        <form id="add-staff" noValidate onSubmit={(e) => { e.preventDefault(); if (ready) add.mutate(); }}>
          <FieldGroup>
            <TextField id="existingStaffCode" label={t("people.staff.staffCode")} value={staffCode}
              autoCapitalize="characters" onChange={(e) => setStaffCode(e.target.value)} />
            <CodeSelect id="existingPosition" label={t("people.staff.position")} value={position}
              onChange={setPosition} options={POSITIONS}
              optionLabel={(p) => t(`people.positions.${p}` as "people.positions.TEACHER")} />
            <TextField id="existingStartDate" type="date" label={t("people.staff.startDate")} value={startDate}
              onChange={(e) => setStartDate(e.target.value)} />
          </FieldGroup>
        </form>
        {problem && <p role="alert" className="text-destructive text-sm">{problem}</p>}
        <DialogFooter>
          <Button variant="outline" onClick={() => setOpen(false)}>{t("common.cancel")}</Button>
          <Button type="submit" form="add-staff" disabled={!ready || add.isPending}>
            {add.isPending && <LoaderCircle className="animate-spin" />}
            {t("common.save")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
