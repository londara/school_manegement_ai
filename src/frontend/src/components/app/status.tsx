// req: NFR-USE-04 — the same status filter and badge on every list.
"use client";

import { useTranslations } from "next-intl";
import { ALL } from "@/components/app/place-select";
import { Badge } from "@/components/ui/badge";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";

/** Active / inactive filter; "all" means no filter. */
export function StatusFilter({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const t = useTranslations("common");
  return (
    <Select value={value} onValueChange={onChange}>
      <SelectTrigger className="w-full sm:w-36" aria-label={t("status")}><SelectValue /></SelectTrigger>
      <SelectContent>
        <SelectItem value={ALL}>{t("all")}</SelectItem>
        <SelectItem value="true">{t("active")}</SelectItem>
        <SelectItem value="false">{t("inactive")}</SelectItem>
      </SelectContent>
    </Select>
  );
}

export function ActiveBadge({ active }: { active: boolean }) {
  const t = useTranslations("common");
  return <Badge variant={active ? "secondary" : "outline"}>{active ? t("active") : t("inactive")}</Badge>;
}
