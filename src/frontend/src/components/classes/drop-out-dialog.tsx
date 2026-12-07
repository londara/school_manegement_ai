// req: FR-CLS-004 (drop-out with date and reason), BR-004 (leaving needs a reason), API-CLS-07
"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { LoaderCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useForm } from "react-hook-form";
import { toast } from "sonner";
import { z } from "zod";
import { Button } from "@/components/ui/button";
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
import { Textarea } from "@/components/ui/textarea";
import { api, ApiError } from "@/lib/api";
import { applyServerErrors } from "@/lib/errors";
import type { ClassStudent } from "@/lib/types";
import { studentsChanged, today } from "./shared";

const FIELDS = ["leftOn", "leaveReason"] as const;

/** Records that {@code student} dropped out of the class; open while {@code student} is set. */
export function DropOutDialog({ classId, student, onClose }: {
  classId: string;
  student: ClassStudent | null;
  onClose: () => void;
}) {
  const t = useTranslations();
  const client = useQueryClient();
  const required = t("common.required");
  const schema = z.object({
    leftOn: z.string().min(1, required),
    leaveReason: z.string().trim().min(1, required).max(300),
  });
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { leftOn: today(), leaveReason: "" } });
  const errors = form.formState.errors;

  const close = () => {
    form.reset({ leftOn: today(), leaveReason: "" });
    onClose();
  };

  const save = useMutation({
    mutationFn: (v: Values) =>
      api<ClassStudent[]>(`/api/v1/enrollments/${student!.enrollmentId}`, {
        method: "PATCH",
        body: { version: student!.version, status: "DROPPED_OUT", leftOn: v.leftOn, leaveReason: v.leaveReason.trim() },
      }),
    onSuccess: (list) => {
      studentsChanged(client, classId, list);
      toast.success(t("classes.droppedOut"));
      close();
    },
    onError: (e) => {
      if (e instanceof ApiError && e.code === "LEAVE_REASON_REQUIRED") {
        form.setError("leaveReason", { type: "server", message: e.message });
      } else if (e instanceof ApiError && e.code === "INVALID_DATE_RANGE") {
        form.setError("leftOn", { type: "server", message: e.message });
      } else {
        applyServerErrors(e, form.setError, FIELDS, t);
        if (e instanceof ApiError && (e.code === "VERSION_CONFLICT" || e.code === "ENROLLMENT_NOT_ACTIVE")) {
          studentsChanged(client, classId);
          close();
        }
      }
    },
  });

  return (
    <Dialog open={student !== null} onOpenChange={(o) => { if (!o) close(); }}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("classes.dropOutTitle", { name: student?.nameKh ?? "" })}</DialogTitle>
          <DialogDescription>{t("classes.dropOutBody")}</DialogDescription>
        </DialogHeader>
        <form id="drop-out" onSubmit={form.handleSubmit((v) => save.mutate(v))} noValidate>
          <FieldGroup>
            <Field data-invalid={!!errors.leftOn}>
              <FieldLabel htmlFor="leftOn">{t("classes.leftOn")}</FieldLabel>
              <Input id="leftOn" type="date" className="h-10" aria-invalid={!!errors.leftOn} {...form.register("leftOn")} />
              <FieldError errors={[errors.leftOn]} />
            </Field>
            <Field data-invalid={!!errors.leaveReason}>
              <FieldLabel htmlFor="leaveReason">{t("classes.leaveReason")}</FieldLabel>
              <Textarea id="leaveReason" rows={3} aria-invalid={!!errors.leaveReason} {...form.register("leaveReason")} />
              <FieldError errors={[errors.leaveReason]} />
            </Field>
          </FieldGroup>
        </form>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={close}>{t("common.cancel")}</Button>
          <Button type="submit" form="drop-out" variant="destructive" disabled={save.isPending}>
            {save.isPending && <LoaderCircle className="animate-spin" />}
            {t("classes.dropOut")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
