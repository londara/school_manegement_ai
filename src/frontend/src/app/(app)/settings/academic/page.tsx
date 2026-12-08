// req: S2-T11, FR-ADM-005, FR-ADM-006, FR-ADM-007, BR-030, BR-037, BR-064, EXT-003, API-CAL-01..05, API-CUR-01..06, API-CAL-08/09
"use client";

import { useTranslations } from "next-intl";
import { CalendarTab } from "@/components/academic/calendar-tab";
import { CurriculumTab } from "@/components/academic/curriculum-tab";
import { MentionsTab } from "@/components/academic/mentions-tab";
import { SchoolDaysTab } from "@/components/academic/school-days-tab";
import { useAcademicAccess } from "@/components/academic/shared";
import { SubjectsTab } from "@/components/academic/subjects-tab";
import { YearsTab } from "@/components/academic/years-tab";
import { PageHeader } from "@/components/app/page-header";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";

const TABS = [
  { value: "years", Content: YearsTab },
  { value: "calendar", Content: CalendarTab },
  { value: "schoolDays", Content: SchoolDaysTab },
  { value: "subjects", Content: SubjectsTab },
  { value: "curriculum", Content: CurriculumTab },
  { value: "mentions", Content: MentionsTab },
] as const;

/** 학사 설정 / Academic setup: years, calendar, school days, subjects, curriculum and mention bands (national data). */
export default function AcademicSetupPage() {
  const t = useTranslations("academic");
  const access = useAcademicAccess();
  const readOnly = access.ready && !access.calendar && !access.curriculum;

  return (
    <>
      <PageHeader title={t("title")} description={readOnly ? t("readOnly") : t("subtitle")} />
      <Tabs defaultValue="years">
        {/* Six tabs do not fit 360 px: the list scrolls sideways inside itself, never the page. */}
        <div className="-mx-1 overflow-x-auto px-1 pb-1">
          <TabsList>
            {TABS.map((tab) => (
              <TabsTrigger key={tab.value} value={tab.value} className="px-3">{t(`tabs.${tab.value}`)}</TabsTrigger>
            ))}
          </TabsList>
        </div>
        {TABS.map(({ value, Content }) => (
          <TabsContent key={value} value={value} className="pt-2">
            <Content />
          </TabsContent>
        ))}
      </Tabs>
    </>
  );
}
