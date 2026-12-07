// req: S1-T15, FR-ORG-001, API-SCH-02 (details in scope), API-SCH-04 (edit with version)
"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeft, Info } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useParams } from "next/navigation";
import { PageHeader } from "@/components/app/page-header";
import { SchoolForm } from "@/components/app/school-form";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useMe } from "@/hooks/use-me";
import { api } from "@/lib/api";
import { errorText } from "@/lib/errors";
import { can } from "@/lib/menu";
import type { School } from "@/lib/types";

export default function SchoolPage() {
  const t = useTranslations();
  const { id } = useParams<{ id: string }>();
  const { data: me } = useMe();
  const school = useQuery({ queryKey: ["school", id], queryFn: () => api<School>(`/api/v1/schools/${id}`) });
  const editable = can(me, "SCHOOL_MANAGE");

  return (
    <>
      <PageHeader
        title={school.data?.nameKh ?? t("schools.details")}
        description={school.data?.nameEn ?? undefined}
        actions={<Button variant="outline" asChild><Link href="/schools"><ArrowLeft />{t("common.back")}</Link></Button>}
      />
      {school.isPending && <Skeleton className="h-96 w-full" />}
      {school.isError && <p className="text-destructive">{errorText(school.error, t)}</p>}
      {school.data && (
        <>
          {!editable && (
            <Alert><Info /><AlertDescription>{t("schools.viewOnly")}</AlertDescription></Alert>
          )}
          {/* key: a newer version from the server resets the form */}
          <SchoolForm key={school.data.version} school={school.data} readOnly={!editable} />
        </>
      )}
    </>
  );
}
