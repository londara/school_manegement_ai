// req: S6-T09/T10, FR-COM-003, API-COM-01..03 — everyone reads the announcements meant for them;
//      ANNOUNCEMENT_MANAGE also writes, edits and removes them ("I manage" tab).
"use client";

import { Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { PageHeader } from "@/components/app/page-header";
import { AnnouncementDialog, AnnouncementList } from "@/components/communication/announcements";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useMe } from "@/hooks/use-me";
import { can } from "@/lib/menu";

export default function AnnouncementsPage() {
  const t = useTranslations("communication.announcements");
  const { data: me } = useMe();
  const manage = can(me, "ANNOUNCEMENT_MANAGE");
  const [writing, setWriting] = useState(false);
  return (
    <div className="mx-auto w-full max-w-3xl space-y-6">
      <PageHeader
        title={t("title")}
        description={t("description")}
        actions={manage && <Button onClick={() => setWriting(true)}><Plus />{t("new")}</Button>}
      />
      {manage ? (
        <Tabs defaultValue="me">
          <TabsList>
            <TabsTrigger value="me">{t("forMe")}</TabsTrigger>
            <TabsTrigger value="managed">{t("managed")}</TabsTrigger>
          </TabsList>
          <TabsContent value="me"><AnnouncementList view="me" /></TabsContent>
          <TabsContent value="managed"><AnnouncementList view="managed" /></TabsContent>
        </Tabs>
      ) : (
        <AnnouncementList view="me" />
      )}
      {manage && writing && <AnnouncementDialog open onClose={() => setWriting(false)} />}
    </div>
  );
}
