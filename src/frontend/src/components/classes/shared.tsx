// req: FR-CLS-001..004, EXT-003, API-CLS-01/03/05 — queries and small pieces shared by the class screens.
"use client";

import { useQuery, type QueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { useGrades, useTracks } from "@/hooks/use-academic";
import { useAppLocale } from "@/hooks/use-me";
import { nameOf } from "@/hooks/use-reference";
import { api, ApiError } from "@/lib/api";
import type { ClassDetail, ClassList, ClassStudent, Page, Shift, StaffRow } from "@/lib/types";

export const SHIFTS: Shift[] = ["MORNING", "AFTERNOON", "FULL_DAY"];

/** Select value meaning "nobody" (Radix Select does not allow an empty value). */
export const NONE = "none";

/** Query keys of the class screens (invalidate after changes). */
export const CLASS_KEYS = {
  list: (schoolId: string | undefined, yearId: string | undefined) => ["classes", schoolId, yearId ?? "current"] as const,
  all: ["classes"] as const,
  detail: (id: string) => ["class", id] as const,
  students: (id: string) => ["class-students", id] as const,
  teachers: (id: string) => ["class-teachers", id] as const,
  staff: (schoolId: string | undefined) => ["school-staff", schoolId] as const,
};

/** Tells whether the error means "no current school year" (409 NO_CURRENT_YEAR). */
export const isNoCurrentYear = (e: unknown) => e instanceof ApiError && e.code === "NO_CURRENT_YEAR";

/** Classes of a school in a year (omitted year = current year), sorted by grade and name. */
export function useClassList(schoolId: string | undefined, yearId?: string) {
  return useQuery({
    queryKey: CLASS_KEYS.list(schoolId, yearId),
    queryFn: () => api<ClassList>(`/api/v1/schools/${schoolId}/classes`, { query: { academicYearId: yearId } }),
    enabled: !!schoolId,
    retry: false,
  });
}

export function useClassDetail(id: string) {
  return useQuery({ queryKey: CLASS_KEYS.detail(id), queryFn: () => api<ClassDetail>(`/api/v1/classes/${id}`) });
}

export function useClassStudents(id: string) {
  return useQuery({
    queryKey: CLASS_KEYS.students(id),
    queryFn: () => api<ClassStudent[]>(`/api/v1/classes/${id}/students`),
  });
}

/** Staff working at the school (for homeroom and subject teacher selects). */
export function useSchoolStaff(schoolId: string | undefined, enabled = true) {
  return useQuery({
    queryKey: CLASS_KEYS.staff(schoolId),
    queryFn: async () => (await api<Page<StaffRow>>(`/api/v1/schools/${schoolId}/staff`, { query: { limit: 200 } })).items,
    enabled: !!schoolId && enabled,
    staleTime: 5 * 60_000,
  });
}

/** After a change of the student list: put the new list in the cache and refresh counts. */
export function studentsChanged(client: QueryClient, classId: string, students?: ClassStudent[]) {
  if (students) client.setQueryData(CLASS_KEYS.students(classId), students);
  else client.invalidateQueries({ queryKey: CLASS_KEYS.students(classId) });
  client.invalidateQueries({ queryKey: CLASS_KEYS.detail(classId) });
  client.invalidateQueries({ queryKey: CLASS_KEYS.all });
}

/** Grade and track names in the reader's language. */
export function useAcademicNames() {
  const locale = useAppLocale();
  const grades = useGrades();
  const tracks = useTracks();
  return {
    grade: (id: number | string | null | undefined) =>
      nameOf(grades.data?.find((g) => g.id === String(id)), locale) || (id ? String(id) : ""),
    track: (id: string | null | undefined) => (id ? nameOf(tracks.data?.find((x) => x.id === id), locale) : ""),
  };
}

/** Staff name with the Latin name for English readers. */
export function staffLabel(s: Pick<StaffRow, "nameKh" | "nameLatin">) {
  return s.nameLatin ? `${s.nameKh} (${s.nameLatin})` : s.nameKh;
}

/** Today as YYYY-MM-DD in local time (for date inputs). */
export function today(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

export function ShiftSelect({ id, value, onChange }: { id?: string; value: string; onChange: (v: string) => void }) {
  const t = useTranslations("classes");
  return (
    <Select value={value} onValueChange={onChange}>
      <SelectTrigger id={id} className="w-full"><SelectValue placeholder={t("choose")} /></SelectTrigger>
      <SelectContent>
        {SHIFTS.map((s) => <SelectItem key={s} value={s}>{t(`shifts.${s}`)}</SelectItem>)}
      </SelectContent>
    </Select>
  );
}

/** Staff select; {@link NONE} is the "nobody" choice shown with {@code noneLabel}. */
export function StaffSelect({ id, staff, value, onChange, noneLabel, invalid, disabled, label }: {
  id?: string;
  staff: Pick<StaffRow, "staffId" | "nameKh" | "nameLatin">[] | undefined;
  value: string;
  onChange: (v: string) => void;
  noneLabel: string;
  invalid?: boolean;
  disabled?: boolean;
  label?: string;
}) {
  return (
    <Select value={value} onValueChange={onChange} disabled={disabled}>
      <SelectTrigger id={id} className="w-full" aria-invalid={invalid} aria-label={label}>
        <SelectValue placeholder={noneLabel} />
      </SelectTrigger>
      <SelectContent>
        <SelectItem value={NONE}>{noneLabel}</SelectItem>
        {staff?.map((s) => <SelectItem key={s.staffId} value={s.staffId}>{staffLabel(s)}</SelectItem>)}
      </SelectContent>
    </Select>
  );
}
