// req: FR-CLS-003 (move student between classes of the same grade), BR-002, API-CLS-08
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldLabel } from "@/components/ui/field";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { useAppLocale } from "@/hooks/use-me";
import { api, ApiError } from "@/lib/api";
import { toastError } from "@/lib/errors";
import { formatNumber } from "@/lib/khmer";
import type { ClassDetail, ClassStudent } from "@/lib/types";
import { studentsChanged, useClassList } from "./shared";

/** Moves {@code student} to another class of the same school, year and grade; open while it is set. */
export function MoveDialog({ cls, student, onClose }: {
  cls: ClassDetail;
  student: ClassStudent | null;
  onClose: () => void;
}) {
  const t = useTranslations();
  const locale = useAppLocale();
  const client = useQueryClient();
  const [target, setTarget] = useState("");
  const classes = useClassList(student ? cls.schoolId : undefined, cls.academicYearId);
  const options = (classes.data?.items ?? []).filter((c) => c.gradeId === cls.gradeId && c.id !== cls.id);

  const close = () => {
    setTarget("");
    onClose();
  };

  const move = useMutation({
    mutationFn: () =>
      api<ClassStudent[]>(`/api/v1/enrollments/${student!.enrollmentId}/move`, {
        method: "POST",
        body: { classId: Number(target) },
      }),
    onSuccess: (list) => {
      studentsChanged(client, target, list);
      studentsChanged(client, cls.id);
      toast.success(t("classes.moved"));
      close();
    },
    onError: (e) => {
      toastError(e, t);
      if (e instanceof ApiError && (e.code === "VERSION_CONFLICT" || e.code === "ENROLLMENT_NOT_ACTIVE")) {
        studentsChanged(client, cls.id);
      }
    },
  });

  return (
    <Dialog open={student !== null} onOpenChange={(o) => { if (!o) close(); }}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("classes.moveTitle", { name: student?.nameKh ?? "" })}</DialogTitle>
          <DialogDescription>{t("classes.moveBody")}</DialogDescription>
        </DialogHeader>
        {classes.isSuccess && options.length === 0 ? (
          <p className="text-muted-foreground text-sm">{t("classes.noOtherClass")}</p>
        ) : (
          <Field>
            <FieldLabel htmlFor="moveTo">{t("classes.moveTo")}</FieldLabel>
            <Select value={target} onValueChange={setTarget} disabled={!classes.isSuccess}>
              <SelectTrigger id="moveTo" className="w-full"><SelectValue placeholder={t("classes.choose")} /></SelectTrigger>
              <SelectContent>
                {options.map((c) => (
                  <SelectItem key={c.id} value={c.id}>
                    {c.name} · {t("classes.studentCount", { count: formatNumber(c.students, locale) })}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
        )}
        <DialogFooter>
          <Button type="button" variant="outline" onClick={close}>{t("common.cancel")}</Button>
          <Button type="button" disabled={!target || move.isPending} onClick={() => move.mutate()}>
            {move.isPending && <LoaderCircle className="animate-spin" />}
            {t("classes.move")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
