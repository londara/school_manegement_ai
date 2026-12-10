// req: FR-OPS-001, API-AUD-01/02 — the audit log screen (S7-T11)
"use client";

import { useTranslations } from "next-intl";
import { AuditLogView } from "@/components/audit/audit-log";
import { PageHeader } from "@/components/app/page-header";

export default function AuditPage() {
  const t = useTranslations("audit");
  return (
    <>
      <PageHeader title={t("title")} description={t("description")} />
      <AuditLogView />
    </>
  );
}
