// req: FR-TRF-001..004, API-TRF-02..04 — the school's incoming and outgoing transfers (S7-T10)
"use client";

import { useTranslations } from "next-intl";
import { PageHeader } from "@/components/app/page-header";
import { SchoolChoice, useSchoolId } from "@/components/app/school-choice";
import { TransfersList } from "@/components/records/transfers-list";
import { useMe } from "@/hooks/use-me";
import { can } from "@/lib/menu";

export default function TransfersPage() {
  const t = useTranslations();
  const schoolId = useSchoolId();
  const { data: me } = useMe();
  return (
    <>
      <PageHeader title={t("records.transfers.title")} description={t("records.transfers.description")} />
      <SchoolChoice />
      {schoolId && <TransfersList key={schoolId} schoolId={schoolId} canEdit={can(me, "TRANSFER_MANAGE")} />}
    </>
  );
}
