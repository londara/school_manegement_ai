// req: FR-PAR-003 (student login, grades 10–12), API-STU-10 (create), API-STU-10b (new temporary password, S7-T03)
"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { KeyRound, RotateCcw } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { ConfirmButton, TempPasswordDialog } from "@/components/app/dialogs";
import { studentKey } from "@/components/people/student-form";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { api } from "@/lib/api";
import { toastError } from "@/lib/errors";
import type { NewLogin, Student } from "@/lib/types";

/**
 * 학생 로그인 패널. The student's login: create one (grades 10–12, the server checks), or give a new temporary
 * password (it works 72 hours, the old one stops and the student is logged out). The password is shown once.
 */
export function StudentLoginCard({ student, canEdit }: { student: Student; canEdit: boolean }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [password, setPassword] = useState<string | null>(null);
  const done = (made: NewLogin, message: string) => {
    client.invalidateQueries({ queryKey: studentKey(student.id) });
    toast.success(message);
    setPassword(made.temporaryPassword);
  };
  const create = useMutation({
    mutationFn: () => api<NewLogin>(`/api/v1/students/${student.id}/account`, { method: "POST" }),
    onSuccess: (made) => done(made, t("records.login.created", { username: made.username })),
    onError: (e) => toastError(e, t),
  });
  const reset = useMutation({
    mutationFn: () => api<NewLogin>(`/api/v1/students/${student.id}/account/password-reset`, { method: "POST" }),
    onSuccess: (made) => done(made, t("records.login.issued", { username: made.username })),
    onError: (e) => toastError(e, t),
  });
  return (
    <Card>
      <CardHeader><CardTitle>{t("records.login.title")}</CardTitle></CardHeader>
      <CardContent className="space-y-3">
        <p className="text-muted-foreground text-sm">
          {student.hasLogin ? t("records.login.has") : t("records.login.none")}
        </p>
        {canEdit && (student.hasLogin ? (
          <ConfirmButton
            title={t("records.login.confirmNewPassword", { name: student.nameKh })}
            onConfirm={() => reset.mutate()}
            trigger={<Button variant="outline" size="sm" disabled={reset.isPending}><RotateCcw />{t("records.login.newPassword")}</Button>}
          />
        ) : (
          <Button variant="outline" size="sm" disabled={create.isPending} onClick={() => create.mutate()}>
            <KeyRound />{t("records.login.create")}
          </Button>
        ))}
      </CardContent>
      <TempPasswordDialog name={student.nameKh} password={password} onClose={() => setPassword(null)} />
    </Card>
  );
}
