// req: FR-RPT-001..005, API-RPT-01..05, API-RPT-07 — "Reports" (replaces the coming-soon entry, S7-T11): the
//      dashboard of the user's own area with drill-down, and the enrollment / dropout reports of the area shown
"use client";

import { ArrowLeft } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { PageHeader } from "@/components/app/page-header";
import { AreaDashboardView, SchoolReportList, startStep, type AreaStep } from "@/components/reports/area-reports";
import { SchoolDashboard } from "@/components/reports/school-dashboard";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useMe } from "@/hooks/use-me";

function Reports({ start }: { start: AreaStep }) {
  const t = useTranslations("reports");
  const [trail, setTrail] = useState<AreaStep[]>([start]);
  const step = trail[trail.length - 1];
  const parent = trail.length > 1 ? trail[trail.length - 2] : null;
  const title = step.name ?? t(`levels.${step.level}`);
  return (
    <div className="grid gap-4">
      <div className="flex flex-wrap items-center gap-2">
        {parent && (
          <Button variant="outline" size="sm" onClick={() => setTrail(trail.slice(0, -1))}>
            <ArrowLeft />{t("up", { level: parent.name ?? t(`levels.${parent.level}`) })}
          </Button>
        )}
        <h2 className="text-lg font-semibold">{title}</h2>
        {step.name && <span className="text-muted-foreground text-sm">{t(`levels.${step.level}`)}</span>}
      </div>
      <Tabs defaultValue="dashboard" className="gap-4">
        <TabsList>
          <TabsTrigger value="dashboard">{t("tabs.dashboard")}</TabsTrigger>
          <TabsTrigger value="enrollment">{t("tabs.enrollment")}</TabsTrigger>
          <TabsTrigger value="dropouts">{t("tabs.dropouts")}</TabsTrigger>
        </TabsList>
        <TabsContent value="dashboard">
          {step.level === "SCHOOL"
            ? <SchoolDashboard schoolId={step.id!} />
            : <AreaDashboardView key={`${step.level}-${step.id}`} step={{ ...step, level: step.level }}
                onOpen={(next) => setTrail([...trail, next])} />}
        </TabsContent>
        <TabsContent value="enrollment"><SchoolReportList key={`e-${step.level}-${step.id}`} step={step} kind="enrollment" /></TabsContent>
        <TabsContent value="dropouts"><SchoolReportList key={`d-${step.level}-${step.id}`} step={step} kind="dropouts" /></TabsContent>
      </Tabs>
    </div>
  );
}

export default function ReportsPage() {
  const t = useTranslations("reports");
  const { data: me } = useMe();
  const start = me ? startStep(me) : null;
  return (
    <>
      <PageHeader title={t("title")} description={t("description")} />
      {me && !start && <p className="text-muted-foreground">{t("noScope")}</p>}
      {start && <Reports start={start} />}
    </>
  );
}
